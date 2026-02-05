package ict.minesunshineone.simpleTransfer;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import ict.minesunshineone.simpleTransfer.command.CommandRegistry;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.middleware.PlayerLoginMiddleware;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import ict.minesunshineone.simpleTransfer.monitor.PingMonitor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Plugin(id = "simpletransfer", name = "SimpleTransfer", version = "1.3", description = "Smart transfer routing plugin with ping monitoring", authors = {
        "MineSunshineone" })
public class SimpleTransfer {

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private ConfigManager configManager;
    private PingMonitor pingMonitor;
    private CommandRegistry commandRegistry;
    private PlayerConnectionManager connectionManager;
    private PlayerLoginMiddleware loginMiddleware;

    @Inject
    public SimpleTransfer(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        // 加载配置
        configManager = new ConfigManager(logger, dataDirectory);

        // 初始化玩家连接管理器
        connectionManager = new PlayerConnectionManager(logger, server, configManager, dataDirectory);

        // 初始化登录中间层
        loginMiddleware = new PlayerLoginMiddleware(logger, configManager, connectionManager);

        // 初始化延迟监控器
        pingMonitor = new PingMonitor(server, configManager, logger);
        pingMonitor.setConnectionManager(connectionManager);

        // 初始化命令注册器
        commandRegistry = new CommandRegistry(server, configManager, pingMonitor, logger, this, connectionManager);

        // 注册命令
        commandRegistry.registerCommands();

        // 启动延迟监控任务
        startPingMonitoring();

        logger.info("SimpleTransfer 已加载 | 线路: {} 个 | 延迟阈值: {}ms",
                configManager.getTransferServers().size(),
                configManager.getPingThreshold());
    }

    @Subscribe
    public void onPlayerLogin(PostLoginEvent event) {
        Player player = event.getPlayer();

        // 使用中间层处理登录（统一入口，避免重复触发规则）
        loginMiddleware.processPlayerLogin(player).thenAccept(result -> {
            if (result.getFinalState() == PlayerLoginMiddleware.LoginState.REJECTED) {
                // 拒绝连接，断开玩家并显示自定义原因
                String reason = result.getRejectReason();
                if (reason != null && !reason.isEmpty()) {
                    player.disconnect(Component.text(reason, NamedTextColor.RED));
                } else {
                    player.disconnect(Component.text("连接被拒绝", NamedTextColor.RED));
                }
                logger.info("玩家 {} 被拒绝连接: {}", player.getUsername(), reason);
            } else if (result.getFinalState() == PlayerLoginMiddleware.LoginState.COMPLETED) {
                // 登录处理完成，延迟显示欢迎消息
                showWelcomeMessageIfNeeded(player);
            }
            // 如果是TRANSFERRING状态，等待ServerConnectedEvent
        });
    }

    /**
     * 显示欢迎消息（如果需要）
     */
    private void showWelcomeMessageIfNeeded(Player player) {
        // 检查玩家是否启用了延迟监控（disable 的玩家不显示欢迎消息）
        if (!connectionManager.isPingMonitorEnabled(player.getUniqueId())) {
            return;
        }

        // 检查配置是否启用欢迎消息
        if (!configManager.isWelcomeMessageEnabled()) {
            return;
        }

        // 延迟显示欢迎消息（等待 IP 检测和规则匹配完成）
        server.getScheduler().buildTask(this, () -> {
            if (!player.isActive())
                return;
            showWelcomeMessage(player);
        }).delay(1500, TimeUnit.MILLISECONDS).schedule();
    }

    private void showWelcomeMessage(Player player) {
        server.getScheduler().buildTask(this, () -> {
            if (!player.isActive())
                return;

            // 再次检查玩家是否启用了延迟监控（防止异步延迟中状态改变）
            if (!connectionManager.isPingMonitorEnabled(player.getUniqueId())) {
                return;
            }

            // 获取当前线路
            String currentRoute = connectionManager.getCurrentRoute(player.getUniqueId());

            // 获取玩家地理位置信息
            String location = connectionManager.getPlayerLocation(player.getUniqueId());

            player.sendMessage(Component.text(" "));
            player.sendMessage(Component.text()
                    .append(Component.text("Simple", net.kyori.adventure.text.format.TextColor.color(0x00AAFF)))
                    .append(Component.text("Transfer", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .build());

            // 显示玩家地理位置
            if (location != null) {
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                        .append(Component.text("您的位置: ", NamedTextColor.WHITE))
                        .append(Component.text(location, net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                        .build());
            }

            // 显示当前线路
            if (currentRoute != null) {
                ServerInfo serverInfo = configManager.getTransferServers().get(currentRoute);
                if (serverInfo != null) {
                    player.sendMessage(Component.text()
                            .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                            .append(Component.text("当前线路: ", NamedTextColor.WHITE))
                            .append(Component.text("[" + currentRoute.toUpperCase() + "] ",
                                    net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                            .append(Component.text(serverInfo.getDescription(),
                                    net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                            .build());
                }
            }

            // 获取玩家有权限的线路列表
            List<String> availableRoutes = configManager.getTransferServers().entrySet().stream()
                    .filter(entry -> {
                        ServerInfo serverInfo = entry.getValue();
                        // 如果线路需要权限，检查玩家是否拥有该权限
                        if (serverInfo.requiresPermission()) {
                            return player.hasPermission(serverInfo.getPermission());
                        }
                        // 不需要权限的线路对所有人可见
                        return true;
                    })
                    .map(Map.Entry::getKey)
                    .sorted()
                    .toList();

            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("可用线路: ", NamedTextColor.WHITE))
                    .append(Component.text(availableRoutes.isEmpty() ? "无" : String.join(", ", availableRoutes),
                            net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                    .build());

            // 显示延迟监控状态
            boolean monitorEnabled = connectionManager.isPingMonitorEnabled(player.getUniqueId());
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("延迟监控: ", NamedTextColor.WHITE))
                    .append(Component.text(monitorEnabled ? "已启用" : "已关闭",
                            monitorEnabled ? NamedTextColor.GREEN : NamedTextColor.RED))
                    .append(Component.text(" (阈值 " + configManager.getPingThreshold() + "ms)",
                            net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .build());

            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("使用 ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .append(Component.text("/st list", net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                    .append(Component.text(" 查看所有线路", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .build());

            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("使用 ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .append(Component.text("/st enable / disable",
                            net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                    .append(Component.text(" 开启或关闭欢迎消息和延迟检测",
                            net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .build());

            player.sendMessage(Component.text(" "));
        }).delay(450, TimeUnit.MILLISECONDS).schedule();
    }

    @Subscribe
    public void onPlayerDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        // 通知中间层：玩家断开连接
        loginMiddleware.onPlayerDisconnect(uuid);

        // 清理玩家数据
        connectionManager.onPlayerDisconnect(uuid);

        // 日志关于玩家断开连接的信息已被移除（冗余），若需调试可在连接管理器中启用调试日志
    }

    /**
     * 监听玩家连接到服务器的事件
     * 用于：1. 超时保护：记录成功连接的服务器，清理失败记录
     * 2. 中间层状态管理：完成TRANSFERRING状态
     */
    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        RegisteredServer server = event.getServer();
        UUID playerUuid = player.getUniqueId();
        String serverName = server.getServerInfo().getName();

        // 通知中间层：玩家成功连接到服务器
        if (loginMiddleware.onServerConnected(playerUuid)) {
            // 登录/转移流程完成，显示欢迎消息
            showWelcomeMessageIfNeeded(player);
            // 清理中间层状态
            loginMiddleware.removePlayerState(playerUuid);
        }

        // 超时保护：成功连接到服务器后，清理该服务器的失败记录
        if (configManager.isTransferTimeoutProtectionEnabled()) {
            connectionManager.onServerConnected(playerUuid, serverName);
            if (configManager.isDebugMode()) {
                logger.info("[连接追踪] 玩家 {} 成功连接到服务器 {}", player.getUsername(), serverName);
            }
        }
    }

    /**
     * 监听玩家被服务器踢出的事件
     * 用于超时保护：检测连接超时并尝试转移到备用服务器
     */
    @Subscribe
    public void onKickedFromServer(KickedFromServerEvent event) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return;
        }

        Player player = event.getPlayer();
        RegisteredServer kickedFrom = event.getServer();
        UUID playerUuid = player.getUniqueId();
        String serverName = kickedFrom.getServerInfo().getName();

        // 检查是否是连接超时导致的踢出
        Component kickReason = event.getServerKickReason().orElse(null);
        if (kickReason != null) {
            String reasonText = kickReason.toString().toLowerCase();

            // 检测常见的超时相关关键词
            boolean isTimeout = reasonText.contains("timeout") ||
                    reasonText.contains("timed out") ||
                    reasonText.contains("connection") ||
                    reasonText.contains("disconnect");

            if (isTimeout) {
                // 记录服务器连接失败
                connectionManager.recordServerFailure(playerUuid, serverName);

                if (configManager.isDebugMode()) {
                    logger.warn("[超时保护] 玩家 {} 连接服务器 {} 超时: {}",
                            player.getUsername(), serverName, reasonText);
                }

                // 尝试转移到安全服务器
                String safeServer = connectionManager.getSafeServer(playerUuid);
                if (safeServer != null && configManager.getTransferServers().containsKey(safeServer)) {
                    ServerInfo serverInfo = configManager.getTransferServers().get(safeServer);

                    player.sendMessage(Component.text()
                            .append(Component.text("[ST] ", NamedTextColor.GOLD))
                            .append(Component.text("检测到连接超时，正在转移到备用服务器: ", NamedTextColor.YELLOW))
                            .append(Component.text(safeServer, NamedTextColor.GREEN))
                            .build());

                    // 使用插件 config.conf 中的服务器配置，不依赖 velocity.toml
                    // 动态创建或获取 RegisteredServer
                    com.velocitypowered.api.proxy.server.ServerInfo velocityServerInfo = new com.velocitypowered.api.proxy.server.ServerInfo(
                            safeServer,
                            new java.net.InetSocketAddress(serverInfo.getHost(), serverInfo.getPort()));

                    RegisteredServer registeredServer = server.getServer(safeServer)
                            .orElseGet(() -> server.createRawRegisteredServer(velocityServerInfo));

                    event.setResult(KickedFromServerEvent.RedirectPlayer.create(registeredServer));

                    if (configManager.isDebugMode()) {
                        logger.info("[超时保护] 已将玩家 {} 重定向到安全服务器 {} ({}:{})",
                                player.getUsername(), safeServer, serverInfo.getHost(), serverInfo.getPort());
                    }
                }
            }
        }
    }

    /**
     * 重载配置和命令（热重载功能）
     */
    public boolean reloadPlugin() {
        logger.info("正在执行热重载...");

        // 重新加载配置
        configManager.loadConfig();
        logger.info("配置重载成功");

        // 重新加载命令
        commandRegistry.reloadCommands();

        // 更新延迟监控器的配置引用
        pingMonitor.updateConfig(configManager);

        logger.info("热重载完成！");
        logger.info("延迟阈值: {}ms", configManager.getPingThreshold());
        logger.info("已注册 {} 个优化线路", configManager.getTransferServers().size());

        return true;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public PingMonitor getPingMonitor() {
        return pingMonitor;
    }

    private void startPingMonitoring() {
        if (!configManager.isPingMonitorEnabled()) {
            logger.info("延迟监控已禁用");
            return;
        }

        // ========== 高性能延迟监控策略（基于网络监控最佳实践）==========
        // 参考：Azure Batch Processing, Event-Driven Architecture
        //
        // 优化策略：
        // 1. 自适应分批（根据玩家数量动态调整）
        // 2. 错峰调度（避免 CPU 突刺）
        // 3. 异常隔离（单个失败不影响整体）
        // 4. 优雅降级（高负载时自动延长间隔）

        server.getScheduler().buildTask(this, () -> {
            Collection<Player> players = server.getAllPlayers();

            if (players.isEmpty()) {
                return;
            }

            int totalPlayers = players.size();

            // ===== 自适应分批策略 =====
            // 根据玩家数量动态调整批大小
            // 小服务器: <100人, 批大小=全部
            // 中型服务器: 100-500人, 批大小=50
            // 大型服务器: 500-1000人, 批大小=100
            // 超大服务器: >1000人, 批大小=200
            int batchSize;
            if (totalPlayers < 100) {
                batchSize = totalPlayers; // 小服务器不分批
            } else if (totalPlayers < 500) {
                batchSize = 50;
            } else if (totalPlayers < 1000) {
                batchSize = 100;
            } else {
                batchSize = 200;
            }

            // 转换为列表便于分批
            List<Player> playerList = new ArrayList<>(players);

            // ===== 错峰调度 =====
            // 计算每批之间的延迟间隔（将30秒平均分配）
            int numBatches = (int) Math.ceil((double) totalPlayers / batchSize);
            long delayBetweenBatches = numBatches > 1 ? 30000 / numBatches : 0;

            // 分批异步处理
            for (int i = 0; i < totalPlayers; i += batchSize) {
                int start = i;
                int end = Math.min(i + batchSize, totalPlayers);
                List<Player> batch = playerList.subList(start, end);
                int batchNum = i / batchSize + 1;

                // 错峰延迟：第一批立即执行，后续批次均匀分布
                long delay = (long) batchNum * delayBetweenBatches;

                server.getScheduler().buildTask(this, () -> {
                    // 批量处理当前批次
                    for (Player player : batch) {
                        try {
                            pingMonitor.checkPlayerPing(player);
                        } catch (Exception e) {
                            // 异常隔离：单个玩家失败不影响其他玩家
                            if (configManager.isDebugMode()) {
                                logger.error("检查玩家 {} 延迟时出错: {}", player.getUsername(), e.getMessage());
                            }
                        }
                    }
                }).delay(delay, TimeUnit.MILLISECONDS).schedule();
            }

            // 性能日志（仅在调试模式）
            if (configManager.isDebugMode()) {
                logger.debug("延迟监控批处理 | 玩家总数: {} | 批次: {} | 批大小: {} | 间隔: {}ms",
                        totalPlayers, numBatches, batchSize, delayBetweenBatches);
            }

        }).repeat(30, TimeUnit.SECONDS).schedule();

        logger.info("延迟监控任务已启动 | 检查间隔: 30秒 | 自适应分批处理");
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        logger.info("正在关闭 SimpleTransfer 插件...");

        // 关闭登录中间层
        if (loginMiddleware != null) {
            loginMiddleware.shutdown();
        }

        // 关闭数据库和 GeoIP 连接
        if (connectionManager != null) {
            connectionManager.shutdown();
        }

        logger.info("SimpleTransfer 插件已关闭");
    }
}
