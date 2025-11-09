package ict.minesunshineone.simpleTransfer.geoip;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.lionsoul.ip2region.xdb.Searcher;
import org.slf4j.Logger;

import java.io.*;
import java.net.InetAddress;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * GeoIP 管理器
 * 使用 ip2region 进行 IP 地理位置查询
 * 支持：国家、省份、城市、运营商（包括中国三大运营商）
 */
public class GeoIPManager {
    
    private final Logger logger;
    private final Path dataDirectory;
    private final Path dbFile;
    private final ConfigManager configManager;
    private Searcher searcher;
    
    // ip2region 数据库下载地址（GitHub 官方 - IPv4 版本）
    private static final String IP2REGION_DOWNLOAD_URL = "https://raw.githubusercontent.com/lionsoul2014/ip2region/master/data/ip2region_v4.xdb";
    
    public GeoIPManager(Logger logger, Path dataDirectory, ConfigManager configManager) {
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.dbFile = dataDirectory.resolve("ip2region_v4.xdb");
        this.configManager = configManager;
        
        initialize();
    }
    
    /**
     * 输出 DEBUG 级别日志（受配置文件控制）
     */
    private void logDebug(String format, Object... args) {
        if (configManager.isDebugMode()) {
            logger.debug(format, args);
        }
    }
    
    private void initialize() {
        try {
            // 如果数据库文件不存在，尝试下载
            if (!Files.exists(dbFile)) {
                logger.info("ip2region 数据库不存在，尝试下载...");
                downloadDatabase();
            }
            
            // 加载数据库到内存（完全基于内存的查询，速度最快）
            if (Files.exists(dbFile)) {
                byte[] cBuff = Searcher.loadContentFromFile(dbFile.toString());
                searcher = Searcher.newWithBuffer(cBuff);
                logger.info("ip2region 数据库已加载到内存: {} (大小: {} KB)", dbFile, cBuff.length / 1024);
            } else {
                logger.warn("ip2region 数据库不可用，IP 地理位置功能将被禁用");
                logger.warn("请手动下载 ip2region.xdb 到: {}", dbFile);
            }
        } catch (Exception e) {
            logger.error("初始化 ip2region 数据库失败", e);
        }
    }
    
    /**
     * 下载 ip2region 数据库
     */
    private void downloadDatabase() {
        // 尝试主下载源
        if (tryDownload(IP2REGION_DOWNLOAD_URL)) {
            return;
        }
        
        // 所有下载源失败
        logger.error("所有下载源均失败，请手动下载");
        logger.info("请访问 https://github.com/lionsoul2014/ip2region/tree/master/data");
        logger.info("手动下载 ip2region.xdb");
        logger.info("将文件放置到: {}", dbFile);
    }
    
    /**
     * 尝试从指定 URL 下载数据库
     */
    private boolean tryDownload(String downloadUrl) {
        try {
            logger.info("正在从 {} 下载 ip2region 数据库...", downloadUrl);
            
            URL url = new URL(downloadUrl);
            Path tempFile = dataDirectory.resolve("ip2region_v4.xdb.tmp");
            
            try (InputStream in = url.openStream()) {
                long bytes = Files.copy(in, tempFile, StandardCopyOption.REPLACE_EXISTING);
                logger.info("下载完成，共 {} MB", bytes / 1024 / 1024);
            }
            
            Files.move(tempFile, dbFile, StandardCopyOption.REPLACE_EXISTING);
            logger.info("ip2region 数据库已保存到: {}", dbFile);
            return true;
        } catch (Exception e) {
            logDebug("从 {} 下载失败: {}", downloadUrl, e.getMessage());
            return false;
        }
    }
    
    /**
     * 查询 IP 地址的完整地理信息
     * 格式: 国家|区域|省份|城市|ISP
     * 示例: 中国|0|北京|北京市|电信
     * 
     * @param address IP 地址
     * @return 地理信息字符串，如果查询失败返回 null
     */
    private String searchIp(InetAddress address) {
        if (searcher == null) {
            return null;
        }
        
        try {
            String ip = address.getHostAddress();
            return searcher.search(ip);
        } catch (Exception e) {
            logDebug("查询 IP {} 失败: {}", address.getHostAddress(), e.getMessage());
            return null;
        }
    }
    
    /**
     * 查询 IP 地址的国家信息
     * 
     * @param address IP 地址
     * @return 国家代码（如 CN, US），如果查询失败返回 null
     */
    public String getCountryCode(InetAddress address) {
        String region = searchIp(address);
        if (region == null) {
            return null;
        }
        
        // ip2region 格式: 国家|区域|省份|城市|ISP
        String[] parts = region.split("\\|");
        if (parts.length > 0) {
            String country = parts[0];
            // 转换为 ISO 代码
            if (country.contains("中国")) {
                return "CN";
            } else if (country.contains("美国")) {
                return "US";
            } else if (country.contains("日本")) {
                return "JP";
            } else if (country.contains("韩国")) {
                return "KR";
            } else if (country.contains("香港")) {
                return "HK";
            } else if (country.contains("台湾")) {
                return "TW";
            }
            return country; // 其他国家返回原名
        }
        return null;
    }
    
    /**
     * 查询 IP 地址的国家名称
     * 
     * @param address IP 地址
     * @return 国家名称（中文），如果查询失败返回 null
     */
    public String getCountryName(InetAddress address) {
        String region = searchIp(address);
        if (region == null) {
            return null;
        }
        
        String[] parts = region.split("\\|");
        if (parts.length > 0) {
            return parts[0]; // 返回国家名称
        }
        return null;
    }
    
    /**
     * 查询 IP 地址的省份
     * 
     * @param address IP 地址
     * @return 省份名称，如果查询失败返回 null
     */
    public String getProvince(InetAddress address) {
        String region = searchIp(address);
        if (region == null) {
            return null;
        }
        
        String[] parts = region.split("\\|");
        // xdb 格式: 国家|区域/省份|城市|ISP (共4个字段)
        if (parts.length > 1) {
            String province = parts[1];  // parts[1] 是区域/省份
            // 0 表示未知或不适用
            if (!"0".equals(province) && !province.isEmpty()) {
                return province;
            }
        }
        return null;
    }
    
    /**
     * 查询 IP 地址的城市
     * 
     * @param address IP 地址
     * @return 城市名称，如果查询失败返回 null
     */
    public String getCity(InetAddress address) {
        String region = searchIp(address);
        if (region == null) {
            return null;
        }
        
        String[] parts = region.split("\\|");
        // xdb 格式: 国家|区域/省份|城市|ISP (共4个字段)
        if (parts.length > 2) {
            String city = parts[2];  // parts[2] 是城市
            // 0 表示未知或不适用
            if (!"0".equals(city) && !city.isEmpty()) {
                return city;
            }
        }
        return null;
    }
    
    /**
     * 查询 IP 地址的 ISP（运营商）
     * 
     * @param address IP 地址
     * @return ISP 名称（如：电信、联通、移动），如果查询失败返回 null
     */
    public String getISP(InetAddress address) {
        String region = searchIp(address);
        if (region == null) {
            return null;
        }
        
        String[] parts = region.split("\\|");
        // xdb 格式: 国家|区域/省份|城市|ISP (共4个字段)
        if (parts.length > 3) {
            String isp = parts[3];  // parts[3] 是 ISP/运营商
            // 0 表示未知或不适用
            if (!"0".equals(isp) && !isp.isEmpty()) {
                return isp;
            }
        }
        return null;
    }
    
    /**
     * 判断 IP 是否在中国大陆
     * 
     * @param address IP 地址
     * @return true 如果是中国大陆 IP
     */
    public boolean isChinaMainland(InetAddress address) {
        String countryCode = getCountryCode(address);
        return "CN".equals(countryCode);
    }
    
    /**
     * 根据 IP 推荐线路（基于地理位置和运营商）
     * 
     * @param address IP 地址
     * @return 推荐的线路名称，如果无法确定返回 null
     */
    public String recommendRoute(InetAddress address) {
        String countryCode = getCountryCode(address);
        if (countryCode == null) {
            return null;
        }
        
        // 中国大陆 IP - 根据运营商推荐
        if ("CN".equals(countryCode)) {
            String isp = getISP(address);
            if (isp != null) {
                // 电信用户推荐电信线路
                if (isp.contains("电信")) {
                    return "dx";
                }
                // 联通用户推荐联通线路
                if (isp.contains("联通")) {
                    return "lt";
                }
                // 移动用户推荐移动线路
                if (isp.contains("移动")) {
                    return "yd";
                }
            }
            return null; // 其他运营商让玩家自己选择
        }
        
        // 海外 IP 推荐海外线路
        return "hy";
    }
    
    /**
     * 获取详细的地理位置信息字符串（用于日志记录）
     * 
     * @param address IP 地址
     * @return 格式化的地理位置字符串
     */
    public String getLocationString(InetAddress address) {
        String country = getCountryName(address);
        String province = getProvince(address);
        String city = getCity(address);
        String isp = getISP(address);
        
        StringBuilder sb = new StringBuilder();
        if (country != null) {
            sb.append(country);
        }
        if (province != null) {
            sb.append(" ").append(province);
        }
        if (city != null) {
            sb.append(" ").append(city);
        }
        if (isp != null) {
            sb.append(" [").append(isp).append("]");
        }
        
        return sb.length() > 0 ? sb.toString() : "未知";
    }
    
    /**
     * 关闭数据库连接
     */
    public void close() {
        if (searcher != null) {
            try {
                searcher.close();
                logger.info("ip2region 数据库已关闭");
            } catch (Exception e) {
                logger.error("关闭 ip2region 数据库失败", e);
            }
        }
    }
}
