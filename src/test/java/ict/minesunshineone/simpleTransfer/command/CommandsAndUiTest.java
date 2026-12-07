package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.network.HandshakeIntent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.scheduler.Scheduler;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerLatencyMonitor;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.message.PlayerMessages;
import ict.minesunshineone.simpleTransfer.message.StartupBanner;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import ict.minesunshineone.simpleTransfer.monitor.PingMonitor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommandsAndUiTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(CommandsAndUiTest.class);
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    @Mock ConfigManager config;
    @Mock CommandRegistry commandRegistry;
    @Mock PlayerConnectionManager connections;
    @Mock ProxyServer server;
    @Mock SimpleTransfer plugin;
    @Mock PingMonitor pingMonitor;
    @Mock Scheduler scheduler;
    @Mock ScheduledTask scheduledTask;

    private MainCommand mainCommand;
    private Map<String, ServerInfo> servers;

    @BeforeEach
    void setUp() {
        servers = new LinkedHashMap<>();
        servers.put("dx", new ServerInfo("dx.example.top", 25565, "电信", "电信优化线路", ""));
        servers.put("bgp", new ServerInfo("bgp.example.top", 25565, "BGP", "BGP默认线路", ""));
        servers.put("vip", new ServerInfo("vip.example.top", 25565, "VIP", "VIP专线", "simpletransfer.group.vip"));

        lenient().when(config.getTransferServers()).thenReturn(servers);
        lenient().when(config.getPingThreshold()).thenReturn(100);
        lenient().when(config.getCheckInterval()).thenReturn(30);
        lenient().when(config.isPingMonitorEnabled()).thenReturn(true);
        lenient().when(config.isRulesEnabled()).thenReturn(true);
        lenient().when(config.isWelcomeMessageEnabled()).thenReturn(true);
        lenient().when(config.isTransferTimeoutProtectionEnabled()).thenReturn(true);
        lenient().when(config.getFallbackServer()).thenReturn("bgp");
        lenient().when(config.getTransferTimeout()).thenReturn(4000);
        lenient().when(config.getFailureMemoryDuration()).thenReturn(300);
        lenient().when(config.getMinProtocolVersion()).thenReturn(766);
        lenient().when(config.getTransferRules()).thenReturn(List.of(
                new TransferRule(true, "电信专线", Map.of("isp", "电信"), Map.of("transfer", "dx"), LOGGER, false),
                new TransferRule(true, "跳过老玩家", Map.of("has_history", true), Map.of("skip", true), LOGGER, false),
                new TransferRule(false, "拦截外域", Map.of("country", "!中国"), Map.of("reject", "§c请使用主域名"), LOGGER, false)
        ));

        lenient().when(server.getScheduler()).thenReturn(scheduler);
        lenient().when(scheduler.buildTask(any(), any(Runnable.class))).thenAnswer(inv -> {
            Runnable runnable = inv.getArgument(1);
            Scheduler.TaskBuilder builder = mock(Scheduler.TaskBuilder.class);
            lenient().when(builder.delay(anyLong(), any(TimeUnit.class))).thenReturn(builder);
            lenient().when(builder.schedule()).thenAnswer(s -> {
                runnable.run();
                return scheduledTask;
            });
            return builder;
        });

        mainCommand = new MainCommand(config, commandRegistry, connections, server, plugin);
    }

    private SimpleCommand.Invocation invocation(CommandSource source, String... args) {
        SimpleCommand.Invocation inv = mock(SimpleCommand.Invocation.class);
        lenient().when(inv.source()).thenReturn(source);
        lenient().when(inv.arguments()).thenReturn(args);
        return inv;
    }

    private List<Component> captureMessages(CommandSource source) {
        ArgumentCaptor<Component> captor = ArgumentCaptor.forClass(Component.class);
        verify(source, atLeastOnce()).sendMessage(captor.capture());
        return captor.getAllValues();
    }

    private String flattenText(List<Component> components) {
        StringBuilder sb = new StringBuilder();
        for (Component component : components) {
            sb.append(PLAIN.serialize(component)).append('\n');
        }
        return sb.toString();
    }

    private boolean hasClickEvent(Component component, ClickEvent.Action action, String value) {
        ClickEvent click = component.clickEvent();
        if (click != null && click.action() == action
                && click.payload() instanceof ClickEvent.Payload.Text textPayload
                && value.equals(textPayload.value())) {
            return true;
        }
        for (Component child : component.children()) {
            if (hasClickEvent(child, action, value)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasHoverEvent(Component component) {
        if (component.hoverEvent() != null) {
            return true;
        }
        for (Component child : component.children()) {
            if (hasHoverEvent(child)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void mainCommandDispatchesHelpTypoSuggestionShorthandAliasesAndPermissions() {
        Player normalPlayer = mock(Player.class);
        when(normalPlayer.hasPermission("simpletransfer.admin")).thenReturn(false);

        // No args -> help (includes /st switch and /st list, hides admin commands)
        mainCommand.execute(invocation(normalPlayer));
        List<Component> helpMsgs = captureMessages(normalPlayer);
        String helpText = flattenText(helpMsgs);
        assertTrue(helpText.contains("/st list"));
        assertTrue(helpText.contains("/st switch"));
        assertTrue(helpText.contains("/st ping"));
        assertFalse(helpText.contains("/st reload"));
        assertTrue(helpMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st list")));
        assertTrue(helpMsgs.stream().anyMatch(this::hasHoverEvent));

        // Unknown subcommand with typo -> suggests closest command (/st list)
        Player typoPlayer = mock(Player.class);
        when(typoPlayer.hasPermission("simpletransfer.admin")).thenReturn(false);
        mainCommand.execute(invocation(typoPlayer, "lst"));
        List<Component> typoMsgs = captureMessages(typoPlayer);
        assertTrue(typoMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st list")));

        // Non-admin blocked from admin subcommands
        for (String adminCmd : List.of("reload", "rules", "check", "status", "transfer")) {
            Player blocked = mock(Player.class);
            when(blocked.hasPermission("simpletransfer.admin")).thenReturn(false);
            mainCommand.execute(invocation(blocked, adminCmd));
            String msg = flattenText(captureMessages(blocked));
            assertTrue(msg.contains("权限"), "Expected permission denial for " + adminCmd);
        }
    }

    @Test
    void inGameRouteSwitchingWorksViaSwitchAliasesAndShorthand() {
        UUID id = UUID.randomUUID();
        Player player = mock(Player.class);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        lenient().when(connections.getCurrentRoute(id)).thenReturn("bgp");

        // 1. /st switch DX (case-insensitive)
        when(connections.transfer(player, "dx", false)).thenReturn(TransferService.Result.SUBMITTED);
        mainCommand.execute(invocation(player, "switch", "DX"));
        verify(connections, times(1)).transfer(player, "dx", false);

        // 2. Aliases /st go dx and /st to dx
        mainCommand.execute(invocation(player, "go", "dx"));
        mainCommand.execute(invocation(player, "to", "dx"));
        verify(connections, times(3)).transfer(player, "dx", false);

        // 3. Direct shorthand /st dx (or /transfer dx)
        mainCommand.execute(invocation(player, "dx"));
        verify(connections, times(4)).transfer(player, "dx", false);

        // 4. /st switch with no args shows interactive route picker (excludes current route & unpermitted vip)
        Player pickerPlayer = mock(Player.class);
        when(pickerPlayer.getUniqueId()).thenReturn(id);
        when(pickerPlayer.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        when(connections.getCurrentRoute(id)).thenReturn("bgp");
        mainCommand.execute(invocation(pickerPlayer, "switch"));
        List<Component> pickerMsgs = captureMessages(pickerPlayer);
        assertTrue(pickerMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st switch dx")));
        assertFalse(pickerMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st switch vip")));

        // 5. /st switch unknown shows error + route picker
        Player invalidRoutePlayer = mock(Player.class);
        when(invalidRoutePlayer.getUniqueId()).thenReturn(id);
        when(invalidRoutePlayer.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        mainCommand.execute(invocation(invalidRoutePlayer, "switch", "nonexistent"));
        assertTrue(flattenText(captureMessages(invalidRoutePlayer)).contains("nonexistent"));

        // 6. ALREADY_CONNECTED & BUSY produce interactive action bars
        Player alreadyPlayer = mock(Player.class);
        when(connections.transfer(alreadyPlayer, "bgp", false)).thenReturn(TransferService.Result.ALREADY_CONNECTED);
        mainCommand.execute(invocation(alreadyPlayer, "switch", "bgp"));
        assertTrue(captureMessages(alreadyPlayer).stream()
                .anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st list")));

        Player busyPlayer = mock(Player.class);
        when(connections.transfer(busyPlayer, "dx", false)).thenReturn(TransferService.Result.BUSY);
        mainCommand.execute(invocation(busyPlayer, "switch", "dx"));
        assertTrue(captureMessages(busyPlayer).stream()
                .anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st switch dx")));

        // 7. Console rejected gracefully
        CommandSource console = mock(CommandSource.class);
        mainCommand.execute(invocation(console, "switch", "dx"));
        assertTrue(flattenText(captureMessages(console)).contains("/st transfer"));
    }

    @Test
    void mainCommandTabCompletionFiltersByPermissionAliasesAndPrefix() {
        Player normalPlayer = mock(Player.class);
        when(normalPlayer.hasPermission("simpletransfer.admin")).thenReturn(false);
        when(normalPlayer.hasPermission("simpletransfer.group.vip")).thenReturn(false);

        List<String> playerSuggestions = mainCommand.suggest(invocation(normalPlayer));
        assertTrue(playerSuggestions.containsAll(List.of("help", "list", "switch", "ping", "enable", "disable")));
        assertFalse(playerSuggestions.contains("reload"));
        assertFalse(playerSuggestions.contains("transfer"));

        // /st switch & /st go tab-complete permitted routes only
        assertEquals(List.of("bgp", "dx"), mainCommand.suggest(invocation(normalPlayer, "switch", "")));
        assertEquals(List.of("dx"), mainCommand.suggest(invocation(normalPlayer, "go", "d")));

        Player admin = mock(Player.class);
        when(admin.hasPermission("simpletransfer.admin")).thenReturn(true);
        List<String> adminSuggestions = mainCommand.suggest(invocation(admin));
        assertTrue(adminSuggestions.containsAll(List.of("reload", "rules", "check", "status", "transfer")));

        assertEquals(List.of("reload", "rules"), mainCommand.suggest(invocation(admin, "r")));
        assertEquals(List.of("all", "config", "rules"), mainCommand.suggest(invocation(admin, "reload", "")));
        assertEquals(List.of("rules"), mainCommand.suggest(invocation(admin, "reload", "ru")));
        assertEquals(List.of("all", "enabled", "disabled"), mainCommand.suggest(invocation(admin, "rules", "")));

        Player alice = mock(Player.class);
        when(alice.getUsername()).thenReturn("Alice");
        when(server.getAllPlayers()).thenReturn(List.of(alice));
        assertEquals(List.of("Alice"), mainCommand.suggest(invocation(admin, "status", "al")));
        assertEquals(List.of("Alice"), mainCommand.suggest(invocation(admin, "check", "AL")));
        assertEquals(List.of("Alice"), mainCommand.suggest(invocation(admin, "ping", "a")));
        assertEquals(List.of("Alice"), mainCommand.suggest(invocation(admin, "transfer", "a")));
        assertEquals(List.of("bgp", "dx", "vip"), mainCommand.suggest(invocation(admin, "transfer", "Alice", "")));
        assertEquals(List.of("dx"), mainCommand.suggest(invocation(admin, "transfer", "Alice", "d")));
    }

    @Test
    void listPingEnableDisablePreserveOrderHandleNegativePingAndQuickSwitch() {
        UUID id = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getPing()).thenReturn(35L);
        when(player.hasPermission("simpletransfer.admin")).thenReturn(false);
        when(player.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        when(connections.getCurrentRoute(id)).thenReturn("dx");

        // /st list preserves LinkedHashMap order (dx before bgp), omits player counts, hides vip, and offers click-to-switch
        mainCommand.execute(invocation(player, "list"));
        List<Component> listMsgs = captureMessages(player);
        String listOut = flattenText(listMsgs);
        assertFalse(listOut.contains("1人"));
        assertTrue(listOut.indexOf("/dx") >= 0 && listOut.indexOf("/bgp") > listOut.indexOf("/dx"));
        assertFalse(listOut.contains("/vip"));
        assertTrue(listMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st switch bgp")));

        // /st ping with ping == -1 renders "测量中" instead of green "-1ms"
        Player measuringPlayer = mock(Player.class);
        when(measuringPlayer.getUniqueId()).thenReturn(id);
        when(measuringPlayer.getPing()).thenReturn(-1L);
        when(connections.isPingMonitorEnabled(id)).thenReturn(true);
        mainCommand.execute(invocation(measuringPlayer, "ping"));
        String measuringOut = flattenText(captureMessages(measuringPlayer));
        assertTrue(measuringOut.contains("测量中"));
        assertFalse(measuringOut.contains("-1ms"));

        // /st ping with high ping + stats offers one-click /st switch quick-switch pills
        Player highPingPlayer = mock(Player.class);
        when(highPingPlayer.getUniqueId()).thenReturn(id);
        when(highPingPlayer.getPing()).thenReturn(160L);
        when(highPingPlayer.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        when(connections.getCurrentRoute(id)).thenReturn("dx");
        when(connections.isPingMonitorEnabled(id)).thenReturn(true);
        when(connections.getLatencyStatistics(id)).thenReturn(
                new PlayerLatencyMonitor.LatencyStatistics(155.5, 18.2, 0.12, 130, 190, 10, 150, 185, 190, "警告"));
        mainCommand.execute(invocation(highPingPlayer, "ping"));
        List<Component> highPingMsgs = captureMessages(highPingPlayer);
        String pingOut = flattenText(highPingMsgs);
        assertTrue(pingOut.contains("160ms"));
        assertTrue(pingOut.contains("155.5"));
        assertTrue(highPingMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st switch bgp")));

        // Console admin /st ping renders proxy-wide overview
        CommandSource consoleAdmin = mock(CommandSource.class);
        when(consoleAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        when(server.getAllPlayers()).thenReturn(List.of(highPingPlayer));
        when(highPingPlayer.getUsername()).thenReturn("LagPlayer");
        when(connections.findConnectedRoute(highPingPlayer)).thenReturn("dx");
        mainCommand.execute(invocation(consoleAdmin, "ping"));
        String overviewOut = flattenText(captureMessages(consoleAdmin));
        assertTrue(overviewOut.contains("全服延迟概览"));
        assertTrue(overviewOut.contains("LagPlayer"));

        // /st enable and /st disable
        Player togglePlayer = mock(Player.class);
        when(togglePlayer.getUniqueId()).thenReturn(id);
        mainCommand.execute(invocation(togglePlayer, "disable"));
        verify(connections).setPingMonitorEnabled(id, false);
        mainCommand.execute(invocation(togglePlayer, "enable"));
        verify(connections).setPingMonitorEnabled(id, true);

        // Console gracefully rejected for enable/disable
        for (String playerOnly : List.of("enable", "disable")) {
            CommandSource console = mock(CommandSource.class);
            mainCommand.execute(invocation(console, playerOnly));
            assertFalse(flattenText(captureMessages(console)).isBlank());
        }
    }

    @Test
    void adminSubCommandsRulesCheckStatusReloadAndTransferWorkAndAvoidNpeRegressions() {
        CommandSource admin = mock(CommandSource.class);
        when(admin.hasPermission("simpletransfer.admin")).thenReturn(true);

        // /st rules renders transfer, skip, and reject cleanly (no raw Map.toString "{reject=...}")
        mainCommand.execute(invocation(admin, "rules"));
        String rulesText = flattenText(captureMessages(admin));
        assertTrue(rulesText.contains("电信专线"));
        assertTrue(rulesText.contains("跳过老玩家"));
        assertTrue(rulesText.contains("拦截外域"));
        assertFalse(rulesText.contains("{reject="));

        // /st rules enabled filters out disabled rules
        CommandSource rulesFilterAdmin = mock(CommandSource.class);
        when(rulesFilterAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        mainCommand.execute(invocation(rulesFilterAdmin, "rules", "enabled"));
        String filteredRules = flattenText(captureMessages(rulesFilterAdmin));
        assertTrue(filteredRules.contains("电信专线"));
        assertFalse(filteredRules.contains("拦截外域"));

        // /st status (no args) -> plugin dashboard
        CommandSource dashAdmin = mock(CommandSource.class);
        when(dashAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        when(server.getAllPlayers()).thenReturn(List.of());
        mainCommand.execute(invocation(dashAdmin, "status"));
        String dashText = flattenText(captureMessages(dashAdmin));
        assertTrue(dashText.contains("运行总览"));
        assertTrue(dashText.contains("bgp"));

        // /st status <player> as INTERACTIVE player admin with empty virtualHost (regression test for Messages.tooltip NPE!)
        UUID aliceId = UUID.randomUUID();
        Player alice = mock(Player.class);
        lenient().when(alice.getUniqueId()).thenReturn(aliceId);
        lenient().when(alice.getUsername()).thenReturn("Alice");
        lenient().when(alice.getPing()).thenReturn(38L);
        lenient().when(alice.getVirtualHost()).thenReturn(Optional.empty());
        lenient().when(alice.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_5);
        lenient().when(alice.getHandshakeIntent()).thenReturn(HandshakeIntent.LOGIN);
        lenient().when(server.getPlayer("Alice")).thenReturn(Optional.of(alice));
        lenient().when(server.getPlayer(aliceId)).thenReturn(Optional.of(alice));
        lenient().when(connections.findConnectedRoute(alice)).thenReturn("dx");

        Player interactiveAdmin = mock(Player.class);
        when(interactiveAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        assertDoesNotThrow(() -> mainCommand.execute(invocation(interactiveAdmin, "status", "Alice")));
        assertTrue(flattenText(captureMessages(interactiveAdmin)).contains("Alice"));

        // /st check <player>
        when(connections.isPlayerVersionSupported(alice)).thenReturn(true);
        when(connections.isFloodgatePlayer(aliceId)).thenReturn(false);
        when(connections.createPlayerContext(alice)).thenReturn(
                new TransferRule.PlayerContext("中国", "广东", "电信", false, aliceId, "bgp.example.top", 25565));
        when(connections.inspectTransfer(alice, "dx", true)).thenReturn(TransferService.Result.SUBMITTED);

        CommandSource checkAdmin = mock(CommandSource.class);
        when(checkAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        mainCommand.execute(invocation(checkAdmin, "check", "Alice"));
        String checkOut = flattenText(captureMessages(checkAdmin));
        assertTrue(checkOut.contains("Alice"));
        assertTrue(checkOut.contains("电信专线"));

        // /st reload rules & /st reload all
        when(config.reloadRules()).thenReturn(true);
        CommandSource reloadAdmin = mock(CommandSource.class);
        when(reloadAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        mainCommand.execute(invocation(reloadAdmin, "reload", "rules"));
        verify(config).reloadRules();

        when(config.loadConfig()).thenReturn(true);
        mainCommand.execute(invocation(reloadAdmin, "reload", "all"));
        verify(config).loadConfig();
        verify(commandRegistry).reloadCommands();

        // /st transfer <onlinePlayerUuid> <route> finds online player via UUID (not falling through to offline!)
        when(connections.adminTransferPlayer(alice, "dx", servers.get("dx"))).thenReturn(TransferService.Result.SUBMITTED);
        CommandSource transferAdmin = mock(CommandSource.class);
        when(transferAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        mainCommand.execute(invocation(transferAdmin, "transfer", aliceId.toString(), "dx"));
        verify(connections).adminTransferPlayer(alice, "dx", servers.get("dx"));
        assertTrue(flattenText(captureMessages(transferAdmin)).contains("Alice"));

        // /st transfer <onlinePlayer> <route> when target lacks permission -> admin-perspective message names target player
        when(connections.adminTransferPlayer(alice, "vip", servers.get("vip"))).thenReturn(TransferService.Result.DENIED);
        CommandSource deniedAdmin = mock(CommandSource.class);
        when(deniedAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        mainCommand.execute(invocation(deniedAdmin, "transfer", "Alice", "vip"));
        String deniedText = flattenText(captureMessages(deniedAdmin));
        assertTrue(deniedText.contains("Alice"));

        // /st transfer <unknownOfflineUuid> <route> passes NULL username to DB (never truncated 16-char UUID)
        UUID offlineUuid = UUID.randomUUID();
        when(server.getPlayer(offlineUuid)).thenReturn(Optional.empty());
        when(connections.getLastKnownUsername(offlineUuid)).thenReturn(Optional.empty());
        when(connections.updateOfflineRoute(eq(offlineUuid), eq("bgp"), isNull(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(true));
        CommandSource offlineAdmin = mock(CommandSource.class);
        when(offlineAdmin.hasPermission("simpletransfer.admin")).thenReturn(true);
        mainCommand.execute(invocation(offlineAdmin, "transfer", offlineUuid.toString(), "bgp"));
        verify(connections).updateOfflineRoute(eq(offlineUuid), eq("bgp"), isNull(), anyString());
    }

    @Test
    void transferCommandChecksPermissionsAndShowsInteractiveActionOnDenial() {
        TransferCommand dxCmd = new TransferCommand("dx", config, connections);
        TransferCommand vipCmd = new TransferCommand("vip", config, connections);

        CommandSource console = mock(CommandSource.class);
        dxCmd.execute(invocation(console));
        assertFalse(flattenText(captureMessages(console)).isBlank());

        Player player = mock(Player.class);
        when(player.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        assertTrue(dxCmd.hasPermission(invocation(player)));
        assertFalse(vipCmd.hasPermission(invocation(player)));

        when(connections.transfer(player, "vip", false)).thenReturn(TransferService.Result.DENIED);
        vipCmd.execute(invocation(player));
        List<Component> messages = captureMessages(player);
        assertTrue(messages.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st list")));
        assertTrue(messages.stream().anyMatch(this::hasHoverEvent));
    }

    @Test
    void commandRegistryRegistersReloadsAndUnregistersCommands() {
        CommandManager cm = mock(CommandManager.class);
        CommandMeta.Builder metaBuilder = mock(CommandMeta.Builder.class);
        CommandMeta meta = mock(CommandMeta.class);

        when(server.getCommandManager()).thenReturn(cm);
        when(cm.hasCommand("dx")).thenReturn(true);
        when(cm.hasCommand("bgp")).thenReturn(false);
        when(cm.hasCommand("vip")).thenReturn(false);
        when(cm.metaBuilder(anyString())).thenReturn(metaBuilder);
        when(metaBuilder.aliases(any(String[].class))).thenReturn(metaBuilder);
        when(metaBuilder.plugin(plugin)).thenReturn(metaBuilder);
        when(metaBuilder.build()).thenReturn(meta);

        CommandRegistry registry = new CommandRegistry(server, config, pingMonitor, LOGGER, plugin, connections);
        registry.registerCommands();
        assertEquals(2, registry.getRegisteredCommandCount());

        registry.reloadCommands();
        verify(pingMonitor).start(plugin);

        registry.unregisterCommands();
        assertEquals(0, registry.getRegisteredCommandCount());
        verify(cm, atLeastOnce()).unregister(meta);
    }

    @Test
    void messagesTooltipNullSafetyPlayerMessagesAndStartupBannerWork() {
        // Regression test: Messages.tooltip(Component...) skips null entries without NPE
        Component tip = assertDoesNotThrow(() -> Messages.tooltip(
                Component.text("Line 1"), null, Component.text("Line 2")));
        assertEquals("Line 1\nLine 2", PLAIN.serialize(tip));
        assertDoesNotThrow(() -> Messages.tooltip((Component[]) null));

        for (TransferService.Result result : TransferService.Result.values()) {
            assertFalse(Messages.transferResult(result).isBlank());
            assertTrue(Messages.adminTransferResult("Steve", result).contains("Steve"));
            assertNotNull(Messages.transferResultBadge(result));
        }

        Component action = Messages.action("选择线路", "/st list", "查看可用线路");
        assertTrue(hasClickEvent(action, ClickEvent.Action.RUN_COMMAND, "/st list"));
        assertTrue(hasHoverEvent(action));

        UUID id = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getUsername()).thenReturn("Steve");
        when(player.getPing()).thenReturn(24L);
        when(player.getRemoteAddress()).thenReturn(new java.net.InetSocketAddress("114.80.166.240", 54321));
        when(player.isActive()).thenReturn(true);
        when(connections.isFloodgatePlayer(id)).thenReturn(false);
        when(connections.isPingMonitorEnabled(id)).thenReturn(true);
        when(connections.findConnectedRoute(player)).thenReturn("dx");
        when(connections.getPlayerLocation(id)).thenReturn("中国 江苏 电信");

        AtomicReference<Runnable> scheduledWelcome = new AtomicReference<>();
        Scheduler welcomeScheduler = mock(Scheduler.class);
        Scheduler.TaskBuilder welcomeBuilder = mock(Scheduler.TaskBuilder.class);
        ProxyServer welcomeProxy = mock(ProxyServer.class);
        when(welcomeProxy.getScheduler()).thenReturn(welcomeScheduler);
        when(welcomeScheduler.buildTask(any(), any(Runnable.class))).thenAnswer(inv -> {
            scheduledWelcome.set(inv.getArgument(1));
            return welcomeBuilder;
        });
        when(welcomeBuilder.delay(anyLong(), any(TimeUnit.class))).thenReturn(welcomeBuilder);
        when(welcomeBuilder.schedule()).thenReturn(scheduledTask);

        PlayerMessages pm = new PlayerMessages(plugin, welcomeProxy, config, connections);
        pm.showWelcomeMessageIfNeeded(player);
        assertNotNull(scheduledWelcome.get());
        scheduledWelcome.get().run();

        List<Component> welcomeMsgs = captureMessages(player);
        String welcomeText = flattenText(welcomeMsgs);
        assertTrue(welcomeText.contains("Steve"));
        assertTrue(welcomeText.contains("114.80.166.240"));
        assertTrue(welcomeText.contains("24ms"));
        assertTrue(welcomeText.contains("/dx"));
        assertTrue(welcomeMsgs.stream().anyMatch(c -> hasClickEvent(c, ClickEvent.Action.RUN_COMMAND, "/st list")));

        Logger mockLogger = mock(Logger.class);
        assertDoesNotThrow(() -> StartupBanner.show(mockLogger, "2.0.1"));
        assertTrue(mockingDetails(mockLogger).getInvocations().size() >= 10);
    }
}
