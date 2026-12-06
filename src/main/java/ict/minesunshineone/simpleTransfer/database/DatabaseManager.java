package ict.minesunshineone.simpleTransfer.database;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.h2.jdbcx.JdbcConnectionPool;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 数据库管理器
 * 使用 H2 嵌入式数据库与连接池存储玩家路由记录，支持并发读写与安全关闭
 */
public class DatabaseManager {
    private static final int MAX_CONNECTIONS = 8;
    private static final int LOGIN_TIMEOUT_SECONDS = 5;
    private static final int MAX_USERNAME_LENGTH = 16;
    private static final int MAX_ROUTE_LENGTH = 50;

    private static final String SQL_MERGE_ROUTE = """
            MERGE INTO player_routes (uuid, route_name, last_username, last_updated)
            KEY (uuid)
            VALUES (?, ?, ?, CURRENT_TIMESTAMP)
            """;
    private static final String SQL_UPDATE_USERNAME =
            "UPDATE player_routes SET last_username = ? WHERE uuid = ? AND (last_username IS NULL OR last_username <> ?)";
    private static final String SQL_CLEAR_USERNAME =
            "UPDATE player_routes SET last_username = NULL WHERE uuid = ? AND last_username IS NOT NULL";
    private static final String SQL_GET_ROUTE =
            "SELECT route_name FROM player_routes WHERE uuid = ?";
    private static final String SQL_GET_ALL_ROUTES =
            "SELECT uuid, route_name FROM player_routes";
    private static final String SQL_GET_UUID_BY_USERNAME =
            "SELECT uuid FROM player_routes WHERE last_username_lower = ? ORDER BY last_updated DESC LIMIT 1";
    private static final String SQL_GET_LAST_USERNAME =
            "SELECT last_username FROM player_routes WHERE uuid = ?";
    private static final String SQL_DELETE_ROUTE =
            "DELETE FROM player_routes WHERE uuid = ?";
    private static final String SQL_ROUTE_STATISTICS =
            "SELECT route_name, COUNT(*) AS count FROM player_routes GROUP BY route_name";
    private static final String SQL_ROUTE_COUNT =
            "SELECT COUNT(*) FROM player_routes";

    private final Logger logger;
    private final Path dataDirectory;
    private final ConfigManager configManager;
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile JdbcConnectionPool connectionPool;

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
        if (configManager != null && configManager.isDebugMode()) {
            logger.debug(format, args);
        }
    }

    /**
     * 初始化数据库与连接池
     */
    private void initialize() {
        JdbcConnectionPool pool = null;
        try {
            Files.createDirectories(dataDirectory);
            // 使用绝对路径，避免 H2 2.x 的相对路径限制
            Path dbFilePath = dataDirectory.resolve("playerdata");
            String dbPath = dbFilePath.toAbsolutePath().normalize().toString();
            String jdbcUrl = "jdbc:h2:" + dbPath + ";AUTO_SERVER=TRUE;MODE=MySQL;CACHE_SIZE=16384";

            // 加载 H2 驱动（重定位后的包名）
            org.h2.Driver.load();

            pool = JdbcConnectionPool.create(jdbcUrl, "sa", "");
            pool.setMaxConnections(MAX_CONNECTIONS);
            pool.setLoginTimeout(LOGIN_TIMEOUT_SECONDS);

            try (Connection conn = pool.getConnection()) {
                createTables(conn);
                upgradeSchema(conn);
            }

            this.connectionPool = pool;
            logger.info("H2 数据库已连接: {}", dbPath);
        } catch (Exception e) {
            if (pool != null) {
                try {
                    pool.dispose();
                } catch (Exception ignored) {
                }
            }
            throw new IllegalStateException("初始化 H2 数据库失败", e);
        }
    }

    /**
     * 创建数据库表
     */
    private void createTables(Connection conn) throws SQLException {
        String createTableSQL = """
            CREATE TABLE IF NOT EXISTS player_routes (
                uuid VARCHAR(36) PRIMARY KEY,
                route_name VARCHAR(50) NOT NULL,
                last_username VARCHAR(16),
                last_updated TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """;

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(createTableSQL);
            logDebug("数据库表已创建或已存在");
        }
    }

    /**
     * 升级数据库表结构（为旧版本添加缺失列及大小写不敏感索引）
     */
    private void upgradeSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("ALTER TABLE player_routes ADD COLUMN IF NOT EXISTS last_username VARCHAR(16)");
            stmt.execute("ALTER TABLE player_routes ADD COLUMN IF NOT EXISTS last_username_lower VARCHAR(16) "
                    + "GENERATED ALWAYS AS (LOWER(last_username))");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_route ON player_routes(route_name)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_username ON player_routes(last_username)");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_username_lower ON player_routes(last_username_lower)");
            logDebug("数据库结构已升级，确保 last_username 字段和索引存在");
        }
    }

    private static String normalizeUsername(String username) {
        if (username == null) {
            return null;
        }
        String trimmed = username.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > MAX_USERNAME_LENGTH ? trimmed.substring(0, MAX_USERNAME_LENGTH) : trimmed;
    }

    public boolean isOpen() {
        return !closed.get() && connectionPool != null;
    }

    /**
     * 保存玩家路由
     */
    public boolean saveRoute(UUID uuid, String routeName, String lastUsername) {
        if (uuid == null || routeName == null || routeName.isBlank() || routeName.length() > MAX_ROUTE_LENGTH) {
            return false;
        }

        String usernameValue = normalizeUsername(lastUsername);

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return false;
            }
            try (Connection conn = pool.getConnection();
                 PreparedStatement pstmt = conn.prepareStatement(SQL_MERGE_ROUTE)) {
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
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 更新玩家最近已知用户名（仅在值发生变化时写入，减少磁盘写放大）
     */
    public boolean updateUsername(UUID uuid, String username) {
        if (uuid == null) {
            return false;
        }

        String usernameValue = normalizeUsername(username);

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return false;
            }
            if (usernameValue == null) {
                try (Connection conn = pool.getConnection();
                     PreparedStatement statement = conn.prepareStatement(SQL_CLEAR_USERNAME)) {
                    statement.setString(1, uuid.toString());
                    statement.executeUpdate();
                    return true;
                } catch (SQLException exception) {
                    logger.error("更新玩家用户名失败", exception);
                    return false;
                }
            }
            try (Connection conn = pool.getConnection();
                 PreparedStatement statement = conn.prepareStatement(SQL_UPDATE_USERNAME)) {
                statement.setString(1, usernameValue);
                statement.setString(2, uuid.toString());
                statement.setString(3, usernameValue);
                statement.executeUpdate();
                return true;
            } catch (SQLException exception) {
                logger.error("更新玩家用户名失败", exception);
                return false;
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 获取玩家路由
     */
    public String getRoute(UUID uuid) {
        if (uuid == null) {
            return null;
        }

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return null;
            }
            try (Connection conn = pool.getConnection();
                 PreparedStatement pstmt = conn.prepareStatement(SQL_GET_ROUTE)) {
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
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 获取所有玩家路由
     */
    public Map<UUID, String> getAllRoutes() {
        Map<UUID, String> routes = new HashMap<>();

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return routes;
            }
            try (Connection conn = pool.getConnection();
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(SQL_GET_ALL_ROUTES)) {
                while (rs.next()) {
                    String uuidStr = rs.getString("uuid");
                    String routeName = rs.getString("route_name");
                    if (uuidStr == null) {
                        continue;
                    }
                    try {
                        routes.put(UUID.fromString(uuidStr), routeName);
                    } catch (IllegalArgumentException e) {
                        logger.warn("跳过无效的 UUID: {}", uuidStr);
                    }
                }
            } catch (SQLException e) {
                logger.error("获取所有路由失败", e);
            }
            return routes;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 通过玩家用户名查询 UUID（走 last_username_lower 索引并优先返回最近更新的记录）
     */
    public Optional<UUID> getUuidByUsername(String username) {
        String normalized = normalizeUsername(username);
        if (normalized == null) {
            return Optional.empty();
        }

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return Optional.empty();
            }
            try (Connection conn = pool.getConnection();
                 PreparedStatement pstmt = conn.prepareStatement(SQL_GET_UUID_BY_USERNAME)) {
                pstmt.setString(1, normalized.toLowerCase(Locale.ROOT));
                try (ResultSet rs = pstmt.executeQuery()) {
                    if (rs.next()) {
                        String uuidStr = rs.getString("uuid");
                        if (uuidStr != null) {
                            try {
                                return Optional.of(UUID.fromString(uuidStr));
                            } catch (IllegalArgumentException e) {
                                logger.warn("数据库中存在无效 UUID: {}", uuidStr);
                            }
                        }
                    }
                }
            } catch (SQLException e) {
                logger.error("通过用户名查询玩家 UUID 失败", e);
            }
            return Optional.empty();
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 根据 UUID 获取最近一次记录的用户名
     */
    public Optional<String> getLastUsername(UUID uuid) {
        if (uuid == null) {
            return Optional.empty();
        }

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return Optional.empty();
            }
            try (Connection conn = pool.getConnection();
                 PreparedStatement pstmt = conn.prepareStatement(SQL_GET_LAST_USERNAME)) {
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
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 删除玩家路由
     */
    public void deleteRoute(UUID uuid) {
        if (uuid == null) {
            return;
        }

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return;
            }
            try (Connection conn = pool.getConnection();
                 PreparedStatement pstmt = conn.prepareStatement(SQL_DELETE_ROUTE)) {
                pstmt.setString(1, uuid.toString());
                pstmt.executeUpdate();
                logDebug("已删除玩家 {} 的路由记录", uuid);
            } catch (SQLException e) {
                logger.error("删除路由失败", e);
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 获取路由统计信息
     */
    public Map<String, Integer> getRouteStatistics() {
        Map<String, Integer> stats = new HashMap<>();

        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return stats;
            }
            try (Connection conn = pool.getConnection();
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(SQL_ROUTE_STATISTICS)) {
                while (rs.next()) {
                    stats.put(rs.getString("route_name"), rs.getInt("count"));
                }
            } catch (SQLException e) {
                logger.error("获取路由统计失败", e);
            }
            return stats;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 获取已存储的路由记录总数
     */
    public int getRouteCount() {
        lifecycleLock.readLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            if (closed.get() || pool == null) {
                return 0;
            }
            try (Connection conn = pool.getConnection();
                 Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(SQL_ROUTE_COUNT)) {
                return rs.next() ? rs.getInt(1) : 0;
            } catch (SQLException e) {
                logger.error("统计路由记录数失败", e);
                return 0;
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * 关闭数据库连接池（幂等，等待在途查询完成后安全释放资源）
     */
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        lifecycleLock.writeLock().lock();
        try {
            JdbcConnectionPool pool = connectionPool;
            connectionPool = null;
            if (pool != null) {
                pool.dispose();
                logger.info("H2 数据库连接池已关闭");
            }
        } catch (Exception e) {
            logger.error("关闭数据库连接失败", e);
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }
}
