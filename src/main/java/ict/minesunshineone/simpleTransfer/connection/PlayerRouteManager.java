package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public final class PlayerRouteManager {
    private final Logger logger;
    private final DatabaseManager database;
    private final Set<PendingTask<?>> pending = ConcurrentHashMap.newKeySet();
    private final Cache<UUID, Optional<String>> routes = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofHours(2)).build();
    private final Cache<UUID, String> syncedUsernames = Caffeine.newBuilder()
            .maximumSize(10000).expireAfterAccess(Duration.ofHours(2)).build();
    private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1024), runnable -> {
                Thread thread = new Thread(runnable, "SimpleTransfer-DB");
                thread.setDaemon(true);
                return thread;
            });
    private volatile boolean stopped;

    private record PendingTask<T>(CompletableFuture<T> future, T fallback) {
        void completeFallback() {
            future.complete(fallback);
        }
    }

    public PlayerRouteManager(Logger logger, ConfigManager config, DatabaseManager database) {
        this.logger = logger;
        this.database = database;
    }

    public void initializePlayer(UUID uuid, String username) {
        if (uuid == null) {
            return;
        }
        getHistoryRoute(uuid);
        if (username == null || username.isBlank()) {
            return;
        }
        String previous = syncedUsernames.getIfPresent(uuid);
        if (username.equals(previous)) {
            return;
        }
        submitWrite(() -> {
            boolean updated = database.updateUsername(uuid, username);
            if (updated) {
                syncedUsernames.put(uuid, username);
            }
            return updated;
        });
    }

    public void recordRoute(Player player, String route) {
        if (player == null || route == null || route.isBlank()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        String username = player.getUsername();
        routes.put(uuid, Optional.of(route));
        submitWrite(() -> {
            boolean saved = database.saveRoute(uuid, route, username);
            if (saved && username != null && !username.isBlank()) {
                syncedUsernames.put(uuid, username);
            }
            return saved;
        });
    }

    public CompletableFuture<Boolean> updateOfflineRoute(UUID uuid, String route, String name, String operator) {
        if (uuid == null || route == null || route.isBlank()) {
            return CompletableFuture.completedFuture(false);
        }
        return submitWrite(() -> {
            boolean saved = database.saveRoute(uuid, route, name);
            if (saved) {
                routes.put(uuid, Optional.of(route));
                if (name != null && !name.isBlank()) {
                    syncedUsernames.put(uuid, name);
                }
            }
            return saved;
        });
    }

    public String getCurrentRoute(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        Optional<String> cached = routes.getIfPresent(uuid);
        return cached == null ? null : cached.orElse(null);
    }

    public String getHistoryRoute(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        return routes.get(uuid, key -> Optional.ofNullable(database.getRoute(key))).orElse(null);
    }

    public CompletableFuture<String> getHistoryRouteAsync(UUID uuid) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(null);
        }
        Optional<String> cached = routes.getIfPresent(uuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached.orElse(null));
        }
        return submitTask(() -> getHistoryRoute(uuid), null, false);
    }

    public boolean hasHistoryRoute(UUID uuid) {
        return getHistoryRoute(uuid) != null;
    }

    public Optional<UUID> findPlayerUuidByName(String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return database.getUuidByUsername(username);
    }

    public CompletableFuture<Optional<UUID>> findPlayerUuidByNameAsync(String username) {
        if (username == null || username.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return submitTask(() -> database.getUuidByUsername(username), Optional.empty(), false);
    }

    public Optional<String> getLastKnownUsername(UUID uuid) {
        if (uuid == null) {
            return Optional.empty();
        }
        return database.getLastUsername(uuid);
    }

    public CompletableFuture<Optional<String>> getLastKnownUsernameAsync(UUID uuid) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return submitTask(() -> database.getLastUsername(uuid), Optional.empty(), false);
    }

    private CompletableFuture<Boolean> submitWrite(Supplier<Boolean> task) {
        return submitTask(() -> Boolean.TRUE.equals(task.get()), Boolean.FALSE, true);
    }

    private <T> CompletableFuture<T> submitTask(Supplier<T> task, T fallback, boolean warnOnFalse) {
        if (stopped) {
            return CompletableFuture.completedFuture(fallback);
        }
        CompletableFuture<T> future = new CompletableFuture<>();
        PendingTask<T> entry = new PendingTask<>(future, fallback);
        pending.add(entry);
        future.whenComplete((result, exception) -> pending.remove(entry));
        if (stopped) {
            future.complete(fallback);
            return future;
        }
        try {
            executor.execute(() -> {
                T result;
                try {
                    result = task.get();
                    if (warnOnFalse && Boolean.FALSE.equals(result)) {
                        logger.warn("线路数据未保存，请检查数据库状态");
                    }
                } catch (Throwable exception) {
                    logger.error("异步线路数据操作失败", exception);
                    result = fallback;
                }
                future.complete(result);
            });
        } catch (RejectedExecutionException exception) {
            logger.warn("线路数据库写入队列已满或正在关闭");
            future.complete(fallback);
        }
        return future;
    }

    public void shutdown() {
        stopped = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            pending.forEach(PendingTask::completeFallback);
            pending.clear();
            routes.invalidateAll();
            syncedUsernames.invalidateAll();
        }
    }
}
