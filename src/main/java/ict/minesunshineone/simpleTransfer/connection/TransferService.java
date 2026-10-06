package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreTransferEvent;
import com.velocitypowered.api.network.HandshakeIntent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import ict.minesunshineone.simpleTransfer.message.Messages;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class TransferService {
    public enum Result {
        SUBMITTED, ALREADY_CONNECTED, BUSY, UNSUPPORTED, DENIED, UNAVAILABLE, FAILED
    }

    private final Object plugin;
    private final ProxyServer proxy;
    private final Logger logger;
    private final ConfigManager config;
    private final PlayerRouteManager routes;
    private final PlayerIPDetector ipDetector;
    private final ServerFailureTracker failures;
    private final Map<UUID, Request> requests = new ConcurrentHashMap<>();
    private final Cache<UUID, Boolean> cooldowns = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(10)).maximumSize(10000).build();

    public TransferService(Object plugin, ProxyServer proxy, Logger logger, ConfigManager config,
                           PlayerRouteManager routes, PlayerIPDetector ipDetector, ServerFailureTracker failures) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.logger = logger;
        this.config = config;
        this.routes = routes;
        this.ipDetector = ipDetector;
        this.failures = failures;
    }

    public boolean isSupported(Player player) {
        return !ipDetector.isFloodgatePlayer(player.getUniqueId())
                && player.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_20_5) >= 0
                && player.getProtocolVersion().getProtocol() >= config.getMinProtocolVersion();
    }

    public boolean canAutoTransfer(Player player) {
        return player.isActive() && isSupported(player) && !isInProgress(player.getUniqueId())
                && cooldowns.getIfPresent(player.getUniqueId()) == null
                && player.getHandshakeIntent() != HandshakeIntent.TRANSFER;
    }

    public boolean isInProgress(UUID uuid) {
        return requests.containsKey(uuid);
    }

    public Result inspect(Player player, String route, boolean automatic) {
        return inspect(player, route, automatic, config.getTransferServers().get(route));
    }

    private Result inspect(Player player, String route, boolean automatic, ServerInfo target) {
        if (target == null || !player.isActive()) {
            return Result.UNAVAILABLE;
        }
        if (!isSupported(player)) {
            return Result.UNSUPPORTED;
        }
        if (target.requiresPermission() && !player.hasPermission(target.getPermission())) {
            return Result.DENIED;
        }
        if (player.getVirtualHost().filter(address -> address.getHostString().equalsIgnoreCase(target.getHost())
                && address.getPort() == target.getPort()).isPresent()) {
            return Result.ALREADY_CONNECTED;
        }
        UUID uuid = player.getUniqueId();
        if (automatic && (!canAutoTransfer(player) || failures.isServerRecentlyFailed(uuid, route))) {
            return Result.BUSY;
        }
        if (isInProgress(uuid)) {
            return Result.BUSY;
        }
        return Result.SUBMITTED;
    }

    public Result transfer(Player player, String route, boolean automatic) {
        ServerInfo target = config.getTransferServers().get(route);
        Result result = inspect(player, route, automatic, target);
        if (result != Result.SUBMITTED) {
            return result;
        }
        UUID uuid = player.getUniqueId();
        InetSocketAddress address = InetSocketAddress.createUnresolved(target.getHost(), target.getPort());
        Request request = new Request(player, route, address);
        if (requests.putIfAbsent(uuid, request) != null) {
            return Result.BUSY;
        }
        try {
            proxy.getScheduler().buildTask(plugin, () -> {
                if (requests.remove(uuid, request) && player.isActive()) {
                    failures.recordServerFailure(uuid, route);
                    logger.warn("玩家 {} 的转移请求未完成断开，已解除转移锁", player.getUsername());
                }
            }).delay(config.getTransferTimeout(), TimeUnit.MILLISECONDS).schedule();
            player.transferToHost(address);
            return Result.SUBMITTED;
        } catch (Exception exception) {
            requests.remove(uuid, request);
            logger.error("玩家 {} 转移到线路 {} 失败", player.getUsername(), route, exception);
            return Result.FAILED;
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onPreTransfer(PreTransferEvent event) {
        Player player = event.player();
        UUID uuid = player.getUniqueId();
        Request request = requests.get(uuid);
        if (request == null || request.player() != player || request.address() != event.originalAddress()) {
            return;
        }
        InetSocketAddress destination = event.getResult().address();
        if (!event.getResult().isAllowed() || (destination != null && !destination.equals(request.address()))) {
            requests.remove(uuid, request);
            return;
        }
        routes.recordRoute(player, request.route());
        cooldowns.put(uuid, true);
        ServerInfo target = config.getTransferServers().get(request.route());
        String display = target == null ? request.route() : target.getDisplayName();
        Messages.send(player, "开始切换到「" + display + "」，客户端将重新连接。", Messages.SUCCESS);
    }

    public void onDisconnect(Player player) {
        requests.computeIfPresent(player.getUniqueId(), (uuid, request) -> request.player() == player ? null : request);
    }

    private record Request(Player player, String route, InetSocketAddress address) {
    }
}
