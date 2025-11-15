package ict.minesunshineone.simpleTransfer.route;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 线路管理器
 * 负责:
 * 1. 记录玩家使用的线路
 * 2. 通过 Agent 检测各线路延迟
 * 3. 推荐最优线路
 */
public class RouteManager {
    
    private final Logger logger;
    private final ConfigManager configManager;
    // TODO: Agent 功能暂时禁用
    // private final AgentClient agentClient;
    private final DatabaseManager databaseManager;
    
    public RouteManager(Logger logger, Path dataPath, ConfigManager configManager, DatabaseManager databaseManager) {
        this.logger = logger;
        this.configManager = configManager;
        // TODO: Agent 功能暂时禁用
        // this.agentClient = new AgentClient(logger, configManager);
        this.databaseManager = databaseManager;
    }
    
    /**
     * 记录玩家使用的线路
     */
    public void recordPlayerRoute(Player player, String routeName) {
    boolean saved = databaseManager.saveRoute(player.getUniqueId(), routeName, player.getUsername());
        if (saved) {
            logger.info("记录玩家 {} 使用线路: {}", player.getUsername(), routeName);
        } else {
            logger.warn("无法保存玩家 {} 的线路记录: {}", player.getUsername(), routeName);
        }
    }
    
    /**
     * 获取玩家上次使用的线路
     */
    public Optional<String> getPlayerLastRoute(UUID uuid) {
        String route = databaseManager.getRoute(uuid);
        return Optional.ofNullable(route);
    }
    
    /**
     * 检测玩家到各线路的延迟
     * @param playerIp 玩家的真实 IP 地址
     * @return Map<线路名, 延迟(ms)>
     */
    public CompletableFuture<Map<String, Integer>> detectRouteLatencies(String playerIp) {
        // TODO: Agent 功能暂时禁用，直接返回空结果
        logger.debug("Agent 功能暂时禁用，跳过延迟检测");
        return CompletableFuture.completedFuture(new HashMap<>());
        
        /* TODO: Agent 功能暂时禁用
        logger.info("开始检测玩家 IP {} 到各线路的延迟", playerIp);
        
        List<CompletableFuture<PingResult>> futures = new ArrayList<>();
        
        // 向所有配置的 Agent 发送 ping 任务
        for (String routeName : configManager.getServers().keySet()) {
            // 获取 Agent 地址
            String agentUrl = configManager.getAgentUrl(routeName);
            if (agentUrl != null) {
                CompletableFuture<PingResult> future = agentClient.pingPlayer(agentUrl, routeName, playerIp);
                futures.add(future);
            } else {
                logger.warn("线路 {} 没有配置 Agent URL", routeName);
            }
        }
        
        // 等待所有 ping 完成
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(v -> {
                    Map<String, Integer> results = new HashMap<>();
                    for (CompletableFuture<PingResult> future : futures) {
                        try {
                            PingResult result = future.get();
                            if (result != null && result.latency > 0) {
                                results.put(result.routeName, result.latency);
                            }
                        } catch (Exception e) {
                            logger.error("获取 ping 结果失败", e);
                        }
                    }
                    return results;
                });
        */
    }
    
    /**
     * 推荐最优线路
     * @param latencies 各线路延迟
     * @return 推荐的线路名称
     */
    public Optional<String> recommendBestRoute(Map<String, Integer> latencies) {
        if (latencies.isEmpty()) {
            return Optional.empty();
        }
        
        // 找到延迟最低的线路
        return latencies.entrySet().stream()
                .min(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey);
    }
    

    
    /**
     * Ping 结果
     */
    public static class PingResult {
        public final String routeName;
        public final int latency;
        
        public PingResult(String routeName, int latency) {
            this.routeName = routeName;
            this.latency = latency;
        }
    }
}
