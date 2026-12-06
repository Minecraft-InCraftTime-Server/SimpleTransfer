package ict.minesunshineone.simpleTransfer.geoip;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.lionsoul.ip2region.xdb.Searcher;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * IPv4 GeoIP 管理器
 * 基于 ip2region v2.7.0 全内存内容缓存（并发无锁读取）+ 有界 Caffeine LRU/TTL 热 IP 缓存；
 * 首次缺失数据库文件时异步下载，不阻塞 Velocity 启动线程。
 */
public final class GeoIPManager {
    public record Location(String country, String province, String city, String isp) {
    }

    private static final String DATABASE_URL =
            "https://raw.githubusercontent.com/lionsoul2014/ip2region/v2.7.0/data/ip2region.xdb";
    private static final long MAX_DATABASE_BYTES = 64L * 1024 * 1024;
    private static final long TEST_IPV4 = (8L << 24) | (8L << 16) | (8L << 8) | 8L; // 8.8.8.8
    private static final int CACHE_MAX_SIZE = 10_000;
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);

    private final Logger logger;
    private final ConfigManager config;
    private final Path databaseFile;
    private final Object lifecycleLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private final Cache<Integer, Optional<Location>> lookupCache = Caffeine.newBuilder()
            .maximumSize(CACHE_MAX_SIZE)
            .expireAfterWrite(CACHE_TTL)
            .build();

    private volatile Searcher searcher;
    private volatile Thread downloadThread;
    private volatile HttpURLConnection activeDownloadConnection;

    public GeoIPManager(Logger logger, Path dataDirectory, ConfigManager config) {
        this.logger = logger;
        this.config = config;
        this.databaseFile = dataDirectory.resolve("ip2region_v4.xdb");

        if (Files.exists(databaseFile)) {
            loadLocalDatabase();
        } else {
            startAsyncDownload();
        }
    }

    private void loadLocalDatabase() {
        Searcher candidate = null;
        try {
            byte[] content = Searcher.loadContentFromFile(databaseFile.toString());
            candidate = Searcher.newWithBuffer(content);
            candidate.search(TEST_IPV4);
            synchronized (lifecycleLock) {
                if (closed.get()) {
                    closeQuietly(candidate);
                    return;
                }
                this.searcher = candidate;
            }
            logger.info("IPv4 GeoIP 数据库已加载 (内存缓存 {} KB): {}",
                    content.length / 1024, databaseFile);
        } catch (Exception exception) {
            closeQuietly(candidate);
            this.searcher = null;
            logger.warn("GeoIP 不可用，域名、UUID 和历史路由仍可使用: {}", exception.getMessage());
        }
    }

    private void startAsyncDownload() {
        if (!downloading.compareAndSet(false, true)) {
            return;
        }
        Thread thread = new Thread(this::downloadAndLoad, "SimpleTransfer-GeoIP-Download");
        thread.setDaemon(true);
        synchronized (lifecycleLock) {
            if (closed.get()) {
                downloading.set(false);
                return;
            }
            this.downloadThread = thread;
        }
        logger.info("未找到本地 GeoIP 数据库，开始在后台异步下载: {}", databaseFile);
        thread.start();
    }

    private void downloadAndLoad() {
        Path temporary = databaseFile.resolveSibling(databaseFile.getFileName() + ".tmp");
        Searcher candidate = null;
        URLConnection rawConnection = null;
        try {
            if (closed.get() || Thread.currentThread().isInterrupted()) {
                return;
            }
            Path parent = databaseFile.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }

            rawConnection = URI.create(DATABASE_URL).toURL().openConnection();
            rawConnection.setConnectTimeout(5000);
            rawConnection.setReadTimeout(15000);
            if (rawConnection instanceof HttpURLConnection http) {
                activeDownloadConnection = http;
                http.setRequestProperty("User-Agent", "SimpleTransfer/1.7");
                int status = http.getResponseCode();
                if (status < 200 || status >= 300) {
                    throw new IOException("GeoIP 下载返回异常状态码: HTTP " + status);
                }
            }

            try (InputStream input = rawConnection.getInputStream();
                 OutputStream output = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[16384];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (closed.get() || Thread.currentThread().isInterrupted()) {
                        return;
                    }
                    total += count;
                    if (total > MAX_DATABASE_BYTES) {
                        throw new IllegalStateException("GeoIP 数据库超过大小限制");
                    }
                    output.write(buffer, 0, count);
                }
            }

            if (closed.get() || Thread.currentThread().isInterrupted()) {
                return;
            }

            // 单次加载到内存缓冲区，校验通过后直接复用该 Searcher 实例，避免重复磁盘读取
            byte[] content = Searcher.loadContentFromFile(temporary.toString());
            candidate = Searcher.newWithBuffer(content);
            candidate.search(TEST_IPV4);

            Files.move(temporary, databaseFile, StandardCopyOption.REPLACE_EXISTING);

            synchronized (lifecycleLock) {
                if (closed.get()) {
                    closeQuietly(candidate);
                    candidate = null;
                    return;
                }
                Searcher previous = this.searcher;
                this.searcher = candidate;
                candidate = null;
                lookupCache.invalidateAll();
                closeQuietly(previous);
            }
            logger.info("IPv4 GeoIP 数据库下载并加载完成 (内存缓存 {} KB): {}",
                    content.length / 1024, databaseFile);
        } catch (Exception exception) {
            closeQuietly(candidate);
            if (!closed.get()) {
                logger.warn("GeoIP 不可用，域名、UUID 和历史路由仍可使用: {}", exception.getMessage());
            }
        } finally {
            if (rawConnection instanceof HttpURLConnection http) {
                if (activeDownloadConnection == http) {
                    activeDownloadConnection = null;
                }
                http.disconnect();
            }
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
            }
            downloading.set(false);
            synchronized (lifecycleLock) {
                if (downloadThread == Thread.currentThread()) {
                    downloadThread = null;
                }
            }
        }
    }

    /**
     * 查询 IPv4 地址的地理位置（全内存并发无锁 + 私有地址快速短路 + LRU/TTL 热 IP 缓存）
     */
    public Location lookup(InetAddress address) {
        Searcher active = this.searcher;
        if (active == null || !(address instanceof Inet4Address)) {
            return null;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length != 4 || isNonPublicIpv4(bytes)) {
            return null;
        }
        int ipInt = packIpv4(bytes);
        Optional<Location> cached = lookupCache.getIfPresent(ipInt);
        if (cached != null) {
            return cached.orElse(null);
        }

        try {
            String region = active.search(Integer.toUnsignedLong(ipInt));
            Location parsed = parseRegion(region);
            if (!closed.get() && this.searcher == active) {
                lookupCache.put(ipInt, Optional.ofNullable(parsed));
            }
            return parsed;
        } catch (Exception exception) {
            if (config != null && config.isDebugMode()) {
                logger.debug("GeoIP 查询失败: {}", address.getHostAddress(), exception);
            }
            return null;
        }
    }

    public boolean isAvailable() {
        return !closed.get() && searcher != null;
    }

    public boolean isDownloading() {
        return downloading.get();
    }

    public long getCacheSize() {
        return lookupCache.estimatedSize();
    }

    private static int packIpv4(byte[] bytes) {
        return ((bytes[0] & 0xFF) << 24)
                | ((bytes[1] & 0xFF) << 16)
                | ((bytes[2] & 0xFF) << 8)
                | (bytes[3] & 0xFF);
    }

    /**
     * 快速过滤非公网 IPv4 地址（0.0.0.0/8, 10/8, 100.64/10, 127/8, 169.254/16, 172.16/12, 192.168/16, >=224/4）
     */
    private static boolean isNonPublicIpv4(byte[] bytes) {
        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;
        return b0 == 0
                || b0 == 10
                || b0 == 127
                || (b0 == 100 && (b1 & 0xC0) == 64)
                || (b0 == 169 && b1 == 254)
                || (b0 == 172 && (b1 & 0xF0) == 16)
                || (b0 == 192 && b1 == 168)
                || b0 >= 224;
    }

    /**
     * 无正则解析 ip2region 返回的 "|" 分隔字段（支持 4 段或 5 段格式）
     */
    private static Location parseRegion(String region) {
        if (region == null || region.isEmpty()) {
            return null;
        }
        int p1 = region.indexOf('|');
        if (p1 < 0) {
            return null;
        }
        int p2 = region.indexOf('|', p1 + 1);
        if (p2 < 0) {
            return null;
        }
        int p3 = region.indexOf('|', p2 + 1);
        if (p3 < 0) {
            return null;
        }
        int p4 = region.indexOf('|', p3 + 1);

        String country = clean(region.substring(0, p1));
        if (p4 >= 0) {
            // 5 段格式：国家|区域|省份|城市|ISP
            int p5 = region.indexOf('|', p4 + 1);
            String province = clean(region.substring(p2 + 1, p3));
            String city = clean(region.substring(p3 + 1, p4));
            String isp = clean(p5 >= 0 ? region.substring(p4 + 1, p5) : region.substring(p4 + 1));
            return new Location(country, province, city, isp);
        }
        // 4 段格式：国家|省份|城市|ISP
        String province = clean(region.substring(p1 + 1, p2));
        String city = clean(region.substring(p2 + 1, p3));
        String isp = clean(region.substring(p3 + 1));
        return new Location(country, province, city, isp);
    }

    private static String clean(String value) {
        return value.isBlank() || "0".equals(value) ? null : value;
    }

    private void closeQuietly(Searcher target) {
        if (target != null) {
            try {
                target.close();
            } catch (Exception exception) {
                logger.warn("关闭 GeoIP 数据库失败", exception);
            }
        }
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        Thread activeDownload;
        HttpURLConnection activeHttp;
        Searcher activeSearcher;
        synchronized (lifecycleLock) {
            activeDownload = this.downloadThread;
            this.downloadThread = null;
            activeHttp = this.activeDownloadConnection;
            this.activeDownloadConnection = null;
            activeSearcher = this.searcher;
            this.searcher = null;
        }
        if (activeHttp != null) {
            try {
                activeHttp.disconnect();
            } catch (Exception ignored) {
            }
        }
        if (activeDownload != null) {
            activeDownload.interrupt();
        }
        closeQuietly(activeSearcher);
        lookupCache.invalidateAll();
    }
}
