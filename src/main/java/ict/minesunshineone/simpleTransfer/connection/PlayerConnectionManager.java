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
import java.util.Objects;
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
        if (!player.isActive()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (isFloodgatePlayer(uuid)) {
            return;
        }
        routes.initializePlayer(uuid, player.getUsername());
        if (!player.isActive()) {
            return;
        }
        ipDetector.detectIPInfo(player);
        if (player.isActive()) {
            latency.initializePlayer(uuid);
            if (player.isActive()) {
                return;
            }
        }
        if (!hasNewerSession(uuid, player)) {
            latency.onPlayerDisconnect(uuid);
            ipDetector.onPlayerDisconnect(uuid);
        }
    }

    public void onPlayerDisconnect(Player player) {
        UUID uuid = player.getUniqueId();
        transfers.onDisconnect(player);
        if (hasNewerSession(uuid, player)) {
            return;
        }
        latency.onPlayerDisconnect(uuid);
        ipDetector.onPlayerDisconnect(uuid);
    }

    private boolean hasNewerSession(UUID uuid, Player player) {
        return proxy.getPlayer(uuid).filter(current -> current != player).isPresent();
    }

    public boolean isFloodgatePlayer(UUID uuid) { return ipDetector.isFloodgatePlayer(uuid); }
    public boolean isPlayerVersionSupported(Player player) { return transfers.isSupported(player); }
    public boolean isTransferInProgress(UUID uuid) { return transfers.isInProgress(uuid); }
    public CompletableFuture<Void> awaitTransferCompletion(Player player) { return transfers.awaitTransferCompletion(player); }
    public boolean canAutoTransfer(Player player) { return transfers.canAutoTransfer(player); }
    public boolean isPingMonitorEnabled(UUID uuid) { return latency.isPingMonitorEnabled(uuid); }
    public void setPingMonitorEnabled(UUID uuid, boolean enabled) { latency.setPingMonitorEnabled(uuid, enabled); }
    public String getPlayerLocation(UUID uuid) { return ipDetector.getPlayerLocation(uuid); }
    public String getHistoryRoute(UUID uuid) { return routes.getHistoryRoute(uuid); }
    public CompletableFuture<String> getHistoryRouteAsync(UUID uuid) { return routes.getHistoryRouteAsync(uuid); }
    public PlayerLatencyMonitor.LatencyStatistics getLatencyStatistics(UUID uuid) { return latency.getLatencyStatistics(uuid); }
    public boolean isServerRecentlyFailed(UUID uuid, String route) { return failures.isServerRecentlyFailed(uuid, route); }

    public void recordLatency(Player player, long ping) {
        if (ping <= 0) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (!latency.isInitialized(uuid) || !isPingMonitorEnabled(uuid) || isFloodgatePlayer(uuid)) {
            return;
        }
        latency.recordLatency(player, ping, findConnectedRoute(player));
    }

    public String findConnectedRoute(Player player) {
        InetSocketAddress virtualHost = player.getVirtualHost().orElse(null);
        return virtualHost == null ? null : config.findConnectedRoute(virtualHost);
    }

    public String getCurrentRoute(UUID uuid) {
        return uuid == null ? null : proxy.getPlayer(uuid).map(this::findConnectedRoute).orElse(null);
    }

    public boolean shouldAutoTransferToHistory(Player player) {
        if (!canAutoTransfer(player)) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        String route = routes.getHistoryRoute(uuid);
        return route != null && !failures.isServerRecentlyFailed(uuid, route);
    }

    public TransferRule.PlayerContext createPlayerContext(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerIPDetector.IPInfo info = ipDetector.getIPInfo(uuid);
        if (info == null) {
            // The bounded display cache may evict an active player. Use the fresh lookup
            // directly so rule evaluation does not depend on a successful cache insertion.
            info = ipDetector.detectIPInfo(player);
        }
        InetSocketAddress virtualHost = player.getVirtualHost().orElse(null);
        String host = virtualHost == null ? "" : Objects.requireNonNullElse(virtualHost.getHostString(), "");
        int port = virtualHost == null ? 25565 : virtualHost.getPort();
        return new TransferRule.PlayerContext(
                info == null ? null : info.country,
                info == null ? null : info.province,
                info == null ? null : info.isp,
                routes.hasHistoryRoute(uuid),
                uuid,
                host,
                port,
                info != null && info.geoUnavailable);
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
    public CompletableFuture<Optional<UUID>> findPlayerUuidByNameAsync(String username) { return routes.findPlayerUuidByNameAsync(username); }
    public Optional<String> getLastKnownUsername(UUID uuid) { return routes.getLastKnownUsername(uuid); }
    public CompletableFuture<Optional<String>> getLastKnownUsernameAsync(UUID uuid) { return routes.getLastKnownUsernameAsync(uuid); }

    public String getPlayerStatusInfo(Player player) {
        UUID uuid = player.getUniqueId();
        String route = findConnectedRoute(player);
        String historyRoute = routes.getHistoryRoute(uuid);
        StringBuilder status = new StringBuilder(192)
                .append(" ➤ 当前延迟: ").append(player.getPing()).append("ms\n")
                .append(" ➤ 当前线路: ").append(route == null ? "默认入口" : route).append("\n")
                .append(" ➤ 历史线路: ").append(historyRoute == null ? "无" : historyRoute).append("\n")
                .append(" ➤ 延迟监控: ").append(isPingMonitorEnabled(uuid) ? "已启用" : "已禁用").append("\n");
        String location = getPlayerLocation(uuid);
        if (location != null) {
            status.append(" ➤ 位置信息: ").append(location).append("\n");
        }
        PlayerLatencyMonitor.LatencyStatistics statistics = getLatencyStatistics(uuid);
        if (statistics != null) {
            status.append(" ➤ 平均延迟: ").append(Math.round(statistics.avgPing)).append("ms (最近")
                    .append(statistics.sampleCount).append("次记录)\n");
        }
        return status.toString();
    }

    public void shutdown() {
        transfers.shutdown();
        latency.shutdown();
        ipDetector.shutdown();
        failures.shutdown();
        routes.shutdown();
        database.close();
        geoIP.close();
    }
}
