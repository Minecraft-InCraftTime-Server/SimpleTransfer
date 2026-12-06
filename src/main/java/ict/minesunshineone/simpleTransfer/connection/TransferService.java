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

    private static final long DEFAULT_TIMEOUT_MS = 4000L;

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
        if (player == null) {
            return false;
        }
        ProtocolVersion version = player.getProtocolVersion();
        if (version == null
                || version.compareTo(ProtocolVersion.MINECRAFT_1_20_5) < 0
                || version.getProtocol() < config.getMinProtocolVersion()) {
            return false;
        }
        return !ipDetector.isFloodgatePlayer(player.getUniqueId());
    }

    public boolean canAutoTransfer(Player player) {
        if (stopped || player == null || !player.isActive()) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        return player.getHandshakeIntent() != HandshakeIntent.TRANSFER
                && cooldowns.getIfPresent(uuid) == null
                && !isInProgress(uuid)
                && isSupported(player);
    }

    public boolean isInProgress(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        Request existing = requests.get(uuid);
        if (existing == null) {
            return false;
        }
        // 清理快速重连场景中已离线旧会话残留的过期请求锁
        if (!existing.player.isActive()) {
            finish(uuid, existing, RequestState.DISCONNECTED);
            return false;
        }
        return true;
    }

    public Result inspect(Player player, String route, boolean automatic) {
        if (player == null || route == null || route.isBlank()) {
            return Result.UNAVAILABLE;
        }
        return inspect(player, route, automatic, config.getTransferServers().get(route));
    }

    private Result inspect(Player player, String route, boolean automatic, ServerInfo target) {
        if (stopped || player == null || route == null || route.isBlank() || target == null || !player.isActive()) {
            return Result.UNAVAILABLE;
        }
        if (!isSupported(player)) {
            return Result.UNSUPPORTED;
        }
        if (target.requiresPermission() && !player.hasPermission(target.getPermission())) {
            return Result.DENIED;
        }
        InetSocketAddress virtualHost = player.getVirtualHost().orElse(null);
        if (isSameEndpoint(virtualHost, target)) {
            return Result.ALREADY_CONNECTED;
        }
        UUID uuid = player.getUniqueId();
        if (isInProgress(uuid)) {
            return Result.BUSY;
        }
        if (automatic && (cooldowns.getIfPresent(uuid) != null
                || player.getHandshakeIntent() == HandshakeIntent.TRANSFER
                || failures.isServerRecentlyFailed(uuid, route))) {
            return Result.BUSY;
        }
        return Result.SUBMITTED;
    }

    public Result transfer(Player player, String route, boolean automatic) {
        if (player == null || route == null || route.isBlank()) {
            return Result.UNAVAILABLE;
        }
        ServerInfo target = config.getTransferServers().get(route);
        Result result = inspect(player, route, automatic, target);
        if (result != Result.SUBMITTED) {
            return result;
        }
        UUID uuid = player.getUniqueId();
        InetSocketAddress address = InetSocketAddress.createUnresolved(target.getHost(), target.getPort());
        Request request = new Request(player, route, target.getDisplayName(), address);
        Request existing = requests.putIfAbsent(uuid, request);
        if (existing != null) {
            if (!existing.player.isActive()) {
                finish(uuid, existing, RequestState.DISCONNECTED);
                existing = requests.putIfAbsent(uuid, request);
            }
            if (existing != null) {
                return Result.BUSY;
            }
        }
        if (stopped || !player.isActive()) {
            finish(uuid, request, RequestState.STOPPED);
            return Result.UNAVAILABLE;
        }
        try {
            long timeoutMs = config.getTransferTimeout();
            if (timeoutMs <= 0) {
                timeoutMs = DEFAULT_TIMEOUT_MS;
            }
            ScheduledTask timeout = proxy.getScheduler().buildTask(plugin, () -> {
                if (finish(uuid, request, RequestState.EXPIRED) && player.isActive()) {
                    failures.recordServerFailure(uuid, route);
                    logger.warn("玩家 {} 的转移请求未完成断开，已解除转移锁", player.getUsername());
                }
            }).delay(timeoutMs, TimeUnit.MILLISECONDS).schedule();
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
        if (request == null || request.player != player || !isSameEndpoint(request.address, event.originalAddress())) {
            return;
        }
        if (stopped || !player.isActive()) {
            finish(uuid, request, RequestState.DISCONNECTED);
            return;
        }
        PreTransferEvent.TransferResult result = event.getResult();
        InetSocketAddress destination = result.address();
        if (!result.isAllowed() || (destination != null && !isSameEndpoint(destination, request.address))) {
            finish(uuid, request, RequestState.CANCELLED);
            return;
        }
        if (!request.state.compareAndSet(RequestState.PENDING, RequestState.ACCEPTED)) {
            return;
        }
        routes.recordRoute(player, request.route);
        cooldowns.put(uuid, Boolean.TRUE);
        ServerInfo target = config.getTransferServers().get(request.route);
        String display = target == null ? request.displayName : target.getDisplayName();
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
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        Request request = requests.get(uuid);
        if (request != null && request.player == player) {
            finish(uuid, request, RequestState.DISCONNECTED);
        }
    }

    public void shutdown() {
        stopped = true;
        requests.forEach((uuid, request) -> finish(uuid, request, RequestState.STOPPED));
        requests.clear();
        cooldowns.invalidateAll();
    }

    private static boolean isSameEndpoint(InetSocketAddress address, ServerInfo target) {
        if (address == null || target == null || address.getPort() != target.getPort()) {
            return false;
        }
        String actualHost = normalizeHost(address.getHostString());
        String targetHost = normalizeHost(target.getHost());
        return actualHost != null && targetHost != null && actualHost.equalsIgnoreCase(targetHost);
    }

    private static boolean isSameEndpoint(InetSocketAddress left, InetSocketAddress right) {
        if (left == right) {
            return true;
        }
        if (left == null || right == null || left.getPort() != right.getPort()) {
            return false;
        }
        String leftHost = normalizeHost(left.getHostString());
        String rightHost = normalizeHost(right.getHostString());
        return leftHost != null && rightHost != null && leftHost.equalsIgnoreCase(rightHost);
    }

    private static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        return end == host.length() ? host : host.substring(0, end);
    }

    private static final class Request {
        private final Player player;
        private final String route;
        private final String displayName;
        private final InetSocketAddress address;
        private final AtomicReference<RequestState> state = new AtomicReference<>(RequestState.PENDING);
        private final AtomicReference<ScheduledTask> timeout = new AtomicReference<>();

        private Request(Player player, String route, String displayName, InetSocketAddress address) {
            this.player = player;
            this.route = route;
            this.displayName = displayName != null ? displayName : route;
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
