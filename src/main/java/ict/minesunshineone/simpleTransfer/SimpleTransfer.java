package ict.minesunshineone.simpleTransfer;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ict.minesunshineone.simpleTransfer.command.CommandRegistry;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionListener;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.PlayerMessages;
import ict.minesunshineone.simpleTransfer.message.StartupBanner;
import ict.minesunshineone.simpleTransfer.middleware.PlayerLoginMiddleware;
import ict.minesunshineone.simpleTransfer.monitor.PingMonitor;
import org.slf4j.Logger;

import java.nio.file.Path;

@Plugin(id = "simpletransfer", name = "SimpleTransfer", version = "1.7",
        description = "Smart transfer routing plugin with ping monitoring", authors = { "MineSunshineone" })
public final class SimpleTransfer {
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final Object lifecycleLock = new Object();

    private volatile ConfigManager configManager;
    private volatile PingMonitor pingMonitor;
    private volatile CommandRegistry commandRegistry;
    private volatile PlayerConnectionManager connectionManager;
    private volatile PlayerLoginMiddleware loginMiddleware;
    private volatile boolean shuttingDown;

    @Inject
    public SimpleTransfer(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        synchronized (lifecycleLock) {
            shuttingDown = false;
            try {
                configManager = new ConfigManager(logger, dataDirectory);
                connectionManager = new PlayerConnectionManager(logger, server, configManager, dataDirectory, this);
                loginMiddleware = new PlayerLoginMiddleware(logger, configManager, connectionManager);
                pingMonitor = new PingMonitor(server, configManager, logger);
                pingMonitor.setConnectionManager(connectionManager);
                PlayerMessages messages = new PlayerMessages(this, server, configManager, connectionManager);
                server.getEventManager().register(this,
                        new PlayerConnectionListener(server, connectionManager, loginMiddleware, messages));
                commandRegistry = new CommandRegistry(server, configManager, pingMonitor, logger, this, connectionManager);
                commandRegistry.registerCommands();
                pingMonitor.start(this);
                if (configManager.isStartupBannerEnabled()) {
                    String version = server.getPluginManager().getPlugin("simpletransfer")
                            .flatMap(container -> container.getDescription().getVersion()).orElse("unknown");
                    StartupBanner.show(logger, version);
                }
                logger.info("就绪 · {} 条线路 · 延迟提醒阈值 {}ms",
                        configManager.getTransferServers().size(), configManager.getPingThreshold());
            } catch (RuntimeException exception) {
                logger.error("SimpleTransfer 初始化失败，正在回收已分配资源", exception);
                cleanupResources();
                throw exception;
            }
        }
    }

    public void reloadConfig() {
        synchronized (lifecycleLock) {
            if (shuttingDown) {
                return;
            }
            ConfigManager config = this.configManager;
            CommandRegistry commands = this.commandRegistry;
            if (config == null) {
                return;
            }
            if (config.loadConfig() && commands != null) {
                commands.reloadCommands();
            }
        }
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        synchronized (lifecycleLock) {
            if (shuttingDown) {
                return;
            }
            shuttingDown = true;
            cleanupResources();
        }
        logger.info("SimpleTransfer 插件已关闭");
    }

    private void cleanupResources() {
        runQuietly("注销事件监听器", () -> server.getEventManager().unregisterListeners(this));

        CommandRegistry commands = this.commandRegistry;
        this.commandRegistry = null;
        if (commands != null) {
            runQuietly("注销插件命令", commands::unregisterCommands);
        }

        PingMonitor monitor = this.pingMonitor;
        this.pingMonitor = null;
        if (monitor != null) {
            runQuietly("停止延迟监控器", monitor::stop);
        }

        PlayerLoginMiddleware middleware = this.loginMiddleware;
        this.loginMiddleware = null;
        if (middleware != null) {
            runQuietly("关闭登录中间件", middleware::shutdown);
        }

        runQuietly("取消剩余调度任务",
                () -> server.getScheduler().tasksByPlugin(this).forEach(ScheduledTask::cancel));

        PlayerConnectionManager connections = this.connectionManager;
        this.connectionManager = null;
        if (connections != null) {
            runQuietly("关闭连接管理器与底层资源", connections::shutdown);
        }
    }

    private void runQuietly(String action, Runnable task) {
        try {
            task.run();
        } catch (Throwable throwable) {
            logger.warn("关闭阶段执行 [{}] 时发生异常", action, throwable);
        }
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public PingMonitor getPingMonitor() {
        return pingMonitor;
    }

    public PlayerConnectionManager getConnectionManager() {
        return connectionManager;
    }

    public boolean isShuttingDown() {
        return shuttingDown;
    }
}
