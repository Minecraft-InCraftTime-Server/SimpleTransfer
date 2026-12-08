package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.Locale;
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
        if (uuid == null || route == null || route.isBlank() || !config.isTransferTimeoutProtectionEnabled()) {
            return;
        }
        String normalizedRoute = normalize(route);
        long now = System.currentTimeMillis();
        failures.asMap().compute(uuid, (ignored, existing) -> {
            Map<String, Long> map = existing != null ? existing : new ConcurrentHashMap<>(4);
            map.put(normalizedRoute, now);
            return map;
        });
        if (config.isDebugMode()) {
            logger.debug("玩家 {} 的线路 {} 转移请求超时", uuid, normalizedRoute);
        }
    }

    public void onServerConnected(UUID uuid, String route) {
        if (uuid == null || route == null || route.isBlank()) {
            return;
        }
        String normalizedRoute = normalize(route);
        failures.asMap().computeIfPresent(uuid, (ignored, playerFailures) -> {
            playerFailures.remove(normalizedRoute);
            return playerFailures.isEmpty() ? null : playerFailures;
        });
    }

    public boolean isServerRecentlyFailed(UUID uuid, String route) {
        if (uuid == null || route == null || route.isBlank() || !config.isTransferTimeoutProtectionEnabled()) {
            return false;
        }
        Map<String, Long> playerFailures = failures.getIfPresent(uuid);
        if (playerFailures == null) {
            return false;
        }
        String normalizedRoute = normalize(route);
        Long failedAt = playerFailures.get(normalizedRoute);
        if (failedAt == null) {
            return false;
        }
        long durationMillis = Math.max(0L, config.getFailureMemoryDuration()) * 1000L;
        if (System.currentTimeMillis() - failedAt >= durationMillis) {
            failures.asMap().computeIfPresent(uuid, (ignored, map) -> {
                map.remove(normalizedRoute, failedAt);
                return map.isEmpty() ? null : map;
            });
            return false;
        }
        return true;
    }

    void shutdown() {
        failures.invalidateAll();
    }

    private static String normalize(String route) {
        return route.toLowerCase(Locale.ROOT);
    }
}
