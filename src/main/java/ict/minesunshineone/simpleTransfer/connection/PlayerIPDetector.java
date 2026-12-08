package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.geoip.GeoIPManager;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.UUID;

/**
 * 玩家IP检测器
 * 负责：
 * 1. IP地理位置检测（国家、省份、城市）
 * 2. 运营商识别（电信、联通、移动等）
 * 3. Floodgate/Geyser玩家检测
 * 4. 构建玩家上下文信息
 */
public class PlayerIPDetector {

    private final Logger logger;
    private final ConfigManager configManager;
    private final GeoIPManager geoIPManager;

    // 玩家IP信息缓存 UUID -> IPInfo（有界 + 过期保护，防止异常场景泄漏）
    private final Cache<UUID, IPInfo> ipInfoCache = Caffeine.newBuilder()
            .maximumSize(10000)
            .expireAfterAccess(Duration.ofHours(6))
            .build();

    // ========== Floodgate/Geyser 检测（可选，使用 MethodHandle 避免编译时依赖与反射分配开销） ==========
    private static final FloodgateBridge UNAVAILABLE = new FloodgateBridge(null, null);
    private volatile FloodgateBridge floodgateBridge;

    private record FloodgateBridge(MethodHandle getInstance, MethodHandle isFloodgatePlayer) {
    }

    public PlayerIPDetector(Logger logger, ConfigManager configManager, GeoIPManager geoIPManager) {
        this.logger = logger;
        this.configManager = configManager;
        this.geoIPManager = geoIPManager;
    }

    /**
     * 初始化Floodgate反射接口
     */
    private synchronized FloodgateBridge initFloodgateReflection() {
        FloodgateBridge existing = floodgateBridge;
        if (existing != null) {
            return existing;
        }
        try {
            Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Method getInstanceMethod = apiClass.getMethod("getInstance");
            // FloodgateApi#isFloodgatePlayer(java.util.UUID)
            Method isFloodgateMethod = apiClass.getMethod("isFloodgatePlayer", UUID.class);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle getInstanceHandle = lookup.unreflect(getInstanceMethod)
                    .asType(MethodType.methodType(Object.class));
            MethodHandle isFloodgateHandle = lookup.unreflect(isFloodgateMethod)
                    .asType(MethodType.methodType(boolean.class, Object.class, UUID.class));
            Object apiInstance = getInstanceHandle.invokeExact();
            if (apiInstance != null) {
                FloodgateBridge bridge = new FloodgateBridge(getInstanceHandle, isFloodgateHandle);
                floodgateBridge = bridge;
                logDebug("检测到 Floodgate API，可启用 Geyser/Floodgate 绕过逻辑");
                return bridge;
            }
        } catch (ClassNotFoundException e) {
            logDebug("未检测到 Floodgate API，跳过 Geyser 绕过功能");
        } catch (Throwable e) {
            logger.warn("尝试初始化 Floodgate 反射接口时出错，将禁用 Geyser 绕过：{}", e.getMessage());
        }
        floodgateBridge = UNAVAILABLE;
        return UNAVAILABLE;
    }

    /**
     * 判断指定 UUID 是否为 Floodgate（Geyser/Bedrock）玩家。若未加载 Floodgate API，返回 false。
     */
    public boolean isFloodgatePlayer(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        FloodgateBridge bridge = floodgateBridge;
        if (bridge == null) {
            bridge = initFloodgateReflection();
        }
        if (bridge == UNAVAILABLE) {
            return false;
        }

        try {
            Object apiInstance = bridge.getInstance.invokeExact();
            if (apiInstance == null) {
                return false;
            }
            return (boolean) bridge.isFloodgatePlayer.invokeExact(apiInstance, uuid);
        } catch (Throwable e) {
            logger.warn("调用 Floodgate API 检测时出错: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 检测IP信息（在异步登录线程中执行）
     */
    public IPInfo detectIPInfo(Player player) {
        if (player == null || !player.isActive()) {
            return null;
        }
        UUID uuid = player.getUniqueId();

        try {
            InetSocketAddress remoteAddress = player.getRemoteAddress();
            InetAddress address = remoteAddress == null ? null : remoteAddress.getAddress();
            if (address == null) {
                return null;
            }

            // 使用 GeoIP 检测地理位置
            IPInfo info = new IPInfo();

            // 获取详细地理位置信息（包括国家、省份、城市、运营商）
            // Snapshot readiness before lookup so publication during login never turns a missing
            // database into a definitive negative match. A fresh login will sample it again.
            info.geoUnavailable = GeoIPManager.supportsLookup(address) && !geoIPManager.isAvailable();
            GeoIPManager.Location locationInfo = geoIPManager.lookup(address);
            if (locationInfo != null) {
                info.geoUnavailable = false;
            }
            String countryName = locationInfo == null ? null : locationInfo.country();
            String countryCode = "中国".equals(countryName) ? "CN" : countryName;
            String province = locationInfo == null ? null : locationInfo.province();
            String city = locationInfo == null ? null : locationInfo.city();
            String isp = locationInfo == null ? null : locationInfo.isp();

            // 设置国家、省份、城市信息
            info.country = countryName;
            info.province = province;
            info.city = city;

            // 设置运营商信息（优先使用 ip2region 的 ISP 信息）
            info.isp = isLocalAddress(address) ? "局域网" : detectISP(countryCode, isp);

            // 标记是否为海外玩家（用于延迟监控豁免）
            info.isForeign = countryCode != null && !"CN".equals(countryCode);
            info.formattedLocation = formatLocation(info);

            if (player.isActive()) {
                ipInfoCache.put(uuid, info);
                // 防止与 onPlayerDisconnect 竞态导致离线玩家残留缓存，同时不影响已重连的新会话
                if (!player.isActive()) {
                    ipInfoCache.asMap().remove(uuid, info);
                }
            }

            // 记录详细日志（仅在 DEBUG 模式下拼接字符串）
            if (configManager.isDebugMode()) {
                StringBuilder location = new StringBuilder(info.country == null ? "未知" : info.country);
                if (province != null) {
                    location.append(' ').append(province);
                }
                if (city != null) {
                    location.append(' ').append(city);
                }
                logger.debug("IP地理位置 {} → {} - {} [{}]",
                        player.getUsername(), location, info.isp, address.getHostAddress());
            }

            return info;
        } catch (Exception e) {
            logger.error("IP检测失败 {}: {}", player.getUsername(), e.getMessage());
            return null;
        }
    }

    private static boolean isLocalAddress(InetAddress address) {
        return address.isSiteLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress();
    }

    /**
     * 检测运营商（基于 ip2region 数据库）
     */
    private String detectISP(String countryCode, String ispFromDB) {
        if (countryCode == null) {
            return "未知运营商";
        }
        if (!"CN".equals(countryCode)) {
            return "海外";
        }

        // 使用 ip2region 的 ISP 信息
        if (ispFromDB != null && !ispFromDB.isEmpty()) {
            return ispFromDB; // 电信/联通/移动/教育网/etc
        }

        return "未知运营商";
    }

    private static String formatLocation(IPInfo info) {
        StringBuilder location = new StringBuilder(32);

        // 添加国家
        if (info.country != null && !info.country.equals("未知")) {
            location.append(info.country);
        }

        // 添加省份
        if (info.province != null && !info.province.isEmpty() && !"0".equals(info.province)) {
            if (!location.isEmpty()) {
                location.append(' ');
            }
            location.append(info.province);
        }

        // 添加城市
        if (info.city != null && !info.city.isEmpty() && !"0".equals(info.city)) {
            if (!location.isEmpty()) {
                location.append(' ');
            }
            location.append(info.city);
        }

        // 添加运营商（只在有效且不是"未知运营商"时添加）
        if (info.isp != null && !info.isp.equals("未知") && !info.isp.equals("未知运营商")) {
            if (!location.isEmpty()) {
                location.append(' ');
            }
            location.append(info.isp);
        }

        return location.isEmpty() ? null : location.toString();
    }

    IPInfo getIPInfo(UUID uuid) {
        return uuid == null ? null : ipInfoCache.getIfPresent(uuid);
    }

    /**
     * 获取玩家的地理位置信息
     */
    public String getPlayerLocation(UUID uuid) {
        IPInfo info = getIPInfo(uuid);
        return info == null ? null : info.formattedLocation;
    }

    /**
     * 获取玩家的运营商信息（给延迟监控器使用）
     */
    public String getPlayerISP(UUID uuid) {
        IPInfo info = getIPInfo(uuid);
        return info != null ? info.isp : null;
    }

    /**
     * 判断是否为海外玩家（给延迟监控器使用）
     */
    public boolean isForeignPlayer(UUID uuid) {
        IPInfo info = getIPInfo(uuid);
        return info != null && info.isForeign;
    }

    /**
     * 创建玩家上下文
     * 供PlayerLoginMiddleware使用
     */
    public TransferRule.PlayerContext createPlayerContext(Player player) {
        if (player == null) {
            return null;
        }
        UUID uuid = player.getUniqueId();
        IPInfo info = getIPInfo(uuid);

        if (info == null) {
            return null;
        }

        InetSocketAddress virtualHost = player.getVirtualHost().orElse(null);
        String hostname = virtualHost != null && virtualHost.getHostString() != null
                ? virtualHost.getHostString() : "unknown";
        int port = virtualHost != null ? virtualHost.getPort() : 25565;

        // hasHistory 需要从 PlayerRouteManager 获取，这里先传 false，由调用方设置
        return new TransferRule.PlayerContext(
                info.country,
                info.province,
                info.isp,
                false, // hasHistory - 由调用方设置
                uuid,
                hostname,
                port,
                info.geoUnavailable);
    }

    /**
     * 玩家断开连接时清理数据
     */
    public void onPlayerDisconnect(UUID uuid) {
        if (uuid != null) {
            ipInfoCache.invalidate(uuid);
        }
    }

    void shutdown() {
        ipInfoCache.invalidateAll();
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
     * IP信息
     */
    public static class IPInfo {
        public String country;
        public String province;
        public String city;
        public String isp;
        public boolean isForeign; // 是否为海外玩家（用于延迟监控豁免）
        boolean geoUnavailable;
        String formattedLocation;
    }
}
