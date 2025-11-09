package ict.minesunshineone.simpleTransfer.monitor;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Map;

public class PingMonitor {
    
    private final ProxyServer server;
    private ConfigManager configManager;
    private final Logger logger;
    private PlayerConnectionManager connectionManager;

    public PingMonitor(ProxyServer server, ConfigManager configManager, Logger logger) {
        this.server = server;
        this.configManager = configManager;
        this.logger = logger;
    }
    
    /**
     * 设置连接管理器（用于延迟记录）
     */
    public void setConnectionManager(PlayerConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }
    
    /**
     * 更新配置管理器引用（用于热重载）
     */
    public void updateConfig(ConfigManager newConfigManager) {
        this.configManager = newConfigManager;
        logger.info("PingMonitor 配置已更新");
    }

    public void checkPlayerPing(Player player) {
        if (!configManager.isPingMonitorEnabled()) {
            return;
        }
        
        long ping = player.getPing();
        
        // 记录延迟到连接管理器
        // PlayerConnectionManager 会自动检测并发送智能延迟警告
        if (connectionManager != null) {
            connectionManager.recordLatency(player, ping);
        }
    }

    public long getPlayerPing(Player player) {
        return player.getPing();
    }

    public Map<String, Long> getAllPlayerPings() {
        Map<String, Long> pings = new HashMap<>();
        for (Player player : server.getAllPlayers()) {
            pings.put(player.getUsername(), player.getPing());
        }
        return pings;
    }
}
