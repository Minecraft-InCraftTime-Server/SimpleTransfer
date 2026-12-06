package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.monitor.PingMonitor;
import org.slf4j.Logger;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 线程安全的 Velocity 命令注册管理器
 */
public class CommandRegistry {

    private final ProxyServer server;
    private final ConfigManager configManager;
    private final PingMonitor pingMonitor;
    private final Logger logger;
    private final PlayerConnectionManager connectionManager;
    private final SimpleTransfer plugin;

    private final Map<String, CommandMeta> registeredCommands = new LinkedHashMap<>();
    private CommandMeta mainCommandMeta;

    public CommandRegistry(ProxyServer server, ConfigManager configManager,
                           PingMonitor pingMonitor, Logger logger, SimpleTransfer plugin,
                           PlayerConnectionManager connectionManager) {
        this.server = server;
        this.configManager = configManager;
        this.pingMonitor = pingMonitor;
        this.logger = logger;
        this.connectionManager = connectionManager;
        this.plugin = plugin;
    }

    public synchronized void registerCommands() {
        registerTransferCommands();
        registerMainCommand();
    }

    public synchronized void reloadCommands() {
        int previousCount = registeredCommands.size();
        unregisterTransferCommands();
        registerTransferCommands();
        if (pingMonitor != null) {
            pingMonitor.start(plugin);
        }
        logger.info("线路命令重载完成：注销 {} 个旧命令，注册 {} 个线路命令",
                previousCount, registeredCommands.size());
    }

    private void registerTransferCommands() {
        CommandManager commandManager = server.getCommandManager();
        configManager.getTransferServers().forEach((command, serverInfo) -> {
            if (commandManager.hasCommand(command)) {
                logger.warn("线路命令 /{} 已被其他插件占用，跳过顶级注册（玩家仍可通过 /st switch {} 切换）",
                        command, command);
                return;
            }
            TransferCommand transferCommand = new TransferCommand(command, configManager, connectionManager);
            CommandMeta meta = commandManager.metaBuilder(command).plugin(plugin).build();
            commandManager.register(meta, transferCommand);
            registeredCommands.put(command, meta);

            if (configManager.isDebugMode()) {
                logger.info("已注册线路命令: /{} -> {}:{} ({})",
                        command, serverInfo.getHost(), serverInfo.getPort(), serverInfo.getDescription());
            }
        });
    }

    private void registerMainCommand() {
        CommandManager commandManager = server.getCommandManager();
        if (mainCommandMeta != null) {
            commandManager.unregister(mainCommandMeta);
        }

        MainCommand mainCommand = new MainCommand(configManager, this, connectionManager, server, plugin);
        mainCommandMeta = commandManager.metaBuilder("simpletransfer")
                .aliases("st", "transfer")
                .plugin(plugin)
                .build();
        commandManager.register(mainCommandMeta, mainCommand);
    }

    private void unregisterTransferCommands() {
        CommandManager commandManager = server.getCommandManager();
        registeredCommands.forEach((command, meta) -> {
            commandManager.unregister(meta);
            if (configManager.isDebugMode()) {
                logger.info("已注销线路命令: /{}", command);
            }
        });
        registeredCommands.clear();
    }

    public synchronized void unregisterCommands() {
        unregisterTransferCommands();
        if (mainCommandMeta != null) {
            server.getCommandManager().unregister(mainCommandMeta);
            mainCommandMeta = null;
        }
    }

    public synchronized int getRegisteredCommandCount() {
        return registeredCommands.size();
    }
}
