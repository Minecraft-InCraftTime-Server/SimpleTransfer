package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.monitor.PingMonitor;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Map;

public class CommandRegistry {
    
    private final ProxyServer server;
    private final ConfigManager configManager;
    private final PingMonitor pingMonitor;
    private final Logger logger;
    private final PlayerConnectionManager connectionManager;
    private final SimpleTransfer plugin;
    
    // 记录已注册的命令，用于重载时注销
    private final Map<String, CommandMeta> registeredCommands = new HashMap<>();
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
    public void registerCommands() {
        registerTransferCommands();
        registerMainCommand();
    }

    /**
     * 重新加载命令（用于配置热重载）
     */
    public void reloadCommands() {
        logger.info("正在重新加载命令...");
        
        // 注销旧的传送命令
        unregisterTransferCommands();
        
        // 重新注册传送命令
        registerTransferCommands();
        
        pingMonitor.start(plugin);
        logger.info("命令重载完成！");
    }

    /**
     * 注册传送命令
     */
    private void registerTransferCommands() {
        CommandManager commandManager = server.getCommandManager();
        
        configManager.getTransferServers().forEach((command, serverInfo) -> {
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
     * 注册主命令
     */
    private void registerMainCommand() {
        CommandManager commandManager = server.getCommandManager();
        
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
     * 注销传送命令
     */
    private void unregisterTransferCommands() {
        CommandManager commandManager = server.getCommandManager();
        
        registeredCommands.forEach((command, meta) -> {
            commandManager.unregister(meta);
            logger.info("已注销命令: /{}", command);
        });
        
        registeredCommands.clear();
    }

    /**
     * 获取已注册的命令数量
     */


    public void unregisterCommands() {
        unregisterTransferCommands();
        if (mainCommandMeta != null) {
            server.getCommandManager().unregister(mainCommandMeta);
        }
    }

    public int getRegisteredCommandCount() {
        return registeredCommands.size();
    }
}
