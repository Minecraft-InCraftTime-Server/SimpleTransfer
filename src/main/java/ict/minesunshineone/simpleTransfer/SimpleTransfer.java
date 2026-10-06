package ict.minesunshineone.simpleTransfer;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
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
    }

    public void reloadConfig() {
        if (configManager.loadConfig()) {
            commandRegistry.reloadCommands();
        }
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        server.getEventManager().unregisterListeners(this);
        if (pingMonitor != null) {
            pingMonitor.stop();
        }
        if (loginMiddleware != null) {
            loginMiddleware.shutdown();
        }
        server.getScheduler().tasksByPlugin(this).forEach(task -> task.cancel());
        if (connectionManager != null) {
            connectionManager.shutdown();
        }
        if (commandRegistry != null) {
            commandRegistry.unregisterCommands();
        }
        logger.info("SimpleTransfer 插件已关闭");
    }
}
