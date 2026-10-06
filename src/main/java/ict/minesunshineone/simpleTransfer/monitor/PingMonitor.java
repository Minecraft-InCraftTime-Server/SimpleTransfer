package ict.minesunshineone.simpleTransfer.monitor;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class PingMonitor {
    private final ProxyServer server;
    private final ConfigManager config;
    private final Logger logger;
    private PlayerConnectionManager connections;
    private ScheduledTask monitorTask;
    private final List<ScheduledTask> batches = new ArrayList<>();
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
        int interval = config.getCheckInterval();
        ScheduledTask task = server.getScheduler().buildTask(plugin,
                () -> collectBatches(plugin, currentGeneration, interval)).repeat(interval, TimeUnit.SECONDS).schedule();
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
        List<ScheduledTask> previous = new ArrayList<>(batches);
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
        List<Player> players = List.copyOf(server.getAllPlayers());
        int batchSize = players.size() <= 100 ? 50 : players.size() <= 500 ? 100 : 200;
        int batchCount = (players.size() + batchSize - 1) / batchSize;
        for (int batchIndex = 0; batchIndex < batchCount; batchIndex++) {
            if (generation != currentGeneration) {
                return;
            }
            int start = batchIndex * batchSize;
            int end = Math.min(start + batchSize, players.size());
            long delay = batchIndex * interval * 1000L / batchCount;
            ScheduledTask task = server.getScheduler().buildTask(plugin,
                    () -> checkBatch(players, start, end, currentGeneration)).delay(delay, TimeUnit.MILLISECONDS).schedule();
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
        if (config.isPingMonitorEnabled() && connections != null) {
            connections.recordLatency(player, player.getPing());
        }
    }
}
