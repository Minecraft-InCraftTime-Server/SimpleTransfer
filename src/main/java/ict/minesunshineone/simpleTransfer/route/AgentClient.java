package ict.minesunshineone.simpleTransfer.route;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * Agent 客户端
 * 负责与部署在各线路的 Agent 通信
 */
public class AgentClient {
    
    private final Logger logger;
    private final ConfigManager configManager;
    private final HttpClient httpClient;
    
    public AgentClient(Logger logger, ConfigManager configManager) {
        this.logger = logger;
        this.configManager = configManager;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }
    
    /**
     * 让 Agent ping 指定的玩家 IP
     * @param agentUrl Agent 的 URL (例如: http://dx.example.com:8080)
     * @param routeName 线路名称
     * @param playerIp 玩家 IP
     * @return PingResult 包含延迟信息
     */
    public CompletableFuture<RouteManager.PingResult> pingPlayer(String agentUrl, String routeName, String playerIp) {
        String url = agentUrl + "/ping";
        
        // 构建 JSON 请求体
        String jsonBody = String.format("{\"ip\":\"%s\"}", playerIp);
        
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    if (response.statusCode() == 200) {
                        try {
                            // 解析 JSON 响应
                            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
                            String latencyStr = json.get("latency").getAsString();
                            
                            // 处理超时情况
                            if ("timeout".equals(latencyStr) || "error".equals(latencyStr)) {
                                logger.warn("Agent {} ping {} 超时或失败", routeName, playerIp);
                                return new RouteManager.PingResult(routeName, -1);
                            }
                            
                            int latency = Integer.parseInt(latencyStr);
                            logger.info("Agent {} ping {} 结果: {} ms", routeName, playerIp, latency);
                            return new RouteManager.PingResult(routeName, latency);
                            
                        } catch (Exception e) {
                            logger.error("解析 Agent 响应失败: {}", response.body(), e);
                            return new RouteManager.PingResult(routeName, -1);
                        }
                    } else {
                        logger.error("Agent {} 返回错误状态码: {}", routeName, response.statusCode());
                        return new RouteManager.PingResult(routeName, -1);
                    }
                })
                .exceptionally(e -> {
                    logger.error("连接 Agent {} 失败", routeName, e);
                    return new RouteManager.PingResult(routeName, -1);
                });
    }
    
    /**
     * 健康检查 Agent 是否在线
     */
    public CompletableFuture<Boolean> checkHealth(String agentUrl) {
        String url = agentUrl + "/health";
        
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(3))
                .GET()
                .build();
        
        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> response.statusCode() == 200)
                .exceptionally(e -> {
                    logger.warn("Agent 健康检查失败: {}", agentUrl);
                    return false;
                });
    }
}
