package ict.minesunshineone.simpleTransfer.monitor;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public final class PingMonitor {
    private final ProxyServer server;
    private final ConfigManager config;
    private final Logger logger;
    private volatile PlayerConnectionManager connections;
    private ScheduledTask monitorTask;
    private final Set<ScheduledTask> batches = new HashSet<>();
    private volatile long generation;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong lastCheckTimestamp = new AtomicLong(0L);
    private final AtomicInteger lastCheckedPlayerCount = new AtomicInteger(0);
    private final AtomicLong totalChecksCompleted = new AtomicLong(0L);

    public PingMonitor(ProxyServer server, ConfigManager config, Logger logger) {
        this.server = server;
        this.config = config;
        this.logger = logger;
    }

    public void setConnectionManager(PlayerConnectionManager connections) {
        this.connections = connections;
    }

    public void start(Object plugin) {
        Objects.requireNonNull(plugin, "plugin");
        long currentGeneration;
        List<ScheduledTask> previous;
        synchronized (this) {
            currentGeneration = ++generation;
            previous = detachTasks();
            running.set(false);
        }
        previous.forEach(ScheduledTask::cancel);

        if (!config.isPingMonitorEnabled()) {
            return;
        }

        int interval = Math.max(1, config.getCheckInterval());
        ScheduledTask task = server.getScheduler().buildTask(plugin,
                () -> collectBatches(plugin, currentGeneration, interval))
                .repeat(interval, TimeUnit.SECONDS)
                .schedule();

        boolean stale;
        synchronized (this) {
            stale = generation != currentGeneration;
            if (!stale) {
                monitorTask = task;
                running.set(true);
            }
        }
        if (stale) {
            task.cancel();
        }
    }

    public void stop() {
        List<ScheduledTask> previous;
        synchronized (this) {
            generation++;
            previous = detachTasks();
            running.set(false);
        }
        previous.forEach(ScheduledTask::cancel);
    }

    public boolean isRunning() {
        return running.get();
    }

    public long getLastCheckTimestamp() {
        return lastCheckTimestamp.get();
    }

    public int getLastCheckedPlayerCount() {
        return lastCheckedPlayerCount.get();
    }

    public long getTotalChecksCompleted() {
        return totalChecksCompleted.get();
    }

    private List<ScheduledTask> detachTasks() {
        List<ScheduledTask> previous = new ArrayList<>(batches.size() + 1);
        previous.addAll(batches);
        batches.clear();
        if (monitorTask != null) {
            previous.add(monitorTask);
            monitorTask = null;
        }
        return previous;
    }

    private void collectBatches(Object plugin, long currentGeneration, int interval) {
        List<ScheduledTask> previous;
        synchronized (this) {
            if (generation != currentGeneration) {
                return;
            }
            previous = new ArrayList<>(batches);
            batches.clear();
        }
        previous.forEach(ScheduledTask::cancel);

        if (!config.isPingMonitorEnabled() || generation != currentGeneration) {
            return;
        }

        Collection<Player> allPlayers = server.getAllPlayers();
        if (allPlayers == null || allPlayers.isEmpty()) {
            lastCheckTimestamp.set(System.currentTimeMillis());
            lastCheckedPlayerCount.set(0);
            return;
        }

        List<Player> players = List.copyOf(allPlayers);
        int playerCount = players.size();
        lastCheckTimestamp.set(System.currentTimeMillis());
        lastCheckedPlayerCount.set(playerCount);

        int batchSize = playerCount <= 100 ? 50 : playerCount <= 500 ? 100 : 200;
        int batchCount = (playerCount + batchSize - 1) / batchSize;

        // 优先调度后续错峰批次（delay > 0），批次完成后自动移出集合避免引用滞留
        for (int batchIndex = 1; batchIndex < batchCount; batchIndex++) {
            if (generation != currentGeneration) {
                return;
            }
            int start = batchIndex * batchSize;
            int end = Math.min(start + batchSize, playerCount);
            long delay = (long) batchIndex * interval * 1000L / batchCount;
            AtomicReference<ScheduledTask> taskRef = new AtomicReference<>();
            ScheduledTask task = server.getScheduler().buildTask(plugin, () -> {
                try {
                    checkBatch(players, start, end, currentGeneration);
                } finally {
                    ScheduledTask self = taskRef.get();
                    if (self != null) {
                        synchronized (PingMonitor.this) {
                            batches.remove(self);
                        }
                    }
                }
            }).delay(delay, TimeUnit.MILLISECONDS).schedule();
            taskRef.set(task);

            boolean stale;
            synchronized (this) {
                stale = generation != currentGeneration;
                if (!stale) {
                    batches.add(task);
                }
            }
            if (stale) {
                task.cancel();
            }
        }

        // 首批（delay == 0）直接在当前异步调度线程执行，<=50 人在线时零额外任务调度开销
        checkBatch(players, 0, Math.min(batchSize, playerCount), currentGeneration);
    }

    private void checkBatch(List<Player> players, int start, int end, long currentGeneration) {
        int checked = 0;
        for (int playerIndex = start; playerIndex < end; playerIndex++) {
            if (generation != currentGeneration || !config.isPingMonitorEnabled()) {
                break;
            }
            Player player = players.get(playerIndex);
            if (player == null || !player.isActive()) {
                continue;
            }
            try {
                checkPlayerPing(player);
                checked++;
            } catch (Exception exception) {
                logger.error("检查玩家 {} 延迟失败", player.getUsername(), exception);
            }
        }
        if (checked > 0) {
            totalChecksCompleted.addAndGet(checked);
        }
    }

    public void checkPlayerPing(Player player) {
        PlayerConnectionManager manager = this.connections;
        if (player != null && config.isPingMonitorEnabled() && manager != null) {
            manager.recordLatency(player, player.getPing());
        }
    }
}
