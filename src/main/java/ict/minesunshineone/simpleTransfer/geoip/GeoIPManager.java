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
 * IPv4 GeoIP 管理器（ip2region v2.7.0 全内存无锁查询 + Caffeine LRU/TTL 缓存 + 缺失时异步下载）
 */
public final class GeoIPManager {
    public record Location(String country, String province, String city, String isp) {
    }

    private static final String DATABASE_URL =
            "https://raw.githubusercontent.com/lionsoul2014/ip2region/v2.7.0/data/ip2region.xdb";
    private static final long MAX_DATABASE_BYTES = 64L * 1024 * 1024;
    private static final long TEST_IPV4 = (8L << 24) | (8L << 16) | (8L << 8) | 8L; // 8.8.8.8

    private final Logger logger;
    private final ConfigManager config;
    private final Path databaseFile;
    private final Object lifecycleLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cache<Integer, Optional<Location>> lookupCache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(30))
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
            logger.info("IPv4 GeoIP 数据库已加载 ({} KB): {}", content.length / 1024, databaseFile);
        } catch (Exception exception) {
            closeQuietly(candidate);
            logger.warn("GeoIP 不可用，域名、UUID 和历史路由仍可使用: {}", exception.getMessage());
        }
    }

    private void startAsyncDownload() {
        Thread thread = new Thread(this::downloadAndLoad, "SimpleTransfer-GeoIP-Download");
        thread.setDaemon(true);
        synchronized (lifecycleLock) {
            if (closed.get()) {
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
            if (closed.get()) {
                return;
            }
            Files.createDirectories(databaseFile.getParent());

            rawConnection = URI.create(DATABASE_URL).toURL().openConnection();
            rawConnection.setConnectTimeout(5000);
            rawConnection.setReadTimeout(15000);
            if (rawConnection instanceof HttpURLConnection http) {
                activeDownloadConnection = http;
                http.setRequestProperty("User-Agent", "SimpleTransfer/2.0.1");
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

            byte[] content = Searcher.loadContentFromFile(temporary.toString());
            candidate = Searcher.newWithBuffer(content);
            candidate.search(TEST_IPV4);
            Files.move(temporary, databaseFile, StandardCopyOption.REPLACE_EXISTING);

            synchronized (lifecycleLock) {
                if (closed.get()) {
                    closeQuietly(candidate);
                    return;
                }
                Searcher previous = this.searcher;
                this.searcher = candidate;
                candidate = null;
                lookupCache.invalidateAll();
                closeQuietly(previous);
            }
            logger.info("IPv4 GeoIP 数据库下载并加载完成 ({} KB): {}", content.length / 1024, databaseFile);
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
            synchronized (lifecycleLock) {
                if (downloadThread == Thread.currentThread()) {
                    downloadThread = null;
                }
            }
        }
    }

    public static boolean supportsLookup(InetAddress address) {
        return address instanceof Inet4Address && !isNonPublicIpv4(address.getAddress());
    }

    public Location lookup(InetAddress address) {
        Searcher active = this.searcher;
        if (active == null || !supportsLookup(address)) {
            return null;
        }
        byte[] bytes = address.getAddress();
        int ipInt = ((bytes[0] & 0xFF) << 24)
                | ((bytes[1] & 0xFF) << 16)
                | ((bytes[2] & 0xFF) << 8)
                | (bytes[3] & 0xFF);
        Optional<Location> cached = lookupCache.getIfPresent(ipInt);
        if (cached != null) {
            return cached.orElse(null);
        }

        try {
            Location parsed = parseRegion(active.search(Integer.toUnsignedLong(ipInt)));
            if (!closed.get()) {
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

    private static boolean isNonPublicIpv4(byte[] bytes) {
        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;
        return b0 == 0 || b0 == 10 || b0 == 127
                || (b0 == 100 && (b1 & 0xC0) == 64)
                || (b0 == 169 && b1 == 254)
                || (b0 == 172 && (b1 & 0xF0) == 16)
                || (b0 == 192 && b1 == 168)
                || b0 >= 224;
    }

    private static Location parseRegion(String region) {
        if (region == null || region.isEmpty()) {
            return null;
        }
        int p1 = region.indexOf('|');
        int p2 = p1 < 0 ? -1 : region.indexOf('|', p1 + 1);
        int p3 = p2 < 0 ? -1 : region.indexOf('|', p2 + 1);
        if (p3 < 0) {
            return null;
        }
        int p4 = region.indexOf('|', p3 + 1);
        String country = clean(region.substring(0, p1));
        if (p4 >= 0) {
            int p5 = region.indexOf('|', p4 + 1);
            return new Location(country,
                    clean(region.substring(p2 + 1, p3)),
                    clean(region.substring(p3 + 1, p4)),
                    clean(p5 >= 0 ? region.substring(p4 + 1, p5) : region.substring(p4 + 1)));
        }
        return new Location(country,
                clean(region.substring(p1 + 1, p2)),
                clean(region.substring(p2 + 1, p3)),
                clean(region.substring(p3 + 1)));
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
            activeHttp.disconnect();
        }
        if (activeDownload != null) {
            activeDownload.interrupt();
        }
        closeQuietly(activeSearcher);
        lookupCache.invalidateAll();
    }
}
