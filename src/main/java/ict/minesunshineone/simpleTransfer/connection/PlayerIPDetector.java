package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.geoip.GeoIPManager;
import org.slf4j.Logger;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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

    // 玩家IP信息缓存 UUID -> IPInfo
    private final Map<UUID, IPInfo> ipInfoCache = new ConcurrentHashMap<>();

    // ========== Floodgate/Geyser 检测（可选，使用反射避免编译时依赖） ==========
    private volatile boolean floodgateInitAttempted = false;
    private volatile boolean floodgateAvailable = false;
    private Class<?> floodgateApiClass = null;
    private Method floodgateGetInstance = null;
    private Method floodgateIsFloodgatePlayer = null;

    public PlayerIPDetector(Logger logger, ConfigManager configManager, GeoIPManager geoIPManager) {
        this.logger = logger;
        this.configManager = configManager;
        this.geoIPManager = geoIPManager;
    }

    /**
     * 初始化Floodgate反射接口
     */
    private synchronized void initFloodgateReflection() {
        if (floodgateInitAttempted)
            return;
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
        } finally {
            floodgateInitAttempted = true;
        }
    }

    /**
     * 判断指定 UUID 是否为 Floodgate（Geyser/Bedrock）玩家。若未加载 Floodgate API，返回 false。
     */
    public boolean isFloodgatePlayer(UUID uuid) {
        if (!floodgateInitAttempted)
            initFloodgateReflection();
        if (!floodgateAvailable)
            return false;

        try {
            Object apiInstance = floodgateGetInstance.invoke(null);
            Object result = floodgateIsFloodgatePlayer.invoke(apiInstance, uuid);
            if (result instanceof Boolean)
                return (Boolean) result;
        } catch (IllegalAccessException | InvocationTargetException e) {
            logger.warn("调用 Floodgate API 检测时出错: {}", e.getMessage());
        }
        return false;
    }

    /**
     * 检测IP信息（异步）
     */
    public void detectIPInfo(Player player) {
        UUID uuid = player.getUniqueId();

        try {
            InetAddress address = player.getRemoteAddress().getAddress();
            String ip = address.getHostAddress();

            // 使用 GeoIP 检测地理位置
            IPInfo info = new IPInfo();

            // 获取详细地理位置信息（包括国家、省份、城市、运营商）
            GeoIPManager.Location locationInfo = geoIPManager.lookup(address);
            String countryName = locationInfo == null ? null : locationInfo.country();
            String countryCode = "中国".equals(countryName) ? "CN" : countryName;
            String province = locationInfo == null ? null : locationInfo.province();
            String city = locationInfo == null ? null : locationInfo.city();
            String isp = locationInfo == null ? null : locationInfo.isp();

            // 设置国家信息
            if (countryName != null) {
                info.country = countryName;
            } else {
                info.country = null;
            }

            // 设置省份和城市
            info.province = province;
            info.city = city;

            // 设置运营商信息（优先使用 ip2region 的 ISP 信息）
            info.isp = address.isSiteLocalAddress() || address.isLoopbackAddress()
                    ? "局域网" : detectISP(countryCode, isp);

            // 标记是否为海外玩家（用于延迟监控豁免）
            info.isForeign = countryCode != null && !"CN".equals(countryCode);

            if (player.isActive()) {
                ipInfoCache.put(uuid, info);
            }

            // 记录详细日志（DEBUG级别）
            StringBuilder location = new StringBuilder(info.country == null ? "未知" : info.country);
            if (province != null)
                location.append(" ").append(province);
            if (city != null)
                location.append(" ").append(city);

            logDebug("IP地理位置 {} → {} - {} [{}]",
                    player.getUsername(), location.toString(), info.isp, ip);

        } catch (Exception e) {
            logger.error("IP检测失败 {}: {}", player.getUsername(), e.getMessage());
        }
    }

    /**
     * 检测运营商（基于 ip2region 数据库）
     */
    private String detectISP(String countryCode, String ispFromDB) {
        // 局域网 IP

        // 如果不是中国大陆，返回海外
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
            if (location.length() > 0)
                location.append(" ");
            location.append(info.province);
        }

        // 添加城市
        if (info.city != null && !info.city.isEmpty() && !"0".equals(info.city)) {
            if (location.length() > 0)
                location.append(" ");
            location.append(info.city);
        }

        // 添加运营商（只在有效且不是"未知运营商"时添加）
        if (info.isp != null && !info.isp.equals("未知") && !info.isp.equals("未知运营商")) {
            if (location.length() > 0)
                location.append(" ");
            location.append(info.isp);
        }

        return location.length() > 0 ? location.toString() : null;
    }

    /**
     * 获取玩家的运营商信息（给延迟监控器使用）
     */
    public String getPlayerISP(UUID uuid) {
        IPInfo info = ipInfoCache.get(uuid);
        return info != null ? info.isp : null;
    }

    /**
     * 判断是否为海外玩家（给延迟监控器使用）
     */
    public boolean isForeignPlayer(UUID uuid) {
        IPInfo info = ipInfoCache.get(uuid);
        return info != null && info.isForeign;
    }

    /**
     * 创建玩家上下文
     * 供PlayerLoginMiddleware使用
     */
    public TransferRule.PlayerContext createPlayerContext(Player player) {
        UUID uuid = player.getUniqueId();
        IPInfo info = ipInfoCache.get(uuid);

        if (info == null) {
            return null;
        }

        String hostname = player.getVirtualHost()
                .map(address -> address.getHostString())
                .orElse("unknown");

        int port = player.getVirtualHost()
                .map(address -> address.getPort())
                .orElse(25565);

        // hasHistory 需要从 PlayerRouteManager 获取，这里先传 false，由调用方设置
        return new TransferRule.PlayerContext(
                info.country,
                info.province,
                info.isp,
                false, // hasHistory - 由调用方设置
                uuid,
                hostname,
                port);
    }

    /**
     * 玩家断开连接时清理数据
     */
    public void onPlayerDisconnect(UUID uuid) {
        ipInfoCache.remove(uuid);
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
    }
}
