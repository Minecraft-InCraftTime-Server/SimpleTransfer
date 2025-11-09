package ict.minesunshineone.simpleTransfer.database;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 数据库管理器
 * 使用 H2 数据库存储玩家路由记录，提高性能
 */
public class DatabaseManager {
    
    private final Logger logger;
    private final Path dataDirectory;
    private final ConfigManager configManager;
    private Connection connection;
    
    public DatabaseManager(Logger logger, Path dataDirectory, ConfigManager configManager) {
        this.logger = logger;
        this.dataDirectory = dataDirectory;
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
    
    /**
     * 初始化数据库
     */
    private void initialize() {
        try {
            // H2 数据库连接字符串（嵌入式模式）
            // 使用绝对路径，避免 H2 2.x 的相对路径限制
            Path dbFilePath = dataDirectory.resolve("playerdata");
            String dbPath = dbFilePath.toAbsolutePath().toString();
            String jdbcUrl = "jdbc:h2:" + dbPath + ";AUTO_SERVER=TRUE;MODE=MySQL";
            
            // 加载 H2 驱动（重定位后的包名）
            Class.forName("ict.minesunshineone.simpleTransfer.libs.h2.Driver");
            
            // 建立连接
            connection = DriverManager.getConnection(jdbcUrl, "sa", "");
            logger.info("H2 数据库已连接: {}", dbPath);
            
            // 创建表
            createTables();
            
        } catch (Exception e) {
            logger.error("初始化 H2 数据库失败", e);
        }
    }
    
    /**
     * 创建数据库表
     */
    private void createTables() {
        String createTableSQL = """
            CREATE TABLE IF NOT EXISTS player_routes (
                uuid VARCHAR(36) PRIMARY KEY,
                route_name VARCHAR(50) NOT NULL,
                last_updated TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                INDEX idx_route (route_name)
            )
            """;
        
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(createTableSQL);
            logDebug("数据库表已创建或已存在");
        } catch (SQLException e) {
            logger.error("创建数据库表失败", e);
        }
    }
    /**
     * 保存玩家路由
     */
    public void saveRoute(UUID uuid, String routeName) {
        String sql = """
            MERGE INTO player_routes (uuid, route_name, last_updated) 
            KEY (uuid) 
            VALUES (?, ?, CURRENT_TIMESTAMP)
            """;
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            pstmt.setString(2, routeName);
            pstmt.executeUpdate();
            
            logDebug("已保存玩家 {} 的路由: {}", uuid, routeName);
        } catch (SQLException e) {
            logger.error("保存路由失败", e);
        }
    }
    
    /**
     * 获取玩家路由
     */
    public String getRoute(UUID uuid) {
        String sql = "SELECT route_name FROM player_routes WHERE uuid = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("route_name");
                }
            }
        } catch (SQLException e) {
            logger.error("获取路由失败", e);
        }
        
        return null;
    }
    
    /**
     * 获取所有玩家路由
     */
    public Map<UUID, String> getAllRoutes() {
        Map<UUID, String> routes = new HashMap<>();
        String sql = "SELECT uuid, route_name FROM player_routes";
        
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            
            while (rs.next()) {
                String uuidStr = rs.getString("uuid");
                String routeName = rs.getString("route_name");
                
                try {
                    UUID uuid = UUID.fromString(uuidStr);
                    routes.put(uuid, routeName);
                } catch (IllegalArgumentException e) {
                    logger.warn("跳过无效的 UUID: {}", uuidStr);
                }
            }
            
        } catch (SQLException e) {
            logger.error("获取所有路由失败", e);
        }
        
        return routes;
    }
    
    /**
     * 删除玩家路由
     */
    public void deleteRoute(UUID uuid) {
        String sql = "DELETE FROM player_routes WHERE uuid = ?";
        
        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            pstmt.executeUpdate();
            
            logDebug("已删除玩家 {} 的路由记录", uuid);
        } catch (SQLException e) {
            logger.error("删除路由失败", e);
        }
    }
    
    /**
     * 获取路由统计信息
     */
    public Map<String, Integer> getRouteStatistics() {
        Map<String, Integer> stats = new HashMap<>();
        String sql = "SELECT route_name, COUNT(*) as count FROM player_routes GROUP BY route_name";
        
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            
            while (rs.next()) {
                String routeName = rs.getString("route_name");
                int count = rs.getInt("count");
                stats.put(routeName, count);
            }
            
        } catch (SQLException e) {
            logger.error("获取路由统计失败", e);
        }
        
        return stats;
    }
    
    /**
     * 关闭数据库连接
     */
    public void close() {
        if (connection != null) {
            try {
                connection.close();
                logger.info("H2 数据库连接已关闭");
            } catch (SQLException e) {
                logger.error("关闭数据库连接失败", e);
            }
        }
    }
}
