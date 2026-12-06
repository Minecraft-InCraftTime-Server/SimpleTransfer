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
 * 线程安全的命令注册管理器
 */
public class CommandRegistry {

    private final ProxyServer server;
    private final ConfigManager configManager;
    private final PingMonitor pingMonitor;
    private final Logger logger;
    private final PlayerConnectionManager connectionManager;
    private final SimpleTransfer plugin;

    // 保留注册顺序，并通过同步块保护并发重载与关闭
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

    /**
     * 注册所有命令
     */
    public synchronized void registerCommands() {
        registerTransferCommands();
        registerMainCommand();
    }

    /**
     * 重新加载线路命令与延迟监控任务（用于配置热重载）
     */
    public synchronized void reloadCommands() {
        int previousCount = registeredCommands.size();
        unregisterTransferCommands();
        registerTransferCommands();
        if (pingMonitor != null) {
            pingMonitor.start(plugin);
        }
        logger.info("线路命令重载完成：已注销 {} 个旧命令，注册 {} 个线路命令",
                previousCount, registeredCommands.size());
    }

    /**
     * 注册线路快捷传送命令
     */
    private void registerTransferCommands() {
        CommandManager commandManager = server.getCommandManager();

        configManager.getTransferServers().forEach((command, serverInfo) -> {
            if (command == null || command.isBlank() || serverInfo == null) {
                return;
            }
            if (commandManager.hasCommand(command)) {
                logger.warn("线路命令 /{} 已被其他插件占用，跳过注册", command);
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

    /**
     * 注册主命令 /simpletransfer (别名 /st, /transfer)
     */
    private void registerMainCommand() {
        CommandManager commandManager = server.getCommandManager();
        if (mainCommandMeta != null) {
            commandManager.unregister(mainCommandMeta);
            mainCommandMeta = null;
        }

        MainCommand mainCommand = new MainCommand(configManager, this, connectionManager, server, plugin);
        mainCommandMeta = commandManager.metaBuilder("simpletransfer")
                .aliases("st", "transfer")
                .plugin(plugin)
                .build();

        commandManager.register(mainCommandMeta, mainCommand);
        if (configManager.isDebugMode()) {
            logger.info("已注册主命令: /simpletransfer (别名: /st, /transfer)");
        }
    }

    /**
     * 注销全部线路传送命令
     */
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

    /**
     * 注销全部命令（插件关闭时调用）
     */
    public synchronized void unregisterCommands() {
        unregisterTransferCommands();
        if (mainCommandMeta != null) {
            server.getCommandManager().unregister(mainCommandMeta);
            mainCommandMeta = null;
        }
    }

    /**
     * 获取当前已注册的线路命令数量
     */
    public synchronized int getRegisteredCommandCount() {
        return registeredCommands.size();
    }
}
