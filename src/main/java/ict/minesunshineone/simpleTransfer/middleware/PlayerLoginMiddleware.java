package ict.minesunshineone.simpleTransfer.middleware;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import org.slf4j.Logger;

import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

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
    private final ExecutorService executor = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256), runnable -> {
                Thread thread = new Thread(runnable, "SimpleTransfer-Login");
                thread.setDaemon(true);
                return thread;
            });

    public PlayerLoginMiddleware(Logger logger, ConfigManager config, PlayerConnectionManager connections) {
        this.logger = logger;
        this.config = config;
        this.connections = connections;
    }

    public CompletableFuture<LoginResult> processPlayerLogin(Player player) {
        CompletableFuture<LoginResult> future = logins.computeIfAbsent(player, ignored -> {
            try {
                return CompletableFuture.supplyAsync(() -> process(player), executor).exceptionally(exception -> {
                    logger.error("玩家 {} 登录路由处理失败", player.getUsername(), exception);
                    return new LoginResult(LoginState.REJECTED, "登录路由处理失败，请稍后重试");
                });
            } catch (RejectedExecutionException exception) {
                logger.warn("登录路由队列已满或正在关闭，玩家 {} 请稍后重试", player.getUsername());
                return CompletableFuture.completedFuture(new LoginResult(LoginState.REJECTED, "服务器繁忙，请稍后重试"));
            }
        });
        future.whenComplete((result, exception) -> logins.remove(player, future));
        return future;
    }

    private LoginResult process(Player player) {
        if (!player.isActive() || connections.isFloodgatePlayer(player.getUniqueId())) {
            return LoginResult.completed();
        }
        connections.initializePlayer(player);
        if (!player.isActive()) {
            return LoginResult.completed();
        }
        TransferRule.PlayerContext context = connections.createPlayerContext(player);
        if (config.isRulesEnabled()) {
            for (TransferRule rule : config.getTransferRules()) {
                if (!rule.matches(context)) {
                    continue;
                }
                String action = rule.executeAction();
                if ("REJECT".equals(action)) {
                    return new LoginResult(LoginState.REJECTED, rule.getRejectReason());
                }
                if (connections.canAutoTransfer(player)) {
                    return transfer(player, action);
                }
                return LoginResult.completed();
            }
        }
        if (connections.shouldAutoTransferToHistory(player)) {
            String route = connections.getHistoryRoute(player.getUniqueId());
            if (!config.getTransferServers().containsKey(route) && config.isTransferTimeoutProtectionEnabled()) {
                route = config.getFallbackServer();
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
        CompletableFuture<LoginResult> future = logins.remove(player);
        if (future != null) {
            future.cancel(false);
        }
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        logins.values().forEach(future -> future.cancel(false));
        logins.clear();
    }
}
