package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ServerFailureTracker {
    private final Logger logger;
    private final ConfigManager config;
    private final Cache<UUID, Map<String, Long>> failures = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofDays(1)).build();

    public ServerFailureTracker(Logger logger, ConfigManager config) {
        this.logger = logger;
        this.config = config;
    }

    public void recordServerFailure(UUID uuid, String route) {
        if (config.isTransferTimeoutProtectionEnabled()) {
            failures.get(uuid, ignored -> new ConcurrentHashMap<>()).put(route, System.currentTimeMillis());
            if (config.isDebugMode()) {
                logger.debug("玩家 {} 的线路 {} 转移请求超时", uuid, route);
            }
        }
    }

    public void onServerConnected(UUID uuid, String route) {
        Map<String, Long> playerFailures = failures.getIfPresent(uuid);
        if (playerFailures != null) {
            playerFailures.remove(route);
        }
    }

    public boolean isServerRecentlyFailed(UUID uuid, String route) {
        if (route == null || !config.isTransferTimeoutProtectionEnabled()) {
            return false;
        }
        Map<String, Long> playerFailures = failures.getIfPresent(uuid);
        Long failedAt = playerFailures == null ? null : playerFailures.get(route);
        if (failedAt == null) {
            return false;
        }
        if (System.currentTimeMillis() - failedAt >= config.getFailureMemoryDuration() * 1000L) {
            playerFailures.remove(route, failedAt);
            return false;
        }
        return true;
    }
}
