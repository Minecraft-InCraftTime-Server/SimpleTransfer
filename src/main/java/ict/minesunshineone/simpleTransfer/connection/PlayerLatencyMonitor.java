package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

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

    // 玩家延迟记录 UUID -> 固定大小环形缓冲区（有界 + 过期保护，防止异常场景泄漏）
    private final Map<UUID, LatencyWindow> latencyHistory = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofHours(6)).<UUID, LatencyWindow>build().asMap();

    // 玩家延迟监控开关 UUID -> 是否启用（默认启用）
    private final Map<UUID, Boolean> pingMonitorEnabled = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofDays(30)).<UUID, Boolean>build().asMap();

    // 玩家最后一次收到延迟警告的时间 UUID -> 时间戳(毫秒)
    private final Map<UUID, Long> lastPingWarningTime = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofHours(6)).<UUID, Long>build().asMap();

    // 玩家登录时间 UUID -> 时间戳(毫秒) - 用于延迟监控延迟启动
    private final Map<UUID, Long> playerLoginTime = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofHours(6)).<UUID, Long>build().asMap();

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
    private static final long PING_WARNING_COOLDOWN = 120000L; // 警告冷却 120秒（2分钟，避免频繁骚扰）
    private static final long PING_MONITOR_DELAY = 10000L; // 登录后10秒才开始监控（TCP连接稳定期）

    public PlayerLatencyMonitor(Logger logger, ConfigManager configManager,
            PlayerIPDetector ipDetector) {
        this.logger = logger;
        this.configManager = configManager;
        this.ipDetector = ipDetector;
    }

    /**
     * 初始化玩家的延迟监控数据（快速重连时重置窗口和警告冷却，避免沿用旧线路样本）
     */
    public void initializePlayer(UUID uuid) {
        if (uuid == null) {
            return;
        }
        latencyHistory.put(uuid, new LatencyWindow());
        playerLoginTime.put(uuid, System.currentTimeMillis());
        lastPingWarningTime.remove(uuid);
        pingMonitorEnabled.putIfAbsent(uuid, Boolean.TRUE);
    }

    /**
     * 玩家断开连接时清理数据
     */
    public void onPlayerDisconnect(UUID uuid) {
        if (uuid == null) {
            return;
        }
        latencyHistory.remove(uuid);
        playerLoginTime.remove(uuid);
        lastPingWarningTime.remove(uuid);
        // 注意：不清理 pingMonitorEnabled，让设置在重连后依然生效
    }

    void shutdown() {
        latencyHistory.clear();
        playerLoginTime.clear();
        lastPingWarningTime.clear();
        pingMonitorEnabled.clear();
    }

    boolean isInitialized(UUID uuid) {
        return uuid != null && latencyHistory.containsKey(uuid);
    }

    /**
     * 检查玩家是否启用延迟监控
     */
    public boolean isPingMonitorEnabled(UUID uuid) {
        return uuid == null || pingMonitorEnabled.getOrDefault(uuid, Boolean.TRUE);
    }

    /**
     * 设置玩家延迟监控开关
     */
    public void setPingMonitorEnabled(UUID uuid, boolean enabled) {
        if (uuid != null) {
            pingMonitorEnabled.put(uuid, enabled);
        }
    }

    /**
     * 检查是否应该监控该玩家的延迟（登录10秒后才开始）
     */
    public boolean shouldMonitorPing(UUID uuid, String currentRoute) {
        if (uuid == null || !isPingMonitorEnabled(uuid)) {
            return false;
        }

        // 使用 HY 线路的玩家不监控延迟（HY 线路专为高延迟设计）
        if ("hy".equalsIgnoreCase(currentRoute)) {
            return false;
        }

        // 海外玩家不监控延迟（通过IP检测器判断）
        if (ipDetector.isForeignPlayer(uuid)) {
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
        if (player == null || latency <= 0) {
            return;
        }
        UUID uuid = player.getUniqueId();

        // 检查是否应该监控该玩家（登录10秒后才开始）
        if (!shouldMonitorPing(uuid, currentRoute)) {
            return;
        }

        LatencyWindow window = latencyHistory.get(uuid);
        if (window == null) {
            return;
        }

        // 无包装对象分配地写入环形缓冲区，仅在满足样本数且冷却结束时创建快照
        long[] snapshot = window.addAndSnapshotIfReady(latency, uuid, lastPingWarningTime);
        if (snapshot != null) {
            checkAndSendLatencyReport(player, snapshot, currentRoute);
        }
    }

    /**
     * 检查并发送延迟报告（基于网络监控最佳实践的高级算法）
     */
    private void checkAndSendLatencyReport(Player player, long[] history, String currentRoute) {
        UUID uuid = player.getUniqueId();
        if (history.length < MIN_SAMPLES_FOR_WARNING || !latencyHistory.containsKey(uuid)) {
            return;
        }
        Long lastWarningTime = lastPingWarningTime.get(uuid);
        long currentTime = System.currentTimeMillis();
        if (lastWarningTime != null && currentTime - lastWarningTime < PING_WARNING_COOLDOWN) {
            return;
        }
        long sum = 0;
        long max = 0;
        long min = Long.MAX_VALUE;
        int highLatencyCount = 0;
        int criticalLatencyCount = 0;
        int threshold = configManager.getPingThreshold();
        for (long latency : history) {
            sum += latency;
            if (latency > max) {
                max = latency;
            }
            if (latency < min) {
                min = latency;
            }
            if (latency > threshold) {
                highLatencyCount++;
                if (latency > CRITICAL_LATENCY_THRESHOLD) {
                    criticalLatencyCount++;
                }
            }
        }
        double avgLatency = (double) sum / history.length;
        double variance = 0;
        for (long latency : history) {
            double difference = latency - avgLatency;
            variance += difference * difference;
        }
        double stdDev = Math.sqrt(variance / history.length);
        double coefficientOfVariation = avgLatency > 0 ? (stdDev / avgLatency) : 0;
        double highLatencyRatio = (double) highLatencyCount / history.length;
        boolean shouldAlert = highLatencyRatio >= HIGH_LATENCY_RATIO && highLatencyCount >= HIGH_LATENCY_COUNT_THRESHOLD;
        String alertLevel = "WARNING";
        if (criticalLatencyCount >= 5) {
            shouldAlert = true;
            alertLevel = "CRITICAL";
        }
        if (coefficientOfVariation > LATENCY_VARIANCE_THRESHOLD && avgLatency > threshold && highLatencyCount >= 3) {
            shouldAlert = true;
            alertLevel = "UNSTABLE";
        }
        if (!shouldAlert || !latencyHistory.containsKey(uuid)) {
            return;
        }
        boolean reserved = lastWarningTime == null
                ? lastPingWarningTime.putIfAbsent(uuid, currentTime) == null
                : lastPingWarningTime.replace(uuid, lastWarningTime, currentTime);
        if (!reserved) {
            return;
        }
        // 二次检查避免与 onPlayerDisconnect 并发导致已离线 UUID 重新写入 lastPingWarningTime
        if (!latencyHistory.containsKey(uuid)) {
            lastPingWarningTime.remove(uuid, currentTime);
            return;
        }
        sendLatencyReport(player, Math.round(avgLatency), highLatencyCount, currentRoute, threshold);
        logDebug("延迟警告 [{}] → {} | 平均: {}ms | 标准差: {}ms | 变异系数: {} | 高延迟: {}/{} ({}%) | 范围: {}-{}ms",
                alertLevel, player.getUsername(), avgLatency, stdDev, coefficientOfVariation,
                highLatencyCount, history.length, highLatencyRatio * 100, min, max);
    }

    /**
     * 发送延迟报告（聊天消息）
     */
    private void sendLatencyReport(Player player, long avgLatency, int highLatencyCount, String currentRoute, int threshold) {
        String warningTemplate = configManager.getWarningMessage();
        if (warningTemplate == null) {
            warningTemplate = "您的延迟较高 ({ping}ms)";
        }
        Messages.send(player, warningTemplate.replace("{ping}", Long.toString(avgLatency)), NamedTextColor.YELLOW);
        Messages.send(player, "平均 " + avgLatency + "ms · 阈值 " + threshold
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
        if (isp == null || isp.isBlank() || route == null) {
            return false;
        }
        String description = route.getDescription();
        if (description != null && description.contains(isp)) {
            return true;
        }
        String name = routeName.toLowerCase(Locale.ROOT);
        return (isp.contains("电信") && name.contains("dx"))
                || (isp.contains("联通") && name.contains("lt"))
                || (isp.contains("移动") && name.contains("yd"));
    }

    public LatencyStatistics getLatencyStatistics(UUID playerUUID) {
        if (playerUUID == null) {
            return null;
        }
        LatencyWindow window = latencyHistory.get(playerUUID);
        if (window == null) {
            return null;
        }

        long[] samples = window.snapshot();
        int sampleCount = samples.length;
        if (sampleCount == 0) {
            return null;
        }

        int threshold = configManager.getPingThreshold();
        long minPing = Long.MAX_VALUE;
        long maxPing = Long.MIN_VALUE;
        long sum = 0;
        int highLatencyCount = 0;
        for (long sample : samples) {
            sum += sample;
            if (sample < minPing) {
                minPing = sample;
            }
            if (sample > maxPing) {
                maxPing = sample;
            }
            if (sample > threshold) {
                highLatencyCount++;
            }
        }
        double avgPing = (double) sum / sampleCount;

        // 标准差与变异系数（避免装箱和 Math.pow）
        double varianceSum = 0;
        for (long sample : samples) {
            double diff = sample - avgPing;
            varianceSum += diff * diff;
        }
        double stdDev = Math.sqrt(varianceSum / sampleCount);
        double coefficientOfVariation = avgPing > 0 ? (stdDev / avgPing) : 0;

        // 原地对基本类型数组排序计算百分位数（零装箱）
        Arrays.sort(samples);
        long p50 = getPercentile(samples, 0.50);
        long p95 = getPercentile(samples, 0.95);
        long p99 = getPercentile(samples, 0.99);

        // 判断警告状态 (多级判断，优先级从高到低: 严重 > 警告 > 不稳定 > 正常)
        String alertStatus = "正常";
        if (avgPing > CRITICAL_LATENCY_THRESHOLD || p95 > PING_SPIKE_THRESHOLD) {
            alertStatus = "严重";
        } else if (avgPing > threshold && highLatencyCount >= HIGH_LATENCY_COUNT_THRESHOLD) {
            alertStatus = "警告";
        } else if (coefficientOfVariation > 0.5 && avgPing > 80) {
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
    private static long getPercentile(long[] sortedSamples, double percentile) {
        if (sortedSamples.length == 0) {
            return 0;
        }
        int index = (int) Math.ceil(percentile * sortedSamples.length) - 1;
        index = Math.max(0, Math.min(index, sortedSamples.length - 1));
        return sortedSamples[index];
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
     * 固定容量原始类型环形缓冲区（零样本对象分配）
     */
    private static final class LatencyWindow {
        private final long[] buffer = new long[LATENCY_HISTORY_SIZE];
        private int head;
        private int count;

        synchronized long[] addAndSnapshotIfReady(long latency, UUID uuid, Map<UUID, Long> lastWarningMap) {
            buffer[head] = latency;
            head = (head + 1) % buffer.length;
            if (count < buffer.length) {
                count++;
            }
            if (count < MIN_SAMPLES_FOR_WARNING) {
                return null;
            }
            Long lastWarning = lastWarningMap.get(uuid);
            if (lastWarning != null && System.currentTimeMillis() - lastWarning < PING_WARNING_COOLDOWN) {
                return null;
            }
            return copySamples();
        }

        synchronized long[] snapshot() {
            if (count == 0) {
                return new long[0];
            }
            return copySamples();
        }

        private long[] copySamples() {
            long[] result = new long[count];
            if (count < buffer.length) {
                System.arraycopy(buffer, 0, result, 0, count);
            } else {
                int firstPart = buffer.length - head;
                System.arraycopy(buffer, head, result, 0, firstPart);
                if (head > 0) {
                    System.arraycopy(buffer, 0, result, firstPart, head);
                }
            }
            return result;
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
