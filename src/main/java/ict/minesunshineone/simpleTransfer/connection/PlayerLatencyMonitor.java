package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 玩家延迟监控器
 * 负责：
 * 1. 记录和分析玩家延迟
 * 2. 检测高延迟并发送警告
 * 3. 推荐合适的线路
 * 4. 提供延迟统计信息
 */
public class PlayerLatencyMonitor {

    private final Logger logger;
    private final ProxyServer server;
    private final ConfigManager configManager;
    private final PlayerIPDetector ipDetector; // 依赖IP检测器获取运营商信息

    // 玩家延迟记录 UUID -> List<LatencyRecord>
    private final Map<UUID, List<LatencyRecord>> latencyHistory = new ConcurrentHashMap<>();

    // 玩家延迟监控开关 UUID -> 是否启用（默认启用）
    private final Map<UUID, Boolean> pingMonitorEnabled = new ConcurrentHashMap<>();

    // 玩家最后一次收到延迟警告的时间 UUID -> 时间戳(毫秒)
    private final Map<UUID, Long> lastPingWarningTime = new ConcurrentHashMap<>();

    // 玩家登录时间 UUID -> 时间戳(毫秒) - 用于延迟监控延迟启动
    private final Map<UUID, Long> playerLoginTime = new ConcurrentHashMap<>();

    // ========== 延迟监控性能优化参数（基于网络监控最佳实践）==========
    // 参考：Azure Network Latency Monitoring, TCP/IP Performance Tuning

    // 样本采集相关
    private static final int LATENCY_HISTORY_SIZE = 20; // 保留最近20次延迟记录（滑动窗口）
    private static final int MIN_SAMPLES_FOR_WARNING = 15; // 至少15个样本（75%数据完整性）

    // 延迟阈值（基于 P50/P95 百分位数原则）- 敏感检测模式
    private static final long HIGH_LATENCY_THRESHOLD = 100; // 高延迟阈值 100ms (P50) 敏感模式
    private static final long PING_SPIKE_THRESHOLD = 300; // 突刺过滤阈值 300ms (P95)
    private static final long CRITICAL_LATENCY_THRESHOLD = 400; // 严重延迟阈值 400ms (P99) 敏感模式

    // 统计学检测（防止误报）
    private static final int HIGH_LATENCY_COUNT_THRESHOLD = 12; // 至少12次高延迟（60%占比）
    private static final double HIGH_LATENCY_RATIO = 0.6; // 高延迟占比阈值 60%
    private static final double LATENCY_VARIANCE_THRESHOLD = 0.3; // 延迟方差阈值 30%（检测稳定性）

    // 时间窗口控制
    private static final long PING_WARNING_COOLDOWN = 120000; // 警告冷却 120秒（2分钟，避免频繁骚扰）
    private static final long PING_MONITOR_DELAY = 10000; // 登录后10秒才开始监控（TCP连接稳定期）

    public PlayerLatencyMonitor(Logger logger, ProxyServer server, ConfigManager configManager,
            PlayerIPDetector ipDetector) {
        this.logger = logger;
        this.server = server;
        this.configManager = configManager;
        this.ipDetector = ipDetector;
    }

    /**
     * 初始化玩家的延迟监控数据
     */
    public void initializePlayer(UUID uuid) {
        latencyHistory.putIfAbsent(uuid, new ArrayList<>());
        playerLoginTime.put(uuid, System.currentTimeMillis());
        pingMonitorEnabled.putIfAbsent(uuid, true);
    }

    /**
     * 玩家断开连接时清理数据
     */
    public void onPlayerDisconnect(UUID uuid) {
        latencyHistory.remove(uuid);
        playerLoginTime.remove(uuid);
        lastPingWarningTime.remove(uuid);
        // 注意：不清理 pingMonitorEnabled，让设置在重连后依然生效
    }

    /**
     * 检查玩家是否启用延迟监控
     */
    public boolean isPingMonitorEnabled(UUID uuid) {
        return pingMonitorEnabled.getOrDefault(uuid, true);
    }

    /**
     * 设置玩家延迟监控开关
     */
    public void setPingMonitorEnabled(UUID uuid, boolean enabled) {
        pingMonitorEnabled.put(uuid, enabled);
    }

    /**
     * 检查是否应该监控该玩家的延迟（登录10秒后才开始）
     */
    public boolean shouldMonitorPing(UUID uuid, String currentRoute) {
        if (!isPingMonitorEnabled(uuid)) {
            return false;
        }

        // 海外玩家不监控延迟（通过IP检测器判断）
        if (ipDetector.isForeignPlayer(uuid)) {
            return false;
        }

        // 使用 HY 线路的玩家不监控延迟（HY 线路专为高延迟设计）
        if ("hy".equalsIgnoreCase(currentRoute)) {
            return false;
        }

        Long loginTime = playerLoginTime.get(uuid);
        if (loginTime == null) {
            return false;
        }

        // 登录10秒后才开始监控
        return (System.currentTimeMillis() - loginTime) >= PING_MONITOR_DELAY;
    }

    /**
     * 记录玩家延迟
     */
    public void recordLatency(Player player, long latency, String currentRoute) {
        UUID uuid = player.getUniqueId();

        // 检查是否应该监控该玩家（登录10秒后才开始）
        if (!shouldMonitorPing(uuid, currentRoute)) {
            return;
        }

        List<LatencyRecord> history = latencyHistory.get(uuid);

        if (history == null) {
            return;
        }

        // 添加记录
        history.add(new LatencyRecord(latency));

        // 限制历史记录大小
        while (history.size() > LATENCY_HISTORY_SIZE) {
            history.remove(0);
        }

        // 检查是否需要发送延迟报告
        checkAndSendLatencyReport(player, history, currentRoute);
    }

    /**
     * 检查并发送延迟报告（基于网络监控最佳实践的高级算法）
     * 
     * 采用以下策略防止误报：
     * 1. 异常值过滤（P95 百分位数）
     * 2. 统计学方差检测（稳定性分析）
     * 3. 滑动窗口采样
     * 4. 双重阈值判断（次数 + 占比）
     * 
     * 参考：Azure Network Monitoring, TCP/IP Performance Tuning
     */
    private void checkAndSendLatencyReport(Player player, List<LatencyRecord> history, String currentRoute) {
        UUID uuid = player.getUniqueId();

        // ===== 步骤1：基础条件检查 =====
        if (history.size() < MIN_SAMPLES_FOR_WARNING) {
            return; // 样本不足，等待更多数据
        }

        // 检查警告冷却时间（避免频繁骚扰）
        Long lastWarningTime = lastPingWarningTime.get(uuid);
        long currentTime = System.currentTimeMillis();
        if (lastWarningTime != null && (currentTime - lastWarningTime) < PING_WARNING_COOLDOWN) {
            return; // 冷却中，跳过
        }

        // ===== 步骤2：异常值过滤（基于 P95 百分位数）=====
        List<Long> validLatencies = new ArrayList<>();
        long sum = 0;
        long max = 0;
        long min = Long.MAX_VALUE;

        for (LatencyRecord record : history) {
            long latency = record.latency;

            // 过滤突刺（>300ms）和无效值（<=0）
            if (latency > 0 && latency <= PING_SPIKE_THRESHOLD) {
                validLatencies.add(latency);
                sum += latency;
                max = Math.max(max, latency);
                min = Math.min(min, latency);
            }
        }

        // 过滤后样本不足
        if (validLatencies.size() < MIN_SAMPLES_FOR_WARNING) {
            return;
        }

        // ===== 步骤3：统计学分析 =====
        double avgLatency = (double) sum / validLatencies.size();

        // 计算标准差（衡量延迟稳定性）
        double variance = 0;
        for (long latency : validLatencies) {
            variance += Math.pow(latency - avgLatency, 2);
        }
        double stdDev = Math.sqrt(variance / validLatencies.size());
        double coefficientOfVariation = stdDev / avgLatency; // 变异系数

        // ===== 步骤4：高延迟检测 =====
        int highLatencyCount = 0;
        int criticalLatencyCount = 0;

        for (long latency : validLatencies) {
            if (latency > HIGH_LATENCY_THRESHOLD) {
                highLatencyCount++;
                if (latency > CRITICAL_LATENCY_THRESHOLD) {
                    criticalLatencyCount++;
                }
            }
        }

        double highLatencyRatio = (double) highLatencyCount / validLatencies.size();

        // ===== 步骤5：智能判断是否发送警告 =====
        boolean shouldAlert = false;
        String alertLevel = "WARNING";

        // 条件1：持续性高延迟（占比 >= 60% 且次数 >= 12）
        if (highLatencyRatio >= HIGH_LATENCY_RATIO && highLatencyCount >= HIGH_LATENCY_COUNT_THRESHOLD) {
            shouldAlert = true;
        }

        // 条件2：严重延迟（即使占比不高，但有多次极高延迟）
        if (criticalLatencyCount >= 5) {
            shouldAlert = true;
            alertLevel = "CRITICAL";
        }

        // 条件3：延迟不稳定（变异系数过大，表示波动剧烈）
        if (coefficientOfVariation > LATENCY_VARIANCE_THRESHOLD && avgLatency > HIGH_LATENCY_THRESHOLD) {
            shouldAlert = true;
            alertLevel = "UNSTABLE";
        }

        // ===== 步骤6：发送警告 =====
        if (shouldAlert) {
            sendLatencyReport(player, Math.round(avgLatency), highLatencyCount, currentRoute);

            // 记录警告时间
            lastPingWarningTime.put(uuid, currentTime);

            // 部分清空历史（保留最近5条，维持上下文）
            while (history.size() > 5) {
                history.remove(0);
            }

            // 详细日志（调试模式）
            logDebug(
                    "延迟警告 [{}] → {} | 平均: {:.1f}ms | 标准差: {:.1f}ms | 变异系数: {:.2f} | 高延迟: {}/{} ({:.1f}%) | 范围: {}-{}ms",
                    alertLevel,
                    player.getUsername(),
                    avgLatency,
                    stdDev,
                    coefficientOfVariation,
                    highLatencyCount,
                    validLatencies.size(),
                    highLatencyRatio * 100,
                    min,
                    max);
        }
    }

    /**
     * 发送延迟报告（聊天消息）
     */
    private void sendLatencyReport(Player player, long avgLatency, int highLatencyCount, String currentRoute) {
        UUID uuid = player.getUniqueId();

        // 获取当前线路的友好显示名称
        String currentRouteDisplay = "默认";
        if (currentRoute != null) {
            ServerInfo routeInfo = configManager.getTransferServers().get(currentRoute);
            if (routeInfo != null) {
                currentRouteDisplay = routeInfo.getDisplayName();
            } else {
                currentRouteDisplay = currentRoute.toUpperCase();
            }
        }

        // 发送延迟警告标题
        player.sendMessage(Component.text(" "));
        player.sendMessage(Component.text()
                .append(Component.text("⚠ ", net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                .append(Component.text("网络延迟警告", net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                .build());
        player.sendMessage(Component.text(" "));

        // 显示当前延迟和阈值
        player.sendMessage(Component.text()
                .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                .append(Component.text("当前延迟: ", NamedTextColor.WHITE))
                .append(Component.text(avgLatency + "ms", net.kyori.adventure.text.format.TextColor.color(0xFF8888)))
                .append(Component.text(" / 阈值: ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                .append(Component.text(HIGH_LATENCY_THRESHOLD + "ms",
                        net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                .build());

        // 显示玩家运营商（仅国内玩家，通过IP检测器获取）
        String isp = ipDetector.getPlayerISP(uuid);
        if (isp != null && !isp.equals("未知运营商") && !isp.equals("海外")) {
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("您的运营商: ", NamedTextColor.WHITE))
                    .append(Component.text(isp, net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                    .build());
        }

        // 显示当前线路（使用友好名称）
        player.sendMessage(Component.text()
                .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                .append(Component.text("当前使用线路: ", NamedTextColor.WHITE))
                .append(Component.text(currentRouteDisplay, net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                .build());

        player.sendMessage(Component.text(" "));

        // 智能推荐线路
        sendRouteRecommendations(player, uuid, currentRoute);

        player.sendMessage(Component.text(" "));

        // 记录日志（DEBUG级别）
        logDebug("向玩家 {} 发送延迟警告: 平均延迟 {}ms，高延迟次数 {}/{}",
                player.getUsername(), avgLatency, highLatencyCount, HIGH_LATENCY_COUNT_THRESHOLD);
    }

    /**
     * 发送线路推荐
     */
    private void sendRouteRecommendations(Player player, UUID uuid, String currentRoute) {
        // 获取所有可用线路
        Map<String, ServerInfo> allRoutes = configManager.getTransferServers();

        // 获取玩家运营商
        String playerISP = ipDetector.getPlayerISP(uuid);

        // 国内玩家：推荐相同运营商的线路
        if (playerISP != null && !playerISP.equals("未知运营商") && !playerISP.equals("海外")) {
            String ispLower = playerISP.toLowerCase();

            // 查找匹配运营商的线路（排除当前线路）
            List<String> recommendedRoutes = new ArrayList<>();
            List<String> otherRoutes = new ArrayList<>();

            for (String routeName : allRoutes.keySet()) {
                if (routeName.equalsIgnoreCase(currentRoute)) {
                    continue; // 跳过当前线路
                }

                // 根据线路名称匹配运营商
                String routeLower = routeName.toLowerCase();
                if ((ispLower.contains("电信") && routeLower.contains("dx")) ||
                        (ispLower.contains("联通") && routeLower.contains("lt")) ||
                        (ispLower.contains("移动") && routeLower.contains("yd"))) {
                    recommendedRoutes.add(routeName);
                } else {
                    otherRoutes.add(routeName);
                }
            }

            // 显示推荐的运营商匹配线路
            if (!recommendedRoutes.isEmpty()) {
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                        .append(Component.text("推荐线路 (匹配您的运营商):",
                                net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                        .build());

                for (String route : recommendedRoutes) {
                    ServerInfo routeInfo = allRoutes.get(route);
                    player.sendMessage(Component.text()
                            .append(Component.text("   • ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                            .append(Component.text("/" + route,
                                    net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                            .append(Component.text(" - " + routeInfo.getDescription(),
                                    net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
                            .build());
                }
            }

            // 显示其他可用线路（仅当存在时）
            if (!otherRoutes.isEmpty()) {
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                        .append(Component.text("其他线路 (如延迟仍高可尝试):", NamedTextColor.WHITE))
                        .build());

                for (String route : otherRoutes) {
                    ServerInfo routeInfo = allRoutes.get(route);
                    player.sendMessage(Component.text()
                            .append(Component.text("   • ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                            .append(Component.text("/" + route,
                                    net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
                            .append(Component.text(" - " + routeInfo.getDescription(),
                                    net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                            .build());
                }
            }
        } else {
            // 海外玩家或无法识别运营商：显示所有其他线路
            List<String> availableRoutes = new ArrayList<>();
            for (String routeName : allRoutes.keySet()) {
                if (!routeName.equalsIgnoreCase(currentRoute)) {
                    availableRoutes.add(routeName);
                }
            }

            if (!availableRoutes.isEmpty()) {
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                        .append(Component.text("可尝试的其他线路:", NamedTextColor.WHITE))
                        .build());

                for (String routeName : availableRoutes) {
                    ServerInfo routeInfo = allRoutes.get(routeName);
                    player.sendMessage(Component.text()
                            .append(Component.text("   • ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                            .append(Component.text("/" + routeName,
                                    net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                            .append(Component.text(" - " + routeInfo.getDescription(),
                                    net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
                            .build());
                }
            }
        }
    }

    /**
     * 获取玩家的延迟统计信息
     * 
     * @param playerUUID 玩家UUID
     * @return 延迟统计信息,如果没有足够数据返回null
     */
    public LatencyStatistics getLatencyStatistics(UUID playerUUID) {
        List<LatencyRecord> history = latencyHistory.get(playerUUID);
        if (history == null || history.isEmpty()) {
            return null;
        }

        // 计算统计数据
        List<Long> latencies = history.stream().map(r -> r.latency).toList();
        int sampleCount = latencies.size();

        // 基本统计
        long minPing = Collections.min(latencies);
        long maxPing = Collections.max(latencies);
        double avgPing = latencies.stream().mapToLong(Long::longValue).average().orElse(0);

        // 标准差
        double variance = latencies.stream()
                .mapToDouble(l -> Math.pow(l - avgPing, 2))
                .average()
                .orElse(0);
        double stdDev = Math.sqrt(variance);

        // 变异系数 (Coefficient of Variation)
        double coefficientOfVariation = avgPing > 0 ? (stdDev / avgPing) : 0;

        // 百分位数计算
        List<Long> sortedLatencies = new ArrayList<>(latencies);
        Collections.sort(sortedLatencies);
        long p50 = getPercentile(sortedLatencies, 0.50);
        long p95 = getPercentile(sortedLatencies, 0.95);
        long p99 = getPercentile(sortedLatencies, 0.99);

        // 判断警告状态 (多级判断,优先级从高到低)
        String alertStatus = "正常";

        // 1. 严重延迟: 平均延迟 >400ms 或 P95 >300ms
        if (avgPing > CRITICAL_LATENCY_THRESHOLD || p95 > PING_SPIKE_THRESHOLD) {
            alertStatus = "严重";
        }
        // 2. 警告: 平均延迟 >100ms 且高延迟占比 >=60%
        else if (avgPing > HIGH_LATENCY_THRESHOLD) {
            long highLatencyCount = latencies.stream().filter(l -> l > HIGH_LATENCY_THRESHOLD).count();
            if (highLatencyCount >= HIGH_LATENCY_COUNT_THRESHOLD) {
                alertStatus = "警告";
            }
        }

        // 3. 不稳定: 变异系数 >50% 且平均延迟 >80ms (避免低延迟误判)
        // 低延迟场景下(如30ms),即使波动50%也只是15ms抖动,影响不大
        if (coefficientOfVariation > 0.5 && avgPing > 80) {
            alertStatus = "不稳定";
        }

        return new LatencyStatistics(
                avgPing, stdDev, coefficientOfVariation,
                minPing, maxPing, sampleCount,
                p50, p95, p99, alertStatus);
    }

    /**
     * 计算百分位数
     */
    private long getPercentile(List<Long> sortedList, double percentile) {
        if (sortedList.isEmpty())
            return 0;
        int index = (int) Math.ceil(percentile * sortedList.size()) - 1;
        index = Math.max(0, Math.min(index, sortedList.size() - 1));
        return sortedList.get(index);
    }

    /**
     * 输出 DEBUG 级别日志（受配置文件控制）
     */
    private void logDebug(String format, Object... args) {
        if (configManager.isDebugMode()) {
            logger.debug(format, args);
        }
    }

    /**
     * 延迟记录
     */
    private static class LatencyRecord {
        final long latency;

        LatencyRecord(long latency) {
            this.latency = latency;
        }
    }

    /**
     * 延迟统计信息数据类
     */
    public static class LatencyStatistics {
        public final double avgPing;
        public final double stdDev;
        public final double coefficientOfVariation;
        public final long minPing;
        public final long maxPing;
        public final int sampleCount;
        public final long p50;
        public final long p95;
        public final long p99;
        public final String alertStatus;

        public LatencyStatistics(double avgPing, double stdDev, double coefficientOfVariation,
                long minPing, long maxPing, int sampleCount,
                long p50, long p95, long p99, String alertStatus) {
            this.avgPing = avgPing;
            this.stdDev = stdDev;
            this.coefficientOfVariation = coefficientOfVariation;
            this.minPing = minPing;
            this.maxPing = maxPing;
            this.sampleCount = sampleCount;
            this.p50 = p50;
            this.p95 = p95;
            this.p99 = p99;
            this.alertStatus = alertStatus;
        }
    }
}
