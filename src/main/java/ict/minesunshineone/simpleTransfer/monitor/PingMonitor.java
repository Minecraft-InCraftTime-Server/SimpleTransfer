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
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class PingMonitor {
    private final ProxyServer server;
    private final ConfigManager config;
    private final Logger logger;
    private volatile PlayerConnectionManager connections;
    private ScheduledTask monitorTask;
    private final Set<ScheduledTask> batches = new HashSet<>();
    private volatile long generation;

    public PingMonitor(ProxyServer server, ConfigManager config, Logger logger) {
        this.server = server;
        this.config = config;
        this.logger = logger;
    }

    public void setConnectionManager(PlayerConnectionManager connections) {
        this.connections = connections;
    }

    public void start(Object plugin) {
        long currentGeneration;
        List<ScheduledTask> previous;
        synchronized (this) {
            currentGeneration = ++generation;
            previous = detachTasks();
        }
        previous.forEach(ScheduledTask::cancel);

        if (!config.isPingMonitorEnabled()) {
            return;
        }

        int interval = config.getCheckInterval();
        ScheduledTask task = server.getScheduler().buildTask(plugin,
                () -> collectBatches(plugin, currentGeneration, interval))
                .repeat(interval, TimeUnit.SECONDS)
                .schedule();

        boolean stale;
        synchronized (this) {
            stale = generation != currentGeneration;
            if (!stale) {
                monitorTask = task;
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
        }
        previous.forEach(ScheduledTask::cancel);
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
        if (allPlayers.isEmpty()) {
            return;
        }

        List<Player> players = List.copyOf(allPlayers);
        int playerCount = players.size();
        int batchSize = playerCount <= 100 ? 50 : playerCount <= 500 ? 100 : 200;
        int batchCount = (playerCount + batchSize - 1) / batchSize;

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

        checkBatch(players, 0, Math.min(batchSize, playerCount), currentGeneration);
    }

    private void checkBatch(List<Player> players, int start, int end, long currentGeneration) {
        for (int playerIndex = start; playerIndex < end; playerIndex++) {
            if (generation != currentGeneration || !config.isPingMonitorEnabled()) {
                return;
            }
            Player player = players.get(playerIndex);
            if (!player.isActive()) {
                continue;
            }
            try {
                checkPlayerPing(player);
            } catch (Exception exception) {
                logger.error("检查玩家 {} 延迟失败", player.getUsername(), exception);
            }
        }
    }

    public void checkPlayerPing(Player player) {
        PlayerConnectionManager manager = this.connections;
        if (player != null && config.isPingMonitorEnabled() && manager != null) {
            manager.recordLatency(player, player.getPing());
        }
    }
}
