package ict.minesunshineone.simpleTransfer.database;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.sql.*;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
            org.h2.Driver.load();
            
            // 建立连接
            connection = DriverManager.getConnection(jdbcUrl, "sa", "");
            logger.info("H2 数据库已连接: {}", dbPath);
            
            // 创建或升级表结构
            createTables();
            upgradeSchema();
            
        } catch (Exception e) {
            throw new IllegalStateException("初始化 H2 数据库失败", e);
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
                last_username VARCHAR(16),
                last_updated TIMESTAMP DEFAULT CURRENT_TIMESTAMP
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
     * 升级数据库表结构（为旧版本添加缺失列）
     */
    private void upgradeSchema() {
        String addUsernameColumn = "ALTER TABLE player_routes ADD COLUMN IF NOT EXISTS last_username VARCHAR(16)";
        String createRouteIndex = "CREATE INDEX IF NOT EXISTS idx_route ON player_routes(route_name)";
        String createUsernameIndex = "CREATE INDEX IF NOT EXISTS idx_username ON player_routes(last_username)";

        try (Statement stmt = connection.createStatement()) {
            stmt.execute(addUsernameColumn);
            stmt.execute(createRouteIndex);
            stmt.execute(createUsernameIndex);
            logDebug("数据库结构已升级，确保 last_username 字段和索引存在");
        } catch (SQLException e) {
            logger.error("升级数据库表结构失败", e);
        }
    }
    /**
     * 保存玩家路由
     */
    public synchronized boolean saveRoute(UUID uuid, String routeName, String lastUsername) {
        String sql = """
            MERGE INTO player_routes (uuid, route_name, last_username, last_updated) 
            KEY (uuid) 
            VALUES (?, ?, ?, CURRENT_TIMESTAMP)
            """;

        String usernameValue = null;
        if (lastUsername != null) {
            usernameValue = lastUsername.trim();
            if (usernameValue.isEmpty()) {
                usernameValue = null;
            } else if (usernameValue.length() > 16) {
                usernameValue = usernameValue.substring(0, 16);
            }
        }

        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());
            pstmt.setString(2, routeName);
            if (usernameValue != null) {
                pstmt.setString(3, usernameValue);
            } else {
                pstmt.setNull(3, Types.VARCHAR);
            }
            pstmt.executeUpdate();
            
            logDebug("已保存玩家 {} ({}) 的路由: {}", uuid, usernameValue, routeName);
            return true;
        } catch (SQLException e) {
            logger.error("保存路由失败", e);
            return false;
        }
    }
    
    /**
     * 获取玩家路由
     */
    public synchronized boolean updateUsername(UUID uuid, String username) {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE player_routes SET last_username = ? WHERE uuid = ?")) {
            statement.setString(1, username);
            statement.setString(2, uuid.toString());
            statement.executeUpdate();
            return true;
        } catch (SQLException exception) {
            logger.error("更新玩家用户名失败", exception);
            return false;
        }
    }

    public synchronized String getRoute(UUID uuid) {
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
    public synchronized Map<UUID, String> getAllRoutes() {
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
     * 通过玩家用户名查询 UUID
     */
    public synchronized Optional<UUID> getUuidByUsername(String username) {
        if (username == null) {
            return Optional.empty();
        }

        String trimmed = username.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }

        String sql = "SELECT uuid FROM player_routes WHERE LOWER(last_username) = ?";

        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, trimmed.toLowerCase(Locale.ROOT));

            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    String uuidStr = rs.getString("uuid");
                    return Optional.ofNullable(uuidStr).map(UUID::fromString);
                }
            }
        } catch (SQLException e) {
            logger.error("通过用户名查询玩家 UUID 失败", e);
        }

        return Optional.empty();
    }

    /**
     * 根据 UUID 获取最近一次记录的用户名
     */
    public synchronized Optional<String> getLastUsername(UUID uuid) {
        String sql = "SELECT last_username FROM player_routes WHERE uuid = ?";

        try (PreparedStatement pstmt = connection.prepareStatement(sql)) {
            pstmt.setString(1, uuid.toString());

            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.ofNullable(rs.getString("last_username"));
                }
            }
        } catch (SQLException e) {
            logger.error("查询玩家 {} 的用户名记录失败", uuid, e);
        }

        return Optional.empty();
    }
    
    /**
     * 删除玩家路由
     */
    public synchronized void deleteRoute(UUID uuid) {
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
    public synchronized Map<String, Integer> getRouteStatistics() {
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
    public synchronized void close() {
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
