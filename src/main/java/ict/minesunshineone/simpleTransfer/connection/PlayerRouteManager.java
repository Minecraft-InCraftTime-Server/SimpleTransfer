package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class PlayerRouteManager {
    private final Logger logger;
    private final DatabaseManager database;
    private final Set<CompletableFuture<Boolean>> pending = ConcurrentHashMap.newKeySet();
    private final Cache<UUID, Optional<String>> routes = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofMinutes(30)).build();
    private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1024), runnable -> {
                Thread thread = new Thread(runnable, "SimpleTransfer-DB");
                thread.setDaemon(true);
                return thread;
            });

    public PlayerRouteManager(Logger logger, ConfigManager config, DatabaseManager database) {
        this.logger = logger;
        this.database = database;
    }

    public void initializePlayer(UUID uuid, String username) {
        getHistoryRoute(uuid);
        submit(() -> database.updateUsername(uuid, username));
    }

    public void recordRoute(Player player, String route) {
        UUID uuid = player.getUniqueId();
        routes.put(uuid, Optional.of(route));
        submit(() -> database.saveRoute(uuid, route, player.getUsername()));
    }

    public CompletableFuture<Boolean> updateOfflineRoute(UUID uuid, String route, String name, String operator) {
        return submit(() -> {
            boolean saved = database.saveRoute(uuid, route, name);
            if (saved) {
                routes.put(uuid, Optional.of(route));
            }
            return saved;
        });
    }

    public String getCurrentRoute(UUID uuid) {
        Optional<String> cached = routes.getIfPresent(uuid);
        return cached == null ? null : cached.orElse(null);
    }

    public String getHistoryRoute(UUID uuid) {
        return routes.get(uuid, key -> Optional.ofNullable(database.getRoute(key))).orElse(null);
    }

    public boolean hasHistoryRoute(UUID uuid) { return getHistoryRoute(uuid) != null; }
    public Optional<UUID> findPlayerUuidByName(String username) { return database.getUuidByUsername(username); }
    public Optional<String> getLastKnownUsername(UUID uuid) { return database.getLastUsername(uuid); }

    private CompletableFuture<Boolean> submit(Supplier<Boolean> task) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        pending.add(future);
        future.whenComplete((saved, exception) -> pending.remove(future));
        try {
            executor.execute(() -> {
                boolean saved;
                try {
                    saved = Boolean.TRUE.equals(task.get());
                    if (!saved) {
                        logger.warn("线路数据未保存，请检查数据库状态");
                    }
                } catch (Throwable exception) {
                    logger.error("异步线路数据操作失败", exception);
                    saved = false;
                }
                future.complete(saved);
            });
        } catch (RejectedExecutionException exception) {
            logger.warn("线路数据库写入队列已满或正在关闭");
            future.complete(false);
        }
        return future;
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            pending.forEach(future -> future.complete(false));
        }
    }
}
