package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import ict.minesunshineone.simpleTransfer.geoip.GeoIPManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;

/**
 * 玩家连接管理器
 * 负责：
 * 1. 记录玩家上次使用的线路
 * 2. 玩家登录时自动转移到上次的线路
 * 3. 监控玩家延迟并生成报告
 * 4. IP地理位置检测（需要外部API）
 */
public class PlayerConnectionManager {
    
    private final Logger logger;
    private final ProxyServer server;
    private final ConfigManager configManager;
    private final DatabaseManager databaseManager;
    private final GeoIPManager geoIPManager;
    
    // 玩家上次使用的线路 UUID -> 线路名
    private final Map<UUID, String> lastRoutes = new ConcurrentHashMap<>();
    
    // 玩家延迟记录 UUID -> List<LatencyRecord>
    private final Map<UUID, List<LatencyRecord>> latencyHistory = new ConcurrentHashMap<>();
    
    // 玩家IP信息缓存 UUID -> IPInfo
    private final Map<UUID, IPInfo> ipInfoCache = new ConcurrentHashMap<>();
    
    // 等待转移的玩家消息 UUID -> 待发送消息
    private final Map<UUID, List<Component>> pendingMessages = new ConcurrentHashMap<>();
    
    // 玩家最后一次自动转移的时间 UUID -> 时间戳(毫秒)
    private final Map<UUID, Long> lastAutoTransferTime = new ConcurrentHashMap<>();
    
    // 本次登录已手动转发的玩家（用于避免自动转移重复提示）
    private final Set<UUID> manualTransferThisSession = ConcurrentHashMap.newKeySet();
    
    // 玩家延迟监控开关 UUID -> 是否启用（默认启用）
    private final Map<UUID, Boolean> pingMonitorEnabled = new ConcurrentHashMap<>();
    
    // 玩家最后一次收到延迟警告的时间 UUID -> 时间戳(毫秒)
    private final Map<UUID, Long> lastPingWarningTime = new ConcurrentHashMap<>();
    
    // 服务器连接失败记录 玩家UUID -> (服务器名 -> 失败时间戳)
    private final Map<UUID, Map<String, Long>> serverFailureRecord = new ConcurrentHashMap<>();
    
    // 玩家登录时间 UUID -> 时间戳(毫秒)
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
    private static final long AUTO_TRANSFER_COOLDOWN = 10000; // 自动转移冷却 10秒
    private static final long PING_WARNING_COOLDOWN = 120000; // 警告冷却 120秒（2分钟，避免频繁骚扰）
    private static final long PING_MONITOR_DELAY = 10000; // 登录后10秒才开始监控（TCP连接稳定期）
    
    // 异步数据库操作线程池
    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SimpleTransfer-DB");
        thread.setDaemon(true);  // 守护线程，不阻止 JVM 关闭
        return thread;
    });
    
    public PlayerConnectionManager(Logger logger, ProxyServer server, ConfigManager configManager, 
                                   Path dataPath) {
        this.logger = logger;
        this.server = server;
        this.configManager = configManager;
        
        // 初始化数据库管理器
        this.databaseManager = new DatabaseManager(logger, dataPath, configManager);
        
        // 初始化 GeoIP 管理器
        this.geoIPManager = new GeoIPManager(logger, dataPath, configManager);
        
        // 不再启动时加载所有记录，改为懒加载（玩家登录时按需加载）
        logger.info("线路记录采用懒加载模式，将在玩家登录时按需从数据库读取");
    }

    // ========== Floodgate/Geyser 检测（可选，使用反射避免编译时依赖） ==========
    private volatile boolean floodgateInitAttempted = false;
    private volatile boolean floodgateAvailable = false;
    private Class<?> floodgateApiClass = null;
    private Method floodgateGetInstance = null;
    private Method floodgateIsFloodgatePlayer = null;

    private synchronized void initFloodgateReflection() {
        if (floodgateInitAttempted) return;
        floodgateInitAttempted = true;
        try {
            floodgateApiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            floodgateGetInstance = floodgateApiClass.getMethod("getInstance");
            // FloodgateApi#isFloodgatePlayer(java.util.UUID)
            floodgateIsFloodgatePlayer = floodgateApiClass.getMethod("isFloodgatePlayer", java.util.UUID.class);
            Object apiInstance = floodgateGetInstance.invoke(null);
            if (apiInstance != null) {
                floodgateAvailable = true;
                logDebug("检测到 Floodgate API，可启用 Geyser/Floodgate 绕过逻辑");
            }
        } catch (ClassNotFoundException e) {
            logDebug("未检测到 Floodgate API，跳过 Geyser 绕过功能");
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            logger.warn("尝试初始化 Floodgate 反射接口时出错，将禁用 Geyser 绕过：{}", e.getMessage());
        }
    }

    /**
     * 判断指定 UUID 是否为 Floodgate（Geyser/Bedrock）玩家。若未加载 Floodgate API，返回 false。
     */
    public boolean isFloodgatePlayer(UUID uuid) {
        if (!floodgateInitAttempted) initFloodgateReflection();
        if (!floodgateAvailable) return false;

        try {
            Object apiInstance = floodgateGetInstance.invoke(null);
            Object result = floodgateIsFloodgatePlayer.invoke(apiInstance, uuid);
            if (result instanceof Boolean) return (Boolean) result;
        } catch (IllegalAccessException | InvocationTargetException e) {
            logger.warn("调用 Floodgate API 检测时出错: {}", e.getMessage());
        }
        return false;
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
     * 玩家登录时初始化数据
     */
    public void initializePlayer(Player player) {
        UUID uuid = player.getUniqueId();
        // 若为 Geyser/Floodgate 玩家，跳过本插件的处理
        if (isFloodgatePlayer(uuid)) {
            logDebug("玩家 {} 被识别为 Geyser/Floodgate 玩家，跳过 SimpleTransfer 初始化", player.getUsername());
            return;
        }
        
        // 初始化延迟历史
        latencyHistory.putIfAbsent(uuid, new ArrayList<>());
        
        // 记录登录时间（用于延迟10秒后才开始监控）
        playerLoginTime.put(uuid, System.currentTimeMillis());
        
        // 默认启用延迟监控
        pingMonitorEnabled.putIfAbsent(uuid, true);
        
        // 如果玩家没有历史线路记录，尝试从数据库加载
        boolean hasExistingRoute = lastRoutes.containsKey(uuid);
        if (!hasExistingRoute) {
            String savedRoute = loadPlayerRoute(uuid);
            if (savedRoute != null) {
                lastRoutes.put(uuid, savedRoute);
                hasExistingRoute = true;
                logDebug("玩家 {} 从数据库加载线路记录: {}", player.getUsername(), savedRoute);

                CompletableFuture.supplyAsync(() -> databaseManager.saveRoute(uuid, savedRoute, player.getUsername()), databaseExecutor)
                        .exceptionally(e -> {
                            logger.error("更新玩家 {} 的用户名记录时出错", player.getUsername(), e);
                            return false;
                        });
            }
        }

        // 获取IP信息（异步,仅在第一次连接时检测）
        if (!ipInfoCache.containsKey(uuid)) {
            detectIPInfo(player, hasExistingRoute);
        } else {
            applyRulesForPlayer(player, hasExistingRoute);
        }
    }
    
    /**
     * 根据规则为玩家分配或覆写线路
     * @param player 当前玩家
     * @param hasHistory 是否已经存在历史线路（true 表示允许覆盖已有线路）
     */
    private void applyRulesForPlayer(Player player, boolean hasHistory) {
        if (!configManager.isRulesEnabled()) {
            return;
        }

        UUID uuid = player.getUniqueId();
        IPInfo info = ipInfoCache.get(uuid);

        if (info == null) {
            logDebug("玩家 {} IP 信息未就绪，暂不应用路由规则", player.getUsername());
            return;
        }

        String hostname = player.getVirtualHost()
                .map(address -> address.getHostString())
                .orElse("unknown");

        TransferRule.PlayerContext context = new TransferRule.PlayerContext(
                info.country,
                info.province,
                info.isp,
                hasHistory,
                uuid,
                hostname
        );

        List<TransferRule> rules = configManager.getTransferRules();
        if (rules.isEmpty()) {
            return;
        }

        for (TransferRule rule : rules) {
            if (!rule.matches(context)) {
                continue;
            }

            String targetRoute = rule.executeAction();

            if (targetRoute == null) {
                logDebug("玩家 {} 匹配规则 [{}]，执行 skip 动作", player.getUsername(), rule.getName());
                return;
            }

            if (!configManager.getTransferServers().containsKey(targetRoute)) {
                logger.warn("规则 [{}] 指定的线路 {} 不存在，玩家 {} 跳过此规则", rule.getName(), targetRoute, player.getUsername());
                continue;
            }

            if (isServerRecentlyFailed(uuid, targetRoute)) {
                logger.warn("玩家 {} 匹配规则 [{}] 但目标线路 {} 最近连接失败，跳过此规则", player.getUsername(), rule.getName(), targetRoute);
                continue;
            }

            String previousRoute = lastRoutes.get(uuid);
            if (previousRoute != null && previousRoute.equalsIgnoreCase(targetRoute)) {
                logDebug("玩家 {} 匹配规则 [{}]，已在线路 {}，无需调整", player.getUsername(), rule.getName(), targetRoute.toUpperCase());
                return;
            }

            lastRoutes.put(uuid, targetRoute);

            if (hasHistory && previousRoute != null) {
                logger.info("玩家 {} 匹配规则 [{}]，线路从 {} 切换为 {}", player.getUsername(), rule.getName(), previousRoute.toUpperCase(), targetRoute.toUpperCase());
            } else {
                logDebug("玩家 {} 匹配规则 [{}]，分配 {} 线路", player.getUsername(), rule.getName(), targetRoute.toUpperCase());
            }

            CompletableFuture.supplyAsync(() -> databaseManager.saveRoute(uuid, targetRoute, player.getUsername()), databaseExecutor)
                    .thenAccept(saved -> {
                        if (!saved) {
                            logger.warn("保存玩家 {} 的线路 {} 时失败", player.getUsername(), targetRoute);
                        }
                    })
                    .exceptionally(e -> {
                        logger.error("保存玩家 {} 的线路记录时发生异常", player.getUsername(), e);
                        return null;
                    });
            return;
        }

        if (!hasHistory) {
            if (configManager.isTransferTimeoutProtectionEnabled()) {
                String safeServer = getSafeServer(uuid);
                logDebug("玩家 {} 未匹配任何有效规则，使用安全服务器: {}", player.getUsername(), safeServer);
                lastRoutes.put(uuid, safeServer);
            } else {
                logDebug("玩家 {} 未匹配任何规则，不自动分配线路", player.getUsername());
            }
        }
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
    public boolean shouldMonitorPing(UUID uuid) {
        if (!isPingMonitorEnabled(uuid)) {
            return false;
        }
        
        // 海外玩家不监控延迟（物理距离导致延迟高是正常的）
        IPInfo ipInfo = ipInfoCache.get(uuid);
        if (ipInfo != null && ipInfo.isForeign) {
            return false;
        }
        
        // 使用 HY 线路的玩家不监控延迟（HY 线路专为高延迟设计）
        String currentRoute = lastRoutes.get(uuid);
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
     * 尝试自动转移玩家到上次的线路
     * @return true 如果执行了转移，false 如果没有转移
     */
    public boolean tryAutoTransfer(Player player) {
        UUID uuid = player.getUniqueId();
        // Floodgate 玩家跳过自动转移
        if (isFloodgatePlayer(uuid)) {
            logDebug("玩家 {} 为 Geyser/Floodgate，跳过自动转移", player.getUsername());
            return false;
        }
        
        // 检查本次登录是否已手动转发（避免重复提示）
        if (manualTransferThisSession.remove(uuid)) {
            logDebug("玩家 {} 本次登录已手动转发，跳过自动转移", player.getUsername());
            return false;
        }
        
        // 懒加载：如果内存中没有记录，从数据库读取
        String lastRoute = lastRoutes.get(uuid);
        if (lastRoute == null) {
            lastRoute = loadPlayerRoute(uuid);
            if (lastRoute != null) {
                lastRoutes.put(uuid, lastRoute);
                logDebug("玩家 {} 从数据库加载线路记录: {}", player.getUsername(), lastRoute);
            }
        }
        
        // 检查是否有上次的线路记录
        if (lastRoute == null || !configManager.getTransferServers().containsKey(lastRoute)) {
            logDebug("玩家 {} 没有上次线路记录或线路已失效", player.getUsername());
            return false;
        }
        
        // 检查冷却时间，防止频繁重连
        Long lastTransferTime = lastAutoTransferTime.get(uuid);
        long currentTime = System.currentTimeMillis();
        
        if (lastTransferTime != null && (currentTime - lastTransferTime) < AUTO_TRANSFER_COOLDOWN) {
            long remainingCooldown = (AUTO_TRANSFER_COOLDOWN - (currentTime - lastTransferTime)) / 1000;
            logDebug("玩家 {} 已在线路 [{}] 上，跳过自动转移 (冷却中，剩余 {}秒)", 
                       player.getUsername(), lastRoute.toUpperCase(), remainingCooldown);
            
            // 不需要单独提示，欢迎消息会显示当前线路
            return false; // 跳过自动转移
        }
        
        // 立即自动转移到上次的线路（在登录时直接执行，避免连接默认服务器）
        ServerInfo serverInfo = configManager.getTransferServers().get(lastRoute);
        String location = getPlayerLocation(uuid);
        if (location != null) {
            logger.info("{} [{}] 自动转移到上次线路 [{}]", 
                player.getUsername(), location, 
                serverInfo != null ? serverInfo.getDescription() : lastRoute.toUpperCase());
        } else {
            logger.info("{} 自动转移到上次线路 [{}]", 
                player.getUsername(), 
                serverInfo != null ? serverInfo.getDescription() : lastRoute.toUpperCase());
        }
        autoTransferToLastRoute(player, lastRoute);
        
        // 记录本次转移时间
        lastAutoTransferTime.put(uuid, currentTime);
        
        return true; // 已执行转移
    }
    
    /**
     * 玩家断开连接时调用
     */
    public void onPlayerDisconnect(UUID uuid) {
        // 清理缓存
        latencyHistory.remove(uuid);
        ipInfoCache.remove(uuid);
        pendingMessages.remove(uuid);
        manualTransferThisSession.remove(uuid);
        playerLoginTime.remove(uuid);
        lastPingWarningTime.remove(uuid);
        
        // 清理服务器失败记录
        cleanupFailureRecords(uuid);
        
        // 注意：不清理 lastAutoTransferTime 和 pingMonitorEnabled，让设置在重连后依然生效
    }
    
    /**
     * 标记玩家本次登录已手动转发（避免自动转移重复提示）
     * 同时记录冷却时间，防止后续重连时自动转移
     */
    public void markManualTransferThisSession(UUID uuid) {
        manualTransferThisSession.add(uuid);
        // 手动转发时也记录冷却时间，防止多次重连时重复自动转移
        lastAutoTransferTime.put(uuid, System.currentTimeMillis());
    }
    
    /**
     * 记录玩家使用的线路
     */
    public void recordRoute(Player player, String routeName) {
        UUID uuid = player.getUniqueId();
        // Floodgate 玩家不记录线路
        if (isFloodgatePlayer(uuid)) {
            logDebug("不记录 Geyser/Floodgate 玩家 {} 的线路", player.getUsername());
            return;
        }
        lastRoutes.put(uuid, routeName);
        
        logger.info("记录玩家 {} 使用线路: {}", player.getUsername(), routeName);
        
        // 异步保存到数据库
        CompletableFuture.supplyAsync(() -> databaseManager.saveRoute(uuid, routeName, player.getUsername()), databaseExecutor)
            .thenAccept(saved -> {
                if (saved) {
                    logDebug("异步保存线路记录成功: {} -> {}", player.getUsername(), routeName);
                } else {
                    logger.warn("异步保存线路记录失败: {} -> {}", player.getUsername(), routeName);
                }
            })
            .exceptionally(e -> {
                logger.error("异步保存线路记录时发生异常: {} -> {}", player.getUsername(), routeName, e);
                return null;
            });
    }

    /**
     * 更新离线玩家的线路记录
     */
    public CompletableFuture<Boolean> updateOfflineRoute(UUID targetUuid, String routeName,
                                                         String targetDisplayName, String operatorDisplayName) {
        lastRoutes.put(targetUuid, routeName);

        String displayName = targetDisplayName != null ? targetDisplayName : targetUuid.toString();
        String operatorName = operatorDisplayName != null ? operatorDisplayName : "未知操作源";

        logDebug("管理员 {} 将玩家 {} ({}) 的线路记录更新为 {}", operatorName, displayName, targetUuid, routeName);

        return CompletableFuture.supplyAsync(() -> databaseManager.saveRoute(targetUuid, routeName, targetDisplayName), databaseExecutor)
                .thenApply(saved -> {
                    if (saved) {
                        logDebug("离线线路记录保存成功: {} -> {}", displayName, routeName);
                        return true;
                    }

                    logger.warn("离线线路记录保存失败: {} -> {}", displayName, routeName);
                    return false;
                })
                .exceptionally(e -> {
                    logger.error("更新离线玩家 {} ({}) 的线路记录时发生异常", displayName, targetUuid, e);
                    return false;
                });
    }
    
    /**
     * 获取玩家当前所在的线路
     */
    public String getCurrentRoute(UUID uuid) {
        return lastRoutes.get(uuid);
    }

    /**
     * 根据玩家名称查找 UUID（优先使用数据库记录）
     */
    public Optional<UUID> findPlayerUuidByName(String username) {
        return databaseManager.getUuidByUsername(username);
    }

    /**
     * 获取玩家最近一次记录的用户名
     */
    public Optional<String> getLastKnownUsername(UUID uuid) {
        return databaseManager.getLastUsername(uuid);
    }
    
    /**
     * 获取玩家的地理位置信息
     */
    public String getPlayerLocation(UUID uuid) {
        IPInfo info = ipInfoCache.get(uuid);
        if (info == null) {
            return null;
        }
        
        StringBuilder location = new StringBuilder();
        
        // 添加国家
        if (info.country != null && !info.country.equals("未知")) {
            location.append(info.country);
        }
        
        // 添加省份
        if (info.province != null && !info.province.isEmpty() && !"0".equals(info.province)) {
            if (location.length() > 0) location.append(" ");
            location.append(info.province);
        }
        
        // 添加城市
        if (info.city != null && !info.city.isEmpty() && !"0".equals(info.city)) {
            if (location.length() > 0) location.append(" ");
            location.append(info.city);
        }
        
        // 添加运营商（只在有效且不是"未知运营商"时添加）
        if (info.isp != null && !info.isp.equals("未知") && !info.isp.equals("未知运营商")) {
            if (location.length() > 0) location.append(" ");
            location.append(info.isp);
        }
        
        return location.length() > 0 ? location.toString() : null;
    }
    
    /**
     * 添加待发送消息（转移后发送）
     */
    public void addPendingMessage(UUID uuid, Component message) {
        pendingMessages.computeIfAbsent(uuid, k -> new ArrayList<>()).add(message);
    }
    
    /**
     * 发送待发送的消息
     */
    public void sendPendingMessages(Player player) {
        UUID uuid = player.getUniqueId();
        // Floodgate 玩家跳过消息发送（无需本插件发送）
        if (isFloodgatePlayer(uuid)) {
            logDebug("跳过向 Geyser/Floodgate 玩家 {} 发送待处理消息", player.getUsername());
            pendingMessages.remove(uuid);
            return;
        }
        List<Component> messages = pendingMessages.remove(uuid);
        
        if (messages != null && !messages.isEmpty()) {
            server.getScheduler()
                .buildTask(this, () -> {
                    for (Component msg : messages) {
                        player.sendMessage(msg);
                    }
                })
                .delay(2, TimeUnit.SECONDS)
                .schedule();
        }
    }
    
    /**
     * 自动转移到上次的线路
     */
    private void autoTransferToLastRoute(Player player, String routeName) {
        if (!player.isActive()) {
            logger.warn("玩家 {} 已离线，取消自动转移", player.getUsername());
            return;
        }
        
        ServerInfo serverInfo = configManager.getTransferServers().get(routeName);
        if (serverInfo == null) {
            logger.warn("线路 {} 不存在，取消自动转移", routeName);
            return;
        }
        
        try {
            // 静默转移，不显示提示消息，让玩家无缝切换
            // 玩家会在重新连接后看到欢迎消息
            
            // 执行转移
            java.net.InetSocketAddress targetAddress = new java.net.InetSocketAddress(
                serverInfo.getHost(), serverInfo.getPort());
            
            if (targetAddress.isUnresolved()) {
                logger.error("自动转移到线路 {} 失败: DNS 解析失败 (主机: {})", routeName, serverInfo.getHost());
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                        .append(Component.text("自动转移失败，请手动切换线路", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                        .build());
                return;
            }
            
            logDebug("自动转移 → {}:{} ({})", 
                serverInfo.getHost(), 
                serverInfo.getPort(),
                serverInfo.getDescription());
            
            player.transferToHost(targetAddress);
            
        } catch (IllegalArgumentException e) {
            logger.error("玩家 {} 自动转移失败 (版本不支持): {}", player.getUsername(), e.getMessage());
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("转移失败，客户端版本不支持", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
        } catch (Exception e) {
            logger.error("自动转移玩家 {} 失败: {}", player.getUsername(), e.getMessage(), e);
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("转移失败", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
        }
    }
    
    /**
     * 记录玩家延迟
     */
    public void recordLatency(Player player, long latency) {
        UUID uuid = player.getUniqueId();
        
        // 检查是否应该监控该玩家（登录10秒后才开始）
        if (!shouldMonitorPing(uuid)) {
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
        checkAndSendLatencyReport(player, history);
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
    private void checkAndSendLatencyReport(Player player, List<LatencyRecord> history) {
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
            sendLatencyReport(player, Math.round(avgLatency), highLatencyCount);
            
            // 记录警告时间
            lastPingWarningTime.put(uuid, currentTime);
            
            // 部分清空历史（保留最近5条，维持上下文）
            while (history.size() > 5) {
                history.remove(0);
            }
            
            // 详细日志（调试模式）
            logDebug("延迟警告 [{}] → {} | 平均: {:.1f}ms | 标准差: {:.1f}ms | 变异系数: {:.2f} | 高延迟: {}/{} ({:.1f}%) | 范围: {}-{}ms", 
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
    private void sendLatencyReport(Player player, long avgLatency, int highLatencyCount) {
        UUID uuid = player.getUniqueId();
        
        // 获取玩家信息
        IPInfo ipInfo = ipInfoCache.get(uuid);
        String currentRoute = lastRoutes.get(uuid);
        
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
                .append(Component.text(HIGH_LATENCY_THRESHOLD + "ms", net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                .build());
        
        // 显示玩家运营商（仅国内玩家）
        if (ipInfo != null && !ipInfo.isForeign && ipInfo.isp != null && !ipInfo.isp.equals("未知运营商")) {
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("您的运营商: ", NamedTextColor.WHITE))
                    .append(Component.text(ipInfo.isp, net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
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
        sendRouteRecommendations(player, ipInfo, currentRoute);
        
        player.sendMessage(Component.text(" "));
        
        // 记录日志（DEBUG级别）
        logDebug("向玩家 {} 发送延迟警告: 平均延迟 {}ms，高延迟次数 {}/{}",
            player.getUsername(), avgLatency, highLatencyCount, HIGH_LATENCY_COUNT_THRESHOLD);
    }
    
    /**
     * 发送线路推荐
     */
    private void sendRouteRecommendations(Player player, IPInfo ipInfo, String currentRoute) {
        // 获取所有可用线路
        java.util.Map<String, ServerInfo> allRoutes = configManager.getTransferServers();
        
        // 国内玩家：推荐相同运营商的线路
        if (ipInfo != null && !ipInfo.isForeign && ipInfo.isp != null && !ipInfo.isp.equals("未知运营商")) {
            String playerISP = ipInfo.isp.toLowerCase();
            
            // 查找匹配运营商的线路（排除当前线路）
            java.util.List<String> recommendedRoutes = new java.util.ArrayList<>();
            java.util.List<String> otherRoutes = new java.util.ArrayList<>();
            
            for (String routeName : allRoutes.keySet()) {
                if (routeName.equalsIgnoreCase(currentRoute)) {
                    continue; // 跳过当前线路
                }
                
                // 根据线路名称匹配运营商
                String routeLower = routeName.toLowerCase();
                if ((playerISP.contains("电信") && routeLower.contains("dx")) ||
                    (playerISP.contains("联通") && routeLower.contains("lt")) ||
                    (playerISP.contains("移动") && routeLower.contains("yd"))) {
                    recommendedRoutes.add(routeName);
                } else {
                    otherRoutes.add(routeName);
                }
            }
            
            // 显示推荐的运营商匹配线路
            if (!recommendedRoutes.isEmpty()) {
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                        .append(Component.text("推荐线路 (匹配您的运营商):", net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                        .build());
                
                for (String route : recommendedRoutes) {
                    ServerInfo routeInfo = allRoutes.get(route);
                    player.sendMessage(Component.text()
                            .append(Component.text("   • ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                            .append(Component.text("/" + route, net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                            .append(Component.text(" - " + routeInfo.getDescription(), net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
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
                            .append(Component.text("/" + route, net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
                            .append(Component.text(" - " + routeInfo.getDescription(), net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                            .build());
                }
            }
        } else {
            // 海外玩家或无法识别运营商：显示所有其他线路
            java.util.List<String> availableRoutes = new java.util.ArrayList<>();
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
                            .append(Component.text("/" + routeName, net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                            .append(Component.text(" - " + routeInfo.getDescription(), net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
                            .build());
                }
            }
        }
    }
    
    /**
     * 检测IP信息
     */
    private void detectIPInfo(Player player, boolean hasExistingRoute) {
        UUID uuid = player.getUniqueId();
        
        try {
            InetAddress address = player.getRemoteAddress().getAddress();
            String ip = address.getHostAddress();
            
            // 使用 GeoIP 检测地理位置
            IPInfo info = new IPInfo();
            
            // 获取详细地理位置信息（包括国家、省份、城市、运营商）
            String countryCode = geoIPManager.getCountryCode(address);
            String countryName = geoIPManager.getCountryName(address);
            String province = geoIPManager.getProvince(address);
            String city = geoIPManager.getCity(address);
            String isp = geoIPManager.getISP(address);
            
            // 设置国家信息
            if (countryName != null) {
                info.country = countryName;
            } else {
                info.country = "未知";
            }
            
            // 设置省份和城市
            info.province = province;
            info.city = city;
            
            // 设置运营商信息（优先使用 ip2region 的 ISP 信息）
            info.isp = detectISP(ip, countryCode, isp);
            
            // 标记是否为海外玩家（用于延迟监控豁免）
            info.isForeign = !"CN".equals(countryCode);
            
            ipInfoCache.put(uuid, info);
            
            // 记录详细日志（DEBUG级别）
            StringBuilder location = new StringBuilder(info.country);
            if (province != null) location.append(" ").append(province);
            if (city != null) location.append(" ").append(city);
            
            logDebug("IP地理位置 {} → {} - {} [{}]", 
                player.getUsername(), location.toString(), info.isp, ip);

            applyRulesForPlayer(player, hasExistingRoute);
            
        } catch (Exception e) {
            logger.error("IP检测失败 {}: {}", player.getUsername(), e.getMessage());
        }
    }
    
    /**
     * 检测运营商（基于 ip2region 数据库）
     */
    private String detectISP(String ip, String countryCode, String ispFromDB) {
        // 局域网 IP
        if (ip.startsWith("10.") || ip.startsWith("192.168.") || ip.startsWith("172.")) {
            return "局域网";
        }
        
        // 如果不是中国大陆，返回海外
        if (!"CN".equals(countryCode)) {
            return "海外";
        }
        
        // 使用 ip2region 的 ISP 信息
        if (ispFromDB != null && !ispFromDB.isEmpty()) {
            return ispFromDB; // 电信/联通/移动/教育网/etc
        }
        
        return "未知运营商";
    }
    
    /**
     * 从数据库加载单个玩家的线路记录（懒加载）
     */
    private String loadPlayerRoute(UUID uuid) {
        try {
            return databaseManager.getRoute(uuid);
        } catch (Exception e) {
            logger.error("从数据库加载玩家 {} 的线路记录失败", uuid, e);
            return null;
        }
    }
    
    /**
     * 关闭资源
     */
    public void shutdown() {
        logger.info("正在关闭连接管理器...");
        
        // 关闭数据库线程池（优雅关闭，等待未完成任务）
        if (databaseExecutor != null && !databaseExecutor.isShutdown()) {
            logger.info("正在关闭数据库线程池...");
            databaseExecutor.shutdown();
            try {
                // 等待最多 5 秒让任务完成
                if (!databaseExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                    logger.warn("数据库线程池未能在 5 秒内完成，强制关闭");
                    databaseExecutor.shutdownNow();
                } else {
                    logger.info("数据库线程池已正常关闭");
                }
            } catch (InterruptedException e) {
                logger.error("关闭数据库线程池时被中断", e);
                databaseExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        
        // 关闭数据库连接
        if (databaseManager != null) {
            databaseManager.close();
        }
        
        // 关闭 GeoIP 数据库
        if (geoIPManager != null) {
            geoIPManager.close();
        }
        
        logger.info("连接管理器已关闭");
    }
    
    /**
     * 管理员命令: 获取玩家状态信息
     */
    public String getPlayerStatusInfo(Player player) {
        UUID uuid = player.getUniqueId();
        
        // 获取延迟
        long ping = player.getPing();
        
        // 获取当前线路
        String currentRoute = lastRoutes.get(uuid);
        String routeDisplay = "默认";
        if (currentRoute != null) {
            ServerInfo routeInfo = configManager.getTransferServers().get(currentRoute);
            routeDisplay = routeInfo != null ? routeInfo.getDisplayName() : currentRoute.toUpperCase();
        }
        
        // 获取IP信息
        IPInfo ipInfo = ipInfoCache.get(uuid);
        StringBuilder status = new StringBuilder();
        
        status.append(" ➤ 当前延迟: ").append(ping).append("ms\n");
        status.append(" ➤ 当前线路: ").append(routeDisplay).append("\n");
        
        if (ipInfo != null) {
            status.append(" ➤ 位置信息: ");
            if (ipInfo.country != null) {
                status.append(ipInfo.country);
            }
            if (ipInfo.province != null) {
                status.append(" ").append(ipInfo.province);
            }
            if (ipInfo.city != null) {
                status.append(" ").append(ipInfo.city);
            }
            // 添加运营商（只在有效且不是"未知运营商"时添加）
            if (ipInfo.isp != null && !ipInfo.isp.equals("未知") && !ipInfo.isp.equals("未知运营商")) {
                status.append(" ").append(ipInfo.isp);
            }
            status.append("\n");
            
            status.append(" ➤ 玩家类型: ").append(ipInfo.isForeign ? "海外玩家" : "国内玩家").append("\n");
        } else {
            status.append(" ➤ IP信息: 未检测\n");
        }
        
        // 延迟监控状态
        boolean monitorEnabled = pingMonitorEnabled.getOrDefault(uuid, true);
        status.append(" ➤ 延迟监控: ").append(monitorEnabled ? "已启用" : "已禁用").append("\n");
        
        // 延迟历史
        List<LatencyRecord> history = latencyHistory.get(uuid);
        if (history != null && !history.isEmpty()) {
            long avgLatency = history.stream().mapToLong(r -> r.latency).sum() / history.size();
            status.append(" ➤ 平均延迟: ").append(avgLatency).append("ms (最近").append(history.size()).append("次记录)\n");
        }
        
        return status.toString();
    }
    
    /**
     * 管理员命令: 手动转移玩家线路
     */
    public void adminTransferPlayer(Player player, String routeName, ServerInfo serverInfo) {
    // 记录线路（立即更新内存）
    recordRoute(player, routeName);

    // 标记为手动转移（避免自动转移重复提示）
    markManualTransferThisSession(player.getUniqueId());

    try {
        // 使用目标主机:端口进行转移（与自动转移逻辑一致）
        java.net.InetSocketAddress targetAddress = new java.net.InetSocketAddress(
            serverInfo.getHost(), serverInfo.getPort());

        if (targetAddress.isUnresolved()) {
        logger.error("管理员手动转移到线路 {} 失败: DNS 解析失败 (主机: {})", routeName, serverInfo.getHost());
        player.sendMessage(Component.text()
            .append(Component.text(" ✘ ", NamedTextColor.RED))
            .append(Component.text("目标线路解析失败，请检查配置或主机名是否可达", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
            .build());
        return;
        }

        // 在玩家重连后显示的提示（与 TransferCommand 保持一致）
        addPendingMessage(player.getUniqueId(), Component.text(" "));
        addPendingMessage(player.getUniqueId(), Component.text()
            .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
            .append(Component.text("已切换到线路: ", NamedTextColor.WHITE))
            .append(Component.text(serverInfo.getDescription(), net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
            .build());
        addPendingMessage(player.getUniqueId(), Component.text()
            .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
            .append(Component.text("您当前在: ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
            .append(Component.text("[" + routeName.toUpperCase() + "] ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
            .append(Component.text(serverInfo.getDescription(), net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
            .build());
        addPendingMessage(player.getUniqueId(), Component.text(" "));

        // 执行实际转移
        player.transferToHost(targetAddress);

        logDebug("管理员手动转移玩家 {} 到线路 {}", player.getUsername(), routeName);

    } catch (IllegalArgumentException e) {
        // Transfer 协议不被客户端支持或参数错误
        logger.error("玩家 {} 手动转移失败 (版本/参数): {}", player.getUsername(), e.getMessage());
        player.sendMessage(Component.text()
            .append(Component.text(" ✘ ", NamedTextColor.RED))
            .append(Component.text("线路切换失败，客户端可能不支持 Transfer 协议", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
            .build());
    } catch (Exception e) {
        logger.error("管理员手动转移玩家 {} 到 {} 时发生错误", player.getUsername(), routeName, e);
        player.sendMessage(Component.text()
            .append(Component.text(" ✘ ", NamedTextColor.RED))
            .append(Component.text("转移失败: " + e.getMessage(), net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
            .build());
    }
    }
    
    /**
     * 获取玩家的延迟统计信息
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
            p50, p95, p99, alertStatus
        );
    }
    
    /**
     * 计算百分位数
     */
    private long getPercentile(List<Long> sortedList, double percentile) {
        if (sortedList.isEmpty()) return 0;
        int index = (int) Math.ceil(percentile * sortedList.size()) - 1;
        index = Math.max(0, Math.min(index, sortedList.size() - 1));
        return sortedList.get(index);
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
     * IP信息
     */
    private static class IPInfo {
        String country;
        String province;
        String city;
        String isp;
        boolean isForeign; // 是否为海外玩家（用于延迟监控豁免）
    }
    
    // ============================================================
    // 转移超时保护相关方法
    // ============================================================
    
    /**
     * 记录服务器连接失败
     * @param playerUuid 玩家UUID
     * @param serverName 服务器名称
     */
    public void recordServerFailure(UUID playerUuid, String serverName) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return;
        }
        
        Map<String, Long> failures = serverFailureRecord.computeIfAbsent(playerUuid, k -> new ConcurrentHashMap<>());
        failures.put(serverName, System.currentTimeMillis());
        
        logDebug("记录玩家 {} 连接服务器 {} 失败", playerUuid, serverName);
    }
    
    /**
     * 玩家成功连接到服务器时调用
     * 清除该服务器的失败记录
     * @param playerUuid 玩家UUID
     * @param serverName 服务器名称
     */
    public void onServerConnected(UUID playerUuid, String serverName) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return;
        }
        
        Map<String, Long> failures = serverFailureRecord.get(playerUuid);
        if (failures != null) {
            Long removed = failures.remove(serverName);
            if (removed != null) {
                logDebug("清除玩家 {} 对服务器 {} 的失败记录", playerUuid, serverName);
            }
        }
    }
    
    /**
     * 检查服务器是否最近连接失败过
     * @param playerUuid 玩家UUID
     * @param serverName 服务器名称
     * @return 是否在失败记忆时间内
     */
    public boolean isServerRecentlyFailed(UUID playerUuid, String serverName) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return false;
        }
        
        Map<String, Long> failures = serverFailureRecord.get(playerUuid);
        if (failures == null) {
            return false;
        }
        
        Long failureTime = failures.get(serverName);
        if (failureTime == null) {
            return false;
        }
        
        long memoryDuration = configManager.getFailureMemoryDuration() * 1000L;
        long elapsed = System.currentTimeMillis() - failureTime;
        
        if (elapsed > memoryDuration) {
            // 超过记忆时间，清除记录
            failures.remove(serverName);
            return false;
        }
        
        return true;
    }
    
    /**
     * 清理玩家的失败记录（玩家离开时调用）
     * @param playerUuid 玩家UUID
     */
    public void cleanupFailureRecords(UUID playerUuid) {
        serverFailureRecord.remove(playerUuid);
    }
    
    /**
     * 获取安全服务器（排除最近失败的服务器）
     * @param playerUuid 玩家UUID
     * @return 安全服务器名称，如果都失败则返回配置的fallback服务器
     */
    public String getSafeServer(UUID playerUuid) {
        String fallback = configManager.getFallbackServer();
        
        // 如果fallback服务器没有失败过，直接返回
        if (!isServerRecentlyFailed(playerUuid, fallback)) {
            return fallback;
        }
        
        // 尝试找一个没有失败过的服务器
        for (String serverName : configManager.getServers().keySet()) {
            if (!isServerRecentlyFailed(playerUuid, serverName)) {
                logDebug("玩家 {} 的fallback服务器 {} 最近失败过，使用备选服务器 {}", 
                    playerUuid, fallback, serverName);
                return serverName;
            }
        }
        
        // 如果所有服务器都失败过，清空失败记录并返回fallback
        logDebug("玩家 {} 所有服务器都失败过，清空失败记录", playerUuid);
        cleanupFailureRecords(playerUuid);
        return fallback;
    }
}
