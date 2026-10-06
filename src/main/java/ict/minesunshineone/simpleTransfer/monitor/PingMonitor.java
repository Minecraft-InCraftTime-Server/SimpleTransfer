package ict.minesunshineone.simpleTransfer.monitor;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

public final class PingMonitor {
    private final ProxyServer server;
    private final ConfigManager config;
    private final Logger logger;
    private PlayerConnectionManager connections;
    private ScheduledTask monitorTask;
    private final ConcurrentLinkedQueue<ScheduledTask> batches = new ConcurrentLinkedQueue<>();

    public PingMonitor(ProxyServer server, ConfigManager config, Logger logger) {
        this.server = server;
        this.config = config;
        this.logger = logger;
    }

    public void setConnectionManager(PlayerConnectionManager connections) {
        this.connections = connections;
    }

    public synchronized void start(Object plugin) {
        if (monitorTask != null) {
            monitorTask.cancel();
        }
        batches.forEach(ScheduledTask::cancel);
        batches.clear();
        int interval = config.getCheckInterval();
        monitorTask = server.getScheduler().buildTask(plugin, () -> {
            batches.clear();
            if (!config.isPingMonitorEnabled()) {
                return;
            }
            List<Player> players = new ArrayList<>(server.getAllPlayers());
            int batchSize = players.size() <= 100 ? 50 : players.size() <= 500 ? 100 : 200;
            int batchCount = (players.size() + batchSize - 1) / batchSize;
            for (int batchIndex = 0; batchIndex < batchCount; batchIndex++) {
                List<Player> batch = List.copyOf(players.subList(batchIndex * batchSize,
                        Math.min((batchIndex + 1) * batchSize, players.size())));
                long delay = batchIndex * interval * 1000L / batchCount;
                batches.add(server.getScheduler().buildTask(plugin, () -> {
                    for (Player player : batch) {
                        if (!player.isActive()) {
                            continue;
                        }
                        try {
                            checkPlayerPing(player);
                        } catch (Exception exception) {
                            logger.error("检查玩家 {} 延迟失败", player.getUsername(), exception);
                        }
                    }
                }).delay(delay, TimeUnit.MILLISECONDS).schedule());
            }
        }).repeat(interval, TimeUnit.SECONDS).schedule();
    }

    public void checkPlayerPing(Player player) {
        if (config.isPingMonitorEnabled() && connections != null) {
            connections.recordLatency(player, player.getPing());
        }
    }

}
