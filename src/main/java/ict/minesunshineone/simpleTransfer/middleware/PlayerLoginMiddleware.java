package ict.minesunshineone.simpleTransfer.middleware;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import org.slf4j.Logger;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class PlayerLoginMiddleware {
    public enum LoginState { COMPLETED, REJECTED, TRANSFERRING }

    public record LoginResult(LoginState finalState, String rejectReason) {
        public LoginState getFinalState() { return finalState; }
        public String getRejectReason() { return rejectReason; }
        public static LoginResult completed() { return new LoginResult(LoginState.COMPLETED, null); }
    }

    private final Logger logger;
    private final ConfigManager config;
    private final PlayerConnectionManager connections;
    private final Map<Player, CompletableFuture<LoginResult>> logins = new ConcurrentHashMap<>();
    private final AtomicInteger threadSequence = new AtomicInteger();
    private final ThreadPoolExecutor executor;
    private volatile boolean stopped;

    public PlayerLoginMiddleware(Logger logger, ConfigManager config, PlayerConnectionManager connections) {
        this.logger = logger;
        this.config = config;
        this.connections = connections;
        this.executor = new ThreadPoolExecutor(4, 4, 60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(256), runnable -> {
                    Thread thread = new Thread(runnable, "SimpleTransfer-Login-" + threadSequence.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
        this.executor.allowCoreThreadTimeOut(true);
    }

    private static final LoginResult SHUTTING_DOWN = new LoginResult(LoginState.REJECTED, "服务器正在关闭，请稍后重试");
    private static final LoginResult BUSY = new LoginResult(LoginState.REJECTED, "服务器繁忙，请稍后重试");
    private static final LoginResult FAILED = new LoginResult(LoginState.REJECTED, "登录路由处理失败，请稍后重试");

    public CompletableFuture<LoginResult> processPlayerLogin(Player player) {
        if (!player.isActive()) {
            return CompletableFuture.completedFuture(LoginResult.completed());
        }
        if (stopped) {
            return CompletableFuture.completedFuture(SHUTTING_DOWN);
        }
        CompletableFuture<LoginResult> created = new CompletableFuture<>();
        CompletableFuture<LoginResult> existing = logins.putIfAbsent(player, created);
        if (existing != null) {
            return existing;
        }
        if (stopped || !player.isActive()) {
            logins.remove(player, created);
            created.complete(stopped ? SHUTTING_DOWN : LoginResult.completed());
            return created;
        }
        try {
            executor.execute(() -> runLogin(player, created));
        } catch (RejectedExecutionException exception) {
            logins.remove(player, created);
            logger.warn("登录路由队列已满或正在关闭，玩家 {} 请稍后重试", player.getUsername());
            created.complete(BUSY);
        }
        return created;
    }

    private void runLogin(Player player, CompletableFuture<LoginResult> future) {
        try {
            if (future.isDone() || stopped || !player.isActive()) {
                future.complete(LoginResult.completed());
                return;
            }
            future.complete(process(player));
        } catch (Throwable exception) {
            logger.error("玩家 {} 登录路由处理失败", player.getUsername(), exception);
            future.complete(FAILED);
        } finally {
            logins.remove(player, future);
        }
    }

    private LoginResult process(Player player) {
        if (!player.isActive() || connections.isFloodgatePlayer(player.getUniqueId())) {
            return LoginResult.completed();
        }
        connections.initializePlayer(player);
        if (!player.isActive()) {
            return LoginResult.completed();
        }
        if (config.isRulesEnabled()) {
            List<TransferRule> rules = config.getTransferRules();
            if (!rules.isEmpty()) {
                TransferRule.PlayerContext context = connections.createPlayerContext(player);
                for (TransferRule rule : rules) {
                    TransferRule.Match match = rule.evaluate(context);
                    if (match == TransferRule.Match.GEO_UNAVAILABLE) {
                        return new LoginResult(LoginState.REJECTED, "地区路由数据尚不可用，请稍后重试");
                    }
                    if (match == TransferRule.Match.NO) {
                        continue;
                    }
                    String action = rule.executeAction();
                    if ("REJECT".equals(action)) {
                        return new LoginResult(LoginState.REJECTED, rule.getRejectReason());
                    }
                    if (action == null || action.isBlank()) {
                        return LoginResult.completed();
                    }
                    if (connections.canAutoTransfer(player)) {
                        return transfer(player, action);
                    }
                    return LoginResult.completed();
                }
            }
        }
        if (connections.shouldAutoTransferToHistory(player)) {
            String route = connections.getHistoryRoute(player.getUniqueId());
            if (route != null && !config.getTransferServers().containsKey(route)
                    && config.isTransferTimeoutProtectionEnabled()) {
                route = config.getFallbackServer();
            }
            if (route == null || route.isBlank()) {
                return LoginResult.completed();
            }
            return transfer(player, route);
        }
        return LoginResult.completed();
    }

    private LoginResult transfer(Player player, String route) {
        TransferService.Result result = connections.transfer(player, route, true);
        if (result == TransferService.Result.SUBMITTED) {
            return new LoginResult(LoginState.TRANSFERRING, null);
        }
        return LoginResult.completed();
    }

    public void onPlayerDisconnect(Player player) {
        if (player == null) {
            return;
        }
        CompletableFuture<LoginResult> future = logins.remove(player);
        if (future != null) {
            // 正常完成而非 cancel，避免 Velocity EventTask.resumeWhenComplete 记录 CancellationException 堆栈
            future.complete(LoginResult.completed());
        }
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
            logins.values().forEach(future -> future.complete(LoginResult.completed()));
            logins.clear();
        }
    }
}
