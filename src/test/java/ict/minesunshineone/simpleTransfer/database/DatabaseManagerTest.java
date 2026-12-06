package ict.minesunshineone.simpleTransfer.database;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseManagerTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(DatabaseManagerTest.class);

    @Test
    void savesQueriesUpdatesTruncatesAndDeletesPlayerRoutes(@TempDir Path tempDir) {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);
        DatabaseManager db = new DatabaseManager(LOGGER, tempDir, config);
        try {
            UUID alice = UUID.randomUUID();
            UUID bob = UUID.randomUUID();

            assertNull(db.getRoute(alice));
            assertNull(db.getRoute(null));
            assertEquals(Optional.empty(), db.getLastUsername(alice));
            assertEquals(Optional.empty(), db.getUuidByUsername("Alice"));

            // Invalid save inputs rejected safely
            assertFalse(db.saveRoute(null, "dx", "Alice"));
            assertFalse(db.saveRoute(alice, "   ", "Alice"));
            assertFalse(db.saveRoute(alice, "a".repeat(51), "Alice"));

            assertTrue(db.saveRoute(alice, "dx", "  Alice  "));
            assertEquals("dx", db.getRoute(alice));
            assertEquals(Optional.of("Alice"), db.getLastUsername(alice));
            assertEquals(Optional.of(alice), db.getUuidByUsername("alice"));
            assertEquals(Optional.of(alice), db.getUuidByUsername("  ALICE "));

            // Upsert overwrites route
            assertTrue(db.saveRoute(alice, "bgp", "AliceNew"));
            assertEquals("bgp", db.getRoute(alice));
            assertEquals(Optional.of("AliceNew"), db.getLastUsername(alice));

            // Truncates username >16 chars in both saveRoute and updateUsername
            assertTrue(db.saveRoute(bob, "lt", "VeryLongPlayerName123456"));
            assertEquals(Optional.of("VeryLongPlayerNa"), db.getLastUsername(bob));

            assertTrue(db.updateUsername(bob, "  AnotherExtremelyLongName999  "));
            assertEquals(Optional.of("AnotherExtremely"), db.getLastUsername(bob));

            // Clearing username via null/blank works cleanly
            assertTrue(db.updateUsername(bob, "   "));
            assertEquals(Optional.empty(), db.getLastUsername(bob));
            assertTrue(db.updateUsername(bob, "BobRenamed"));
            assertEquals(Optional.of("BobRenamed"), db.getLastUsername(bob));

            // Null/blank username lookup
            assertEquals(Optional.empty(), db.getUuidByUsername(null));
            assertEquals(Optional.empty(), db.getUuidByUsername("   "));

            // All routes & statistics
            Map<UUID, String> all = db.getAllRoutes();
            assertEquals(2, all.size());
            assertEquals("bgp", all.get(alice));
            assertEquals("lt", all.get(bob));

            Map<String, Integer> stats = db.getRouteStatistics();
            assertEquals(1, stats.get("bgp"));
            assertEquals(1, stats.get("lt"));

            // Delete route
            db.deleteRoute(alice);
            assertNull(db.getRoute(alice));
            assertEquals(1, db.getAllRoutes().size());
        } finally {
            db.close();
        }

        // Post-close safety & idempotent close
        assertDoesNotThrow(db::close);
        assertNull(db.getRoute(UUID.randomUUID()));
        assertFalse(db.saveRoute(UUID.randomUUID(), "dx", "PostClose"));
        assertTrue(db.getAllRoutes().isEmpty());
        assertTrue(db.getRouteStatistics().isEmpty());
        assertEquals(Optional.empty(), db.getUuidByUsername("BobRenamed"));
    }

    @Test
    void handlesConcurrentPooledReadsAndWrites(@TempDir Path tempDir) throws Exception {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);
        DatabaseManager db = new DatabaseManager(LOGGER, tempDir, config);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                final int idx = i;
                tasks.add(() -> {
                    UUID id = UUID.randomUUID();
                    String user = "User" + idx;
                    assertTrue(db.saveRoute(id, idx % 2 == 0 ? "dx" : "bgp", user));
                    assertEquals(idx % 2 == 0 ? "dx" : "bgp", db.getRoute(id));
                    assertEquals(Optional.of(id), db.getUuidByUsername(user.toLowerCase()));
                    return true;
                });
            }
            List<Future<Boolean>> futures = pool.invokeAll(tasks);
            for (Future<Boolean> future : futures) {
                assertTrue(future.get(10, TimeUnit.SECONDS));
            }
            assertEquals(20, db.getAllRoutes().size());
        } finally {
            pool.shutdownNow();
            db.close();
        }
    }
}
