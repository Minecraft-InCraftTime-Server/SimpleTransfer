package ict.minesunshineone.simpleTransfer.geoip;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.lionsoul.ip2region.xdb.Searcher;
import org.slf4j.Logger;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class GeoIPManager {
    public record Location(String country, String province, String city, String isp) {
    }

    private static final String DATABASE_URL =
            "https://raw.githubusercontent.com/lionsoul2014/ip2region/v2.7.0/data/ip2region.xdb";
    private final Logger logger;
    private final ConfigManager config;
    private final Path databaseFile;
    private Searcher searcher;

    public GeoIPManager(Logger logger, Path dataDirectory, ConfigManager config) {
        this.logger = logger;
        this.config = config;
        databaseFile = dataDirectory.resolve("ip2region_v4.xdb");
        try {
            if (!Files.exists(databaseFile)) {
                download();
            }
            searcher = Searcher.newWithBuffer(Searcher.loadContentFromFile(databaseFile.toString()));
            searcher.search("8.8.8.8");
            logger.info("IPv4 GeoIP 数据库已加载: {}", databaseFile);
        } catch (Exception exception) {
            searcher = null;
            logger.warn("GeoIP 不可用，域名、UUID 和历史路由仍可使用: {}", exception.getMessage());
        }
    }

    private void download() throws Exception {
        URLConnection connection = URI.create(DATABASE_URL).toURL().openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(15000);
        Path temporary = databaseFile.resolveSibling(databaseFile.getFileName() + ".tmp");
        try {
            try (InputStream input = connection.getInputStream(); OutputStream output = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > 64 * 1024 * 1024) {
                        throw new IllegalStateException("GeoIP 数据库超过大小限制");
                    }
                    output.write(buffer, 0, count);
                }
            }
            Searcher candidate = Searcher.newWithBuffer(Searcher.loadContentFromFile(temporary.toString()));
            try {
                candidate.search("8.8.8.8");
            } finally {
                candidate.close();
            }
            Files.move(temporary, databaseFile, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public synchronized Location lookup(InetAddress address) {
        if (searcher == null || !(address instanceof Inet4Address)) {
            return null;
        }
        try {
            String region = searcher.search(address.getHostAddress());
            String[] fields = region.split("\\|", -1);
            if (fields.length < 4) {
                return null;
            }
            int provinceIndex = fields.length >= 5 ? 2 : 1;
            return new Location(clean(fields[0]), clean(fields[provinceIndex]),
                    clean(fields[provinceIndex + 1]), clean(fields[provinceIndex + 2]));
        } catch (Exception exception) {
            if (config.isDebugMode()) {
                logger.debug("GeoIP 查询失败: {}", address.getHostAddress(), exception);
            }
            return null;
        }
    }

    private static String clean(String value) {
        return value.isBlank() || "0".equals(value) ? null : value;
    }

    public synchronized void close() {
        if (searcher != null) {
            try {
                searcher.close();
            } catch (Exception exception) {
                logger.warn("关闭 GeoIP 数据库失败", exception);
            } finally {
                searcher = null;
            }
        }
    }
}
