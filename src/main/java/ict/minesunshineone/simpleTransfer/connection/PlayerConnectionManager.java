package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import ict.minesunshineone.simpleTransfer.geoip.GeoIPManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class PlayerConnectionManager {
    private final ConfigManager config;
    private final ProxyServer proxy;
    private final DatabaseManager database;
    private final GeoIPManager geoIP;
    private final PlayerLatencyMonitor latency;
    private final PlayerIPDetector ipDetector;
    private final PlayerRouteManager routes;
    private final ServerFailureTracker failures;
    private final TransferService transfers;

    public PlayerConnectionManager(Logger logger, ProxyServer proxy, ConfigManager config, Path dataPath, Object plugin) {
        this.config = config;
        this.proxy = proxy;
        database = new DatabaseManager(logger, dataPath, config);
        geoIP = new GeoIPManager(logger, dataPath, config);
        ipDetector = new PlayerIPDetector(logger, config, geoIP);
        routes = new PlayerRouteManager(logger, config, database);
        failures = new ServerFailureTracker(logger, config);
        latency = new PlayerLatencyMonitor(logger, config, ipDetector);
        transfers = new TransferService(plugin, proxy, logger, config, routes, ipDetector, failures);
        proxy.getEventManager().register(plugin, transfers);
    }

    public void initializePlayer(Player player) {
        if (isFloodgatePlayer(player.getUniqueId())) {
            return;
        }
        routes.initializePlayer(player.getUniqueId(), player.getUsername());
        ipDetector.detectIPInfo(player);
        if (player.isActive()) {
            latency.initializePlayer(player.getUniqueId());
        }
    }

    public void onPlayerDisconnect(Player player) {
        UUID uuid = player.getUniqueId();
        transfers.onDisconnect(player);
        latency.onPlayerDisconnect(uuid);
        ipDetector.onPlayerDisconnect(uuid);
    }

    public boolean isFloodgatePlayer(UUID uuid) { return ipDetector.isFloodgatePlayer(uuid); }
    public boolean isPlayerVersionSupported(Player player) { return transfers.isSupported(player); }
    public boolean isTransferInProgress(UUID uuid) { return transfers.isInProgress(uuid); }
    public boolean canAutoTransfer(Player player) { return transfers.canAutoTransfer(player); }
    public boolean isPingMonitorEnabled(UUID uuid) { return latency.isPingMonitorEnabled(uuid); }
    public void setPingMonitorEnabled(UUID uuid, boolean enabled) { latency.setPingMonitorEnabled(uuid, enabled); }
    public String getPlayerLocation(UUID uuid) { return ipDetector.getPlayerLocation(uuid); }
    public String getHistoryRoute(UUID uuid) { return routes.getHistoryRoute(uuid); }
    public PlayerLatencyMonitor.LatencyStatistics getLatencyStatistics(UUID uuid) { return latency.getLatencyStatistics(uuid); }

    public void recordLatency(Player player, long ping) {
        if (!isFloodgatePlayer(player.getUniqueId())) {
            latency.recordLatency(player, ping, findConnectedRoute(player));
        }
    }

    public String findConnectedRoute(Player player) {
        return player.getVirtualHost().flatMap(address -> config.getTransferServers().entrySet().stream()
                .filter(entry -> entry.getValue().getHost().equalsIgnoreCase(address.getHostString())
                        && entry.getValue().getPort() == address.getPort())
                .map(Map.Entry::getKey).findFirst()).orElse(null);
    }

    public String getCurrentRoute(UUID uuid) {
        return proxy.getPlayer(uuid).map(this::findConnectedRoute).orElse(null);
    }

    public boolean shouldAutoTransferToHistory(Player player) {
        String route = routes.getHistoryRoute(player.getUniqueId());
        return canAutoTransfer(player) && route != null && !failures.isServerRecentlyFailed(player.getUniqueId(), route);
    }

    public TransferRule.PlayerContext createPlayerContext(Player player) {
        TransferRule.PlayerContext context = ipDetector.createPlayerContext(player);
        return new TransferRule.PlayerContext(context == null ? null : context.getCountry(),
                context == null ? null : context.getProvince(), context == null ? null : context.getIsp(),
                routes.hasHistoryRoute(player.getUniqueId()), player.getUniqueId(),
                player.getVirtualHost().map(InetSocketAddress::getHostString).orElse(""),
                player.getVirtualHost().map(InetSocketAddress::getPort).orElse(25565));
    }

    public TransferService.Result inspectTransfer(Player player, String route, boolean automatic) {
        return transfers.inspect(player, route, automatic);
    }

    public TransferService.Result transfer(Player player, String route, boolean automatic) {
        return transfers.transfer(player, route, automatic);
    }

    public void onServerConnected(UUID uuid, String route) {
        failures.onServerConnected(uuid, route);
    }

    public TransferService.Result adminTransferPlayer(Player player, String route, ServerInfo serverInfo) {
        return transfer(player, route, false);
    }

    public CompletableFuture<Boolean> updateOfflineRoute(UUID uuid, String route, String name, String operator) {
        return routes.updateOfflineRoute(uuid, route, name, operator);
    }

    public Optional<UUID> findPlayerUuidByName(String username) { return routes.findPlayerUuidByName(username); }
    public Optional<String> getLastKnownUsername(UUID uuid) { return routes.getLastKnownUsername(uuid); }

    public String getPlayerStatusInfo(Player player) {
        String route = findConnectedRoute(player);
        StringBuilder status = new StringBuilder(" ➤ 当前延迟: ").append(player.getPing()).append("ms\n")
                .append(" ➤ 当前线路: ").append(route == null ? "默认入口" : route).append("\n")
                .append(" ➤ 历史线路: ").append(Optional.ofNullable(routes.getCurrentRoute(player.getUniqueId())).orElse("无"))
                .append("\n").append(" ➤ 延迟监控: ").append(isPingMonitorEnabled(player.getUniqueId()) ? "已启用" : "已禁用")
                .append("\n");
        String location = getPlayerLocation(player.getUniqueId());
        if (location != null) {
            status.append(" ➤ 位置信息: ").append(location).append("\n");
        }
        PlayerLatencyMonitor.LatencyStatistics statistics = getLatencyStatistics(player.getUniqueId());
        if (statistics != null) {
            status.append(" ➤ 平均延迟: ").append(Math.round(statistics.avgPing)).append("ms (最近")
                    .append(statistics.sampleCount).append("次记录)\n");
        }
        return status.toString();
    }

    public void shutdown() {
        routes.shutdown();
        database.close();
        geoIP.close();
    }
}
