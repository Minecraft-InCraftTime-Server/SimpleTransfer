package ict.minesunshineone.simpleTransfer.connection;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreTransferEvent;
import com.velocitypowered.api.network.HandshakeIntent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public final class TransferService {
    public enum Result {
        SUBMITTED, ALREADY_CONNECTED, BUSY, UNSUPPORTED, DENIED, UNAVAILABLE, FAILED
    }

    private enum RequestState {
        PENDING, ACCEPTED, CANCELLED, EXPIRED, DISCONNECTED, FAILED, STOPPED;

        boolean isTerminal() {
            return this != PENDING && this != ACCEPTED;
        }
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
    private volatile boolean stopped;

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
        return !stopped && player.isActive() && isSupported(player) && !isInProgress(player.getUniqueId())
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
        if (stopped || target == null || !player.isActive()) {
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
        if (stopped || !player.isActive()) {
            finish(uuid, request, RequestState.STOPPED);
            return Result.UNAVAILABLE;
        }
        try {
            ScheduledTask timeout = proxy.getScheduler().buildTask(plugin, () -> {
                if (finish(uuid, request, RequestState.EXPIRED) && player.isActive()) {
                    failures.recordServerFailure(uuid, route);
                    logger.warn("玩家 {} 的转移请求未完成断开，已解除转移锁", player.getUsername());
                }
            }).delay(config.getTransferTimeout(), TimeUnit.MILLISECONDS).schedule();
            request.attachTimeout(timeout);
            if (request.state.get().isTerminal()) {
                return Result.UNAVAILABLE;
            }
            player.transferToHost(address);
            return Result.SUBMITTED;
        } catch (Exception exception) {
            finish(uuid, request, RequestState.FAILED);
            logger.error("玩家 {} 转移到线路 {} 失败", player.getUsername(), route, exception);
            return Result.FAILED;
        }
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void onPreTransfer(PreTransferEvent event) {
        Player player = event.player();
        UUID uuid = player.getUniqueId();
        Request request = requests.get(uuid);
        if (request == null || request.player != player || request.address != event.originalAddress()) {
            return;
        }
        if (stopped || !player.isActive()) {
            finish(uuid, request, RequestState.DISCONNECTED);
            return;
        }
        PreTransferEvent.TransferResult result = event.getResult();
        InetSocketAddress destination = result.address();
        if (!result.isAllowed() || (destination != null && !destination.equals(request.address))) {
            finish(uuid, request, RequestState.CANCELLED);
            return;
        }
        if (!request.state.compareAndSet(RequestState.PENDING, RequestState.ACCEPTED)) {
            return;
        }
        routes.recordRoute(player, request.route);
        cooldowns.put(uuid, true);
        ServerInfo target = config.getTransferServers().get(request.route);
        String display = target == null ? request.route : target.getDisplayName();
        Messages.send(player, "开始切换到「" + display + "」，客户端将重新连接。", Messages.SUCCESS);
    }

    private boolean finish(UUID uuid, Request request, RequestState terminal) {
        RequestState previous;
        do {
            previous = request.state.get();
            if (previous.isTerminal()) {
                return false;
            }
        } while (!request.state.compareAndSet(previous, terminal));
        requests.remove(uuid, request);
        request.releaseTimeout(terminal != RequestState.EXPIRED);
        return true;
    }

    public void onDisconnect(Player player) {
        UUID uuid = player.getUniqueId();
        Request request = requests.get(uuid);
        if (request != null && request.player == player) {
            finish(uuid, request, RequestState.DISCONNECTED);
        }
    }

    public void shutdown() {
        stopped = true;
        requests.forEach((uuid, request) -> finish(uuid, request, RequestState.STOPPED));
        cooldowns.invalidateAll();
    }

    private static final class Request {
        private final Player player;
        private final String route;
        private final InetSocketAddress address;
        private final AtomicReference<RequestState> state = new AtomicReference<>(RequestState.PENDING);
        private final AtomicReference<ScheduledTask> timeout = new AtomicReference<>();

        private Request(Player player, String route, InetSocketAddress address) {
            this.player = player;
            this.route = route;
            this.address = address;
        }

        private void attachTimeout(ScheduledTask task) {
            timeout.set(task);
            if (state.get().isTerminal()) {
                releaseTimeout(true);
            }
        }

        private void releaseTimeout(boolean cancel) {
            ScheduledTask task = timeout.getAndSet(null);
            if (task != null && cancel) {
                task.cancel();
            }
        }
    }
}
