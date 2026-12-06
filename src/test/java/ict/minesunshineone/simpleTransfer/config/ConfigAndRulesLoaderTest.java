package ict.minesunshineone.simpleTransfer.config;

import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConfigAndRulesLoaderTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(ConfigAndRulesLoaderTest.class);

    @Test
    void loadsDefaultConfigAndRulesIntoEmptyDirectory(@TempDir Path tempDir) {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);

        assertTrue(Files.exists(tempDir.resolve("config.conf")));
        assertTrue(Files.exists(tempDir.resolve("rules.conf")));

        Map<String, ServerInfo> servers = config.getTransferServers();
        assertEquals(6, servers.size());
        assertEquals(List.of("dx", "lt", "bgp", "hy", "vip", "test"), List.copyOf(servers.keySet()));
        assertNull(servers.get(null)); // Null-tolerant map lookup preserved

        assertFalse(servers.get("bgp").requiresPermission());
        assertTrue(servers.get("vip").requiresPermission());
        assertEquals("simpletransfer.group.vip", servers.get("vip").getPermission());

        assertEquals(100, config.getPingThreshold());
        assertEquals(30, config.getCheckInterval());
        assertTrue(config.isPingMonitorEnabled());
        assertTrue(config.isRulesEnabled());
        assertTrue(config.isWelcomeMessageEnabled());
        assertTrue(config.isStartupBannerEnabled());
        assertEquals(766, config.getMinProtocolVersion());
        assertTrue(config.isTransferTimeoutProtectionEnabled());
        assertEquals("bgp", config.getFallbackServer());
        assertEquals(4000, config.getTransferTimeout());
        assertEquals(300, config.getFailureMemoryDuration());
        assertFalse(config.getTransferRules().isEmpty());
    }

    @Test
    void findConnectedRouteHandlesCaseTrailingDotsNullAndPorts(@TempDir Path tempDir) {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);

        assertEquals("dx", config.findConnectedRoute(InetSocketAddress.createUnresolved("DX.EXAMPLE.TOP", 25565)));
        assertEquals("dx", config.findConnectedRoute(InetSocketAddress.createUnresolved("dx.example.top.", 25565)));
        assertEquals("bgp", config.findConnectedRoute(InetSocketAddress.createUnresolved("bgp.example.top..", 25565)));
        assertNull(config.findConnectedRoute(InetSocketAddress.createUnresolved("dx.example.top", 25566)));
        assertNull(config.findConnectedRoute(InetSocketAddress.createUnresolved("unknown.example.top", 25565)));
        assertNull(config.findConnectedRoute(null));
    }

    @Test
    void invalidConfigReloadPreservesPreviousValidSnapshot(@TempDir Path tempDir) throws IOException {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);
        int originalThreshold = config.getPingThreshold();

        Path badFallback = tempDir.resolve("bad-fallback.conf");
        Files.writeString(badFallback, """
                settings {
                  ping_threshold = 200
                  transfer_timeout_protection {
                    enabled = true
                    fallback_server = "default.nonexistent"
                  }
                }
                permission_groups {
                  default {
                    permission = ""
                    servers {
                      bgp { host = "bgp.example.top", port = 25565, display_name = "BGP", description = "BGP" }
                    }
                  }
                }
                """);
        assertFalse(config.loadConfig(badFallback));
        assertEquals(originalThreshold, config.getPingThreshold());

        Path reservedName = tempDir.resolve("reserved.conf");
        Files.writeString(reservedName, """
                settings { transfer_timeout_protection { enabled = false } }
                permission_groups {
                  default { permission = "", servers { st { host = "a.example.top", port = 25565 } } }
                }
                """);
        assertFalse(config.loadConfig(reservedName));

        Path badPort = tempDir.resolve("bad-port.conf");
        Files.writeString(badPort, """
                settings { transfer_timeout_protection { enabled = false } }
                permission_groups {
                  default { permission = "", servers { bgp { host = "a.example.top", port = 70000 } } }
                }
                """);
        assertFalse(config.loadConfig(badPort));

        Path badThreshold = tempDir.resolve("bad-threshold.conf");
        Files.writeString(badThreshold, """
                settings { ping_threshold = 0, transfer_timeout_protection { enabled = false } }
                permission_groups {
                  default { permission = "", servers { bgp { host = "a.example.top", port = 25565 } } }
                }
                """);
        assertFalse(config.loadConfig(badThreshold));
        assertEquals(originalThreshold, config.getPingThreshold());
    }

    @Test
    void clampsMinProtocolVersionTo766AndReloadsRules(@TempDir Path tempDir) throws IOException {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);

        Path customConfig = tempDir.resolve("custom.conf");
        Files.writeString(customConfig, """
                settings {
                  min_protocol_version = 500
                  ping_threshold = 150
                  rules_file = "custom-rules.conf"
                  transfer_timeout_protection {
                    enabled = true
                    fallback_server = "default.bgp"
                    timeout = 5000
                    failure_memory_duration = 120
                  }
                }
                permission_groups {
                  default {
                    permission = ""
                    servers {
                      bgp { host = "bgp.example.top", port = 25565, display_name = "BGP", description = "BGP" }
                    }
                  }
                }
                """);
        Files.writeString(tempDir.resolve("custom-rules.conf"), """
                rules = [
                  {
                    enabled = true
                    name = "Test BGP"
                    conditions { country = "中国" }
                    action { transfer = "bgp" }
                  }
                ]
                """);

        assertTrue(config.loadConfig(customConfig));
        assertEquals(766, config.getMinProtocolVersion());
        assertEquals(150, config.getPingThreshold());
        assertEquals(1, config.getTransferRules().size());
        assertEquals("Test BGP", config.getTransferRules().get(0).getName());

        Files.writeString(tempDir.resolve("custom-rules.conf"), """
                rules = [
                  {
                    enabled = true
                    name = "Broken Target"
                    conditions { country = "中国" }
                    action { transfer = "does_not_exist" }
                  }
                ]
                """);
        assertFalse(config.reloadRules());
        assertEquals("Test BGP", config.getTransferRules().get(0).getName());
    }

    @Test
    void rulesLoaderRejectsPathTraversalSkipFalseBlankTransferAndMalformedRules(@TempDir Path tempDir) throws IOException {
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "../outside.conf", LOGGER, false));
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, ".", LOGGER, false));
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "   ", LOGGER, false));

        Path skipFalse = tempDir.resolve("skip-false.conf");
        Files.writeString(skipFalse, """
                rules = [
                  { enabled = true, name = "Bad Skip", conditions { has_history = true }, action { skip = false } }
                ]
                """);
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "skip-false.conf", LOGGER, false));

        Path blankTransfer = tempDir.resolve("blank-transfer.conf");
        Files.writeString(blankTransfer, """
                rules = [
                  { enabled = true, name = "Blank Target", conditions { country = "中国" }, action { transfer = "  " } }
                ]
                """);
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "blank-transfer.conf", LOGGER, false));

        Path badUuidList = tempDir.resolve("bad-uuid-list.conf");
        Files.writeString(badUuidList, """
                rules = [
                  { enabled = true, name = "Bad UUID", conditions { uuid = [12345] }, action { transfer = "bgp" } }
                ]
                """);
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "bad-uuid-list.conf", LOGGER, false));

        Path badCondition = tempDir.resolve("bad-cond.conf");
        Files.writeString(badCondition, """
                rules = [
                  { enabled = true, name = "Bad Cond", conditions { unknown = "foo" }, action { transfer = "bgp" } }
                ]
                """);
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "bad-cond.conf", LOGGER, false));

        Path multiAction = tempDir.resolve("multi-action.conf");
        Files.writeString(multiAction, """
                rules = [
                  { enabled = true, name = "Multi Action", conditions { country = "中国" }, action { transfer = "bgp", skip = true } }
                ]
                """);
        assertThrows(IOException.class, () -> RulesLoader.load(tempDir, "multi-action.conf", LOGGER, false));

        Path validRules = tempDir.resolve("valid.conf");
        Files.writeString(validRules, """
                rules = [
                  { enabled = true, name = "Skip Rule", conditions { has_history = true }, action { skip = true } },
                  { enabled = true, name = "Reject Rule", conditions { hostname = "!play.example.com" }, action { reject = "Denied" } }
                ]
                """);
        List<TransferRule> loaded = RulesLoader.load(tempDir, "valid.conf", LOGGER, false);
        assertEquals(2, loaded.size());
        assertNull(loaded.get(0).executeAction());
        assertEquals("REJECT", loaded.get(1).executeAction());
        assertEquals("Denied", loaded.get(1).getRejectReason());
    }

    @Test
    void serverInfoHandlesPermissionsNormalizationAndEquality() {
        ServerInfo open = new ServerInfo("BGP.Example.Top.", 25565, "BGP", "BGP线路");
        assertFalse(open.requiresPermission());
        assertNull(open.getPermission());
        assertEquals("bgp.example.top", open.getNormalizedHost());
        assertTrue(open.toString().contains("BGP.Example.Top.:25565"));

        ServerInfo same = new ServerInfo("BGP.Example.Top.", 25565, "BGP", "BGP线路");
        assertEquals(open, same);
        assertEquals(open.hashCode(), same.hashCode());

        ServerInfo emptyPerm = new ServerInfo("dx.example.top", 25565, "电信", "电信线路", "   ");
        assertFalse(emptyPerm.requiresPermission());

        ServerInfo vip = new ServerInfo("vip.example.top", 25565, "VIP", "VIP线路", "simpletransfer.group.vip");
        assertTrue(vip.requiresPermission());
        assertEquals("simpletransfer.group.vip", vip.getPermission());
        assertNull(ServerInfo.normalizeHost(null));
    }
}
