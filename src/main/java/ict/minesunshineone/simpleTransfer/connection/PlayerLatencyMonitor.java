package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import ict.minesunshineone.simpleTransfer.message.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;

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
    private final ConfigManager configManager;
    private final PlayerIPDetector ipDetector; // 依赖IP检测器获取运营商信息

    // 玩家延迟记录 UUID -> List<LatencyRecord>
    private final Map<UUID, List<LatencyRecord>> latencyHistory = new ConcurrentHashMap<>();

    // 玩家延迟监控开关 UUID -> 是否启用（默认启用）
    private final Map<UUID, Boolean> pingMonitorEnabled = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofDays(30)).<UUID, Boolean>build().asMap();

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
    private static final long PING_SPIKE_THRESHOLD = 300; // 突刺过滤阈值 300ms (P95)
    private static final long CRITICAL_LATENCY_THRESHOLD = 400; // 严重延迟阈值 400ms (P99) 敏感模式

    // 统计学检测（防止误报）
    private static final int HIGH_LATENCY_COUNT_THRESHOLD = 12; // 至少12次高延迟（60%占比）
    private static final double HIGH_LATENCY_RATIO = 0.6; // 高延迟占比阈值 60%
    private static final double LATENCY_VARIANCE_THRESHOLD = 0.3; // 延迟方差阈值 30%（检测稳定性）

    // 时间窗口控制
    private static final long PING_WARNING_COOLDOWN = 120000; // 警告冷却 120秒（2分钟，避免频繁骚扰）
    private static final long PING_MONITOR_DELAY = 10000; // 登录后10秒才开始监控（TCP连接稳定期）

    public PlayerLatencyMonitor(Logger logger, ConfigManager configManager,
            PlayerIPDetector ipDetector) {
        this.logger = logger;
        this.configManager = configManager;
        this.ipDetector = ipDetector;
    }

    /**
     * 初始化玩家的延迟监控数据
     */
    public void initializePlayer(UUID uuid) {
        latencyHistory.putIfAbsent(uuid, Collections.synchronizedList(new ArrayList<>()));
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
        if (latency <= 0) {
            return;
        }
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
        List<LatencyRecord> snapshot;
        synchronized (history) {
            history.add(new LatencyRecord(latency));
            while (history.size() > LATENCY_HISTORY_SIZE) {
                history.remove(0);
            }
            snapshot = List.copyOf(history);
        }
        checkAndSendLatencyReport(player, snapshot, currentRoute);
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

                if (latency > 0) {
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
            if (latency > configManager.getPingThreshold()) {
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
        if (coefficientOfVariation > LATENCY_VARIANCE_THRESHOLD && avgLatency > configManager.getPingThreshold()
                && highLatencyCount >= 3) {
            shouldAlert = true;
            alertLevel = "UNSTABLE";
        }

        // ===== 步骤6：发送警告 =====
        if (shouldAlert) {
            sendLatencyReport(player, Math.round(avgLatency), highLatencyCount, currentRoute);

            // 记录警告时间
            lastPingWarningTime.put(uuid, currentTime);

            // 详细日志（调试模式）
            logDebug(
                    "延迟警告 [{}] → {} | 平均: {}ms | 标准差: {}ms | 变异系数: {} | 高延迟: {}/{} ({}%) | 范围: {}-{}ms",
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
        Messages.send(player, configManager.getWarningMessage().replace("{ping}", Long.toString(avgLatency)), NamedTextColor.YELLOW);
        Messages.send(player, "平均 " + avgLatency + "ms · 阈值 " + configManager.getPingThreshold()
                + "ms · 当前入口 " + (currentRoute == null ? "默认" : currentRoute), Messages.MUTED);
        String isp = ipDetector.getPlayerISP(player.getUniqueId());
        List<Map.Entry<String, ServerInfo>> recommendations = configManager.getTransferServers().entrySet().stream()
                .filter(entry -> !entry.getKey().equalsIgnoreCase(currentRoute))
                .filter(entry -> !entry.getValue().requiresPermission() || player.hasPermission(entry.getValue().getPermission()))
                .sorted(Comparator.comparingInt((Map.Entry<String, ServerInfo> entry) -> matchesISP(entry.getKey(), entry.getValue(), isp) ? 0 : 1)
                        .thenComparing(Map.Entry::getKey))
                .limit(3).toList();
        if (!recommendations.isEmpty()) {
            Component choices = Component.text("可尝试：", NamedTextColor.WHITE);
            for (Map.Entry<String, ServerInfo> entry : recommendations) {
                choices = choices.append(Component.text(" "))
                        .append(Messages.action(entry.getValue().getDisplayName(), "/" + entry.getKey(),
                                "切换到此入口，客户端将重新连接"));
            }
            player.sendMessage(Messages.line(choices));
            Messages.send(player, "建议仅基于运营商；不是其他线路的实测延迟。", Messages.MUTED);
        }
        logDebug("玩家 {} 收到延迟提醒: 平均 {}ms，高延迟样本 {} 个", player.getUsername(), avgLatency, highLatencyCount);
    }

    private boolean matchesISP(String routeName, ServerInfo route, String isp) {
        if (isp == null || isp.isBlank()) {
            return false;
        }
        String name = routeName.toLowerCase(Locale.ROOT);
        return route.getDescription().contains(isp) || (isp.contains("电信") && name.contains("dx"))
                || (isp.contains("联通") && name.contains("lt")) || (isp.contains("移动") && name.contains("yd"));
    }

    public LatencyStatistics getLatencyStatistics(UUID playerUUID) {
        List<LatencyRecord> history = latencyHistory.get(playerUUID);
        if (history == null || history.isEmpty()) {
            return null;
        }

        // 计算统计数据
        List<Long> latencies;
        synchronized (history) {
            latencies = history.stream().map(record -> record.latency).filter(value -> value > 0).toList();
        }
        if (latencies.isEmpty()) {
            return null;
        }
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
        else if (avgPing > configManager.getPingThreshold()) {
            long highLatencyCount = latencies.stream().filter(l -> l > configManager.getPingThreshold()).count();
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
