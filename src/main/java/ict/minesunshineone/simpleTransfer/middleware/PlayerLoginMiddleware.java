package ict.minesunshineone.simpleTransfer.middleware;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * 玩家登录中间层
 * 负责统一处理玩家登录流程，防止重复触发规则，避免死锁
 */
public class PlayerLoginMiddleware {

    private final Logger logger;
    private final ConfigManager configManager;
    private final PlayerConnectionManager connectionManager;

    // 玩家登录状态跟踪
    private final Map<UUID, LoginState> playerStates = new ConcurrentHashMap<>();

    // 玩家登录处理的Future（用于避免重复处理）
    private final Map<UUID, CompletableFuture<LoginResult>> loginFutures = new ConcurrentHashMap<>();

    // 用于执行异步任务的线程池
    private final ExecutorService executorService = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "LoginMiddleware-Async");
        thread.setDaemon(true);
        return thread;
    });

    public PlayerLoginMiddleware(Logger logger, ConfigManager configManager,
            PlayerConnectionManager connectionManager) {
        this.logger = logger;
        this.configManager = configManager;
        this.connectionManager = connectionManager;
    }

    /**
     * 登录状态枚举
     */
    public enum LoginState {
        INITIALIZING, // 初始化
        HOSTNAME_CHECK, // hostname预检查
        IP_DETECTION, // IP检测中
        RULE_EVALUATION, // 规则评估中
        AUTO_TRANSFER_CHECK, // 历史线路检查
        TRANSFER_PREPARED, // 准备转移
        TRANSFERRING, // 转移中（关键状态，不能持有锁）
        COMPLETED, // 完成
        REJECTED // 拒绝
    }

    /**
     * 登录结果
     */
    public static class LoginResult {
        private final LoginState finalState;
        private final String targetRoute;
        private final String rejectReason;

        private LoginResult(LoginState finalState, String targetRoute, String rejectReason) {
            this.finalState = finalState;
            this.targetRoute = targetRoute;
            this.rejectReason = rejectReason;
        }

        public static LoginResult completed() {
            return new LoginResult(LoginState.COMPLETED, null, null);
        }

        public static LoginResult rejected(String reason) {
            return new LoginResult(LoginState.REJECTED, null, reason);
        }

        public static LoginResult transfer(String routeName) {
            return new LoginResult(LoginState.TRANSFER_PREPARED, routeName, null);
        }

        public boolean hasAction() {
            return targetRoute != null || rejectReason != null;
        }

        public LoginState getFinalState() {
            return finalState;
        }

        public String getTargetRoute() {
            return targetRoute;
        }

        public String getRejectReason() {
            return rejectReason;
        }
    }

    /**
     * 处理玩家登录
     * 这是唯一的入口点，协调整个登录流程
     */
    public CompletableFuture<LoginResult> processPlayerLogin(Player player) {
        UUID uuid = player.getUniqueId();

        // 检查是否已经在处理中（避免重复触发）
        CompletableFuture<LoginResult> existingFuture = loginFutures.get(uuid);
        if (existingFuture != null) {
            logDebug("玩家 {} 已在登录处理中，等待现有流程完成", player.getUsername());
            return existingFuture;
        }

        // 创建新的登录处理Future
        CompletableFuture<LoginResult> loginFuture = CompletableFuture.supplyAsync(() -> {
            try {
                return processLoginInternal(player);
            } catch (Exception e) {
                logger.error("处理玩家 {} 登录时发生异常", player.getUsername(), e);
                return LoginResult.completed(); // 出错时允许登录
            } finally {
                // 清理状态（TRANSFERRING和COMPLETED状态除外，它们由事件处理）
                LoginState currentState = playerStates.get(uuid);
                if (currentState != LoginState.TRANSFERRING) {
                    playerStates.remove(uuid);
                    loginFutures.remove(uuid);
                }
            }
        }, executorService);

        loginFutures.put(uuid, loginFuture);
        return loginFuture;
    }

    /**
     * 内部登录处理逻辑
     */
    private LoginResult processLoginInternal(Player player) {
        UUID uuid = player.getUniqueId();

        // 1. 初始化
        playerStates.put(uuid, LoginState.INITIALIZING);
        connectionManager.initializePlayer(player);

        // 2. hostname预检查
        playerStates.put(uuid, LoginState.HOSTNAME_CHECK);
        LoginResult hostnameResult = checkHostnameRules(player);
        if (hostnameResult.hasAction()) {
            playerStates.put(uuid, LoginState.REJECTED);
            return hostnameResult;
        }

        // 3. IP检测（等待异步完成）
        playerStates.put(uuid, LoginState.IP_DETECTION);
        waitForIPDetection(player);

        // 4. 规则评估（优先级高）
        playerStates.put(uuid, LoginState.RULE_EVALUATION);
        LoginResult ruleResult = evaluateRules(player);
        if (ruleResult.hasAction()) {
            if (ruleResult.getFinalState() == LoginState.REJECTED) {
                playerStates.put(uuid, LoginState.REJECTED);
                return ruleResult;
            }
            // 规则分配了线路
            playerStates.put(uuid, LoginState.TRANSFER_PREPARED);
            return executeTransfer(player, ruleResult.getTargetRoute(), "规则分配");
        }

        // 5. 检查历史线路（兜底方案）
        playerStates.put(uuid, LoginState.AUTO_TRANSFER_CHECK);
        if (connectionManager.shouldAutoTransferToHistory(player)) {
            String historyRoute = connectionManager.getHistoryRoute(uuid);
            if (historyRoute != null) {
                // 验证历史线路是否仍然存在
                if (configManager.getTransferServers().containsKey(historyRoute)) {
                    playerStates.put(uuid, LoginState.TRANSFER_PREPARED);
                    return executeTransfer(player, historyRoute, "历史线路");
                } else {
                    // 历史线路不存在（可能是线路名称被修改了）
                    String fallback = configManager.getFallbackServer();
                    if (configManager.isTransferTimeoutProtectionEnabled() && fallback != null
                            && configManager.getTransferServers().containsKey(fallback)) {
                        logger.warn("玩家 {} 的历史线路 {} 已不存在，使用备用线路 {}",
                                player.getUsername(), historyRoute, fallback);
                        playerStates.put(uuid, LoginState.TRANSFER_PREPARED);
                        return executeTransfer(player, fallback, "历史线路(备用)");
                    } else {
                        logger.warn("玩家 {} 的历史线路 {} 已不存在，需手动选择线路",
                                player.getUsername(), historyRoute);
                    }
                }
            }
        }

        // 6. 无规则匹配，无历史线路，直接完成
        playerStates.put(uuid, LoginState.COMPLETED);
        return LoginResult.completed();
    }

    /**
     * 检查hostname规则
     * 只检查只包含hostname条件的规则
     */
    private LoginResult checkHostnameRules(Player player) {
        if (!configManager.isRulesEnabled()) {
            return LoginResult.completed();
        }

        String hostname = player.getVirtualHost()
                .map(address -> address.getHostString())
                .orElse("unknown");

        int port = player.getVirtualHost()
                .map(address -> address.getPort())
                .orElse(25565);

        List<TransferRule> rules = configManager.getTransferRules();
        for (TransferRule rule : rules) {
            // 只处理hostname规则（只包含hostname条件的规则）
            if (!isHostnameOnlyRule(rule)) {
                continue;
            }

            // 创建简单的context（不需要IP信息）
            TransferRule.PlayerContext context = new TransferRule.PlayerContext(
                    null, null, null, false, player.getUniqueId(), hostname, port);

            if (rule.matches(context)) {
                String action = rule.executeAction();
                if ("REJECT".equals(action)) {
                    String reason = rule.getRejectReason();
                    logger.info("玩家 {} 匹配hostname规则 [{}]，拒绝连接: {}",
                            player.getUsername(), rule.getName(), reason);
                    return LoginResult.rejected(reason);
                }
                // hostname规则只能reject，不能transfer
                logDebug("玩家 {} 匹配hostname规则 [{}]，但非reject动作，跳过",
                        player.getUsername(), rule.getName());
            }
        }

        return LoginResult.completed();
    }

    /**
     * 判断规则是否只包含hostname条件
     */
    private boolean isHostnameOnlyRule(TransferRule rule) {
        Map<String, Object> conditions = rule.getConditions();
        return conditions.size() == 1 && conditions.containsKey("hostname");
    }

    /**
     * 等待IP检测完成
     */
    private void waitForIPDetection(Player player) {
        // IP检测在initializePlayer中已经启动（异步）
        // 这里等待IP信息就绪（最多等待3秒）
        UUID uuid = player.getUniqueId();
        int maxWait = 30; // 最多等待3秒（30 * 100ms）
        int waited = 0;

        while (waited < maxWait) {
            if (connectionManager.isIPInfoReady(uuid)) {
                logDebug("玩家 {} IP检测完成", player.getUsername());
                return;
            }
            try {
                Thread.sleep(100);
                waited++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.warn("等待玩家 {} IP检测时被中断", player.getUsername());
                return;
            }
        }

        logger.warn("玩家 {} IP检测超时（3秒），继续处理", player.getUsername());
    }

    /**
     * 评估规则
     */
    private LoginResult evaluateRules(Player player) {
        if (!configManager.isRulesEnabled()) {
            return LoginResult.completed();
        }

        TransferRule.PlayerContext context = connectionManager.createPlayerContext(player);

        if (context == null) {
            logDebug("玩家 {} 上下文信息未就绪，跳过规则评估", player.getUsername());
            return LoginResult.completed();
        }

        List<TransferRule> rules = configManager.getTransferRules();
        for (TransferRule rule : rules) {
            // 跳过hostname规则（已经在预检查阶段处理）
            if (isHostnameOnlyRule(rule)) {
                continue;
            }

            if (rule.matches(context)) {
                String action = rule.executeAction();

                if (action == null) {
                    logDebug("玩家 {} 匹配规则 [{}]，执行skip动作", player.getUsername(), rule.getName());
                    return LoginResult.completed();
                }

                if ("REJECT".equals(action)) {
                    String reason = rule.getRejectReason();
                    logger.info("玩家 {} 匹配规则 [{}]，拒绝连接: {}",
                            player.getUsername(), rule.getName(), reason);
                    return LoginResult.rejected(reason);
                }

                // transfer动作
                String targetRoute = action;
                if (!configManager.getTransferServers().containsKey(action)) {
                    // 线路不存在时，使用 fallback_server 作为备用
                    String fallback = configManager.getFallbackServer();
                    if (configManager.isTransferTimeoutProtectionEnabled() && fallback != null
                            && configManager.getTransferServers().containsKey(fallback)) {
                        logger.warn("规则 [{}] 指定的线路 {} 不存在，使用备用线路 {} (玩家: {})",
                                rule.getName(), action, fallback, player.getUsername());
                        targetRoute = fallback;
                    } else {
                        logger.warn("规则 [{}] 指定的线路 {} 不存在，备用线路也不可用，跳过此规则 (玩家: {})",
                                rule.getName(), action, player.getUsername());
                        continue;
                    }
                }

                logger.info("玩家 {} 匹配规则 [{}]，分配线路: {}",
                        player.getUsername(), rule.getName(), targetRoute);

                // 记录线路
                connectionManager.recordRoute(player, targetRoute);

                return LoginResult.transfer(targetRoute);
            }
        }

        return LoginResult.completed();
    }

    /**
     * 执行转移
     * 
     * 关键设计：
     * 1. 不在此方法中持有锁，因为transferToHost会触发disconnect事件
     * 2. 在调用transferToHost之前，先标记状态为TRANSFERRING
     * 3. transferToHost是异步的，会断开当前连接并重连到新IP
     * 4. 转移完成由ServerConnectedEvent处理，将状态改为COMPLETED
     */
    private LoginResult executeTransfer(Player player, String routeName, String source) {
        UUID uuid = player.getUniqueId();

        if (!player.isActive()) {
            logger.warn("玩家 {} 已离线，取消转移", player.getUsername());
            return LoginResult.completed();
        }

        // 检查是否正在转移中（防止重复触发）
        if (connectionManager.isTransferInProgress(uuid)) {
            logDebug("玩家 {} 正在转移中，跳过重复转移请求", player.getUsername());
            return LoginResult.completed();
        }

        ServerInfo serverInfo = configManager.getTransferServers().get(routeName);
        String actualRouteName = routeName;

        // 线路不存在时，尝试使用 fallback_server
        if (serverInfo == null) {
            String fallback = configManager.getFallbackServer();
            if (configManager.isTransferTimeoutProtectionEnabled() && fallback != null) {
                serverInfo = configManager.getTransferServers().get(fallback);
                if (serverInfo != null) {
                    logger.warn("线路 {} 不存在，使用备用线路 {} (来源: {})",
                            routeName, fallback, source);
                    actualRouteName = fallback;
                }
            }

            if (serverInfo == null) {
                logger.warn("线路 {} 不存在且无可用备用线路，取消转移", routeName);
                return LoginResult.completed();
            }
        }

        // 标记为转移中
        if (!connectionManager.markTransferInProgress(uuid)) {
            logDebug("玩家 {} 正在转移中，跳过重复转移请求", player.getUsername());
            return LoginResult.completed();
        }

        try {
            // 关键：在调用transferToHost之前，标记状态为TRANSFERRING
            // 这样即使disconnect事件触发，也不会清理状态
            playerStates.put(uuid, LoginState.TRANSFERRING);

            // ====== 重要：记录转移时间，防止重连后再次自动转移 ======
            // 当玩家通过 transferToHost 转移后，会触发 disconnect 和重连
            // 重连时会再次触发 PostLoginEvent，如果不记录冷却时间，
            // shouldAutoTransferToHistory() 会再次返回 true，导致循环转移
            connectionManager.markManualTransferThisSession(uuid);
            logDebug("已记录玩家 {} 的转移冷却时间，防止重连后循环转移", player.getUsername());
            // ========================================================

            logDebug("准备转移玩家 {} 到线路 {} (来源: {})", player.getUsername(), actualRouteName, source);

            // 执行转移（这会触发disconnect和reconnect）
            java.net.InetSocketAddress targetAddress = new java.net.InetSocketAddress(
                    serverInfo.getHost(), serverInfo.getPort());

            // 检查是否已经在目标地址（防止重复转移）
            String currentHost = player.getVirtualHost().map(java.net.InetSocketAddress::getHostString).orElse("");
            int currentPort = player.getVirtualHost().map(java.net.InetSocketAddress::getPort).orElse(-1);

            if (serverInfo.getHost().equalsIgnoreCase(currentHost) && serverInfo.getPort() == currentPort) {
                logger.info("玩家 {} 已经连接到线路 {} ({}:{}), 跳过转移",
                        player.getUsername(), actualRouteName, currentHost, currentPort);

                // 玩家已经在目标线路，直接标记为完成
                return LoginResult.completed();
            }

            if (targetAddress.isUnresolved()) {
                logger.error("转移到线路 {} 失败: DNS解析失败 (主机: {})", actualRouteName, serverInfo.getHost());
                playerStates.put(uuid, LoginState.COMPLETED);
                return LoginResult.completed();
            }

            // 调用Velocity的transferToHost（异步，会断开并重连）
            player.transferToHost(targetAddress);

            String location = connectionManager.getPlayerLocation(uuid);
            if (location != null) {
                logger.info("{} [{}] 转移到线路 [{}] (来源: {})",
                        player.getUsername(), location, serverInfo.getDescription(), source);
            } else {
                logger.info("{} 转移到线路 [{}] (来源: {})",
                        player.getUsername(), serverInfo.getDescription(), source);
            }

            // 返回transfer结果（状态会在ServerConnectedEvent中更新为COMPLETED）
            return LoginResult.transfer(actualRouteName);

        } catch (IllegalArgumentException e) {
            logger.error("玩家 {} 转移失败 (版本不支持): {}", player.getUsername(), e.getMessage());
            playerStates.put(uuid, LoginState.COMPLETED);
            connectionManager.clearTransferInProgress(uuid);
            return LoginResult.completed();
        } catch (Exception e) {
            logger.error("转移玩家 {} 失败: {}", player.getUsername(), e.getMessage(), e);
            playerStates.put(uuid, LoginState.COMPLETED);
            connectionManager.clearTransferInProgress(uuid);
            return LoginResult.completed();
        }
    }

    /**
     * 当玩家成功连接到服务器时调用（由ServerConnectedEvent触发）
     * 用于完成TRANSFERRING状态
     * 
     * @return true 如果刚刚完成了转移流程（状态从TRANSFERRING变为COMPLETED）
     */
    public boolean onServerConnected(UUID uuid) {
        LoginState state = playerStates.get(uuid);
        if (state == LoginState.TRANSFERRING) {
            // 转移完成
            playerStates.put(uuid, LoginState.COMPLETED);
            // 清理Future
            loginFutures.remove(uuid);
            return true;
        }
        return false;
    }

    /**
     * 手动清理玩家状态
     */
    public void removePlayerState(UUID uuid) {
        playerStates.remove(uuid);
    }

    /**
     * 玩家断开连接时调用
     */
    public void onPlayerDisconnect(UUID uuid) {
        // 清理状态（除非正在转移中）
        LoginState state = playerStates.get(uuid);
        if (state != LoginState.TRANSFERRING) {
            playerStates.remove(uuid);
            loginFutures.remove(uuid);
        }
        // 如果正在TRANSFERRING状态，保留状态，等待ServerConnectedEvent
    }

    /**
     * 获取玩家当前登录状态
     */
    public LoginState getPlayerState(UUID uuid) {
        return playerStates.get(uuid);
    }

    /**
     * DEBUG日志
     */
    private void logDebug(String format, Object... args) {
        if (configManager.isDebugMode()) {
            logger.debug(format, args);
        }
    }

    /**
     * 关闭中间层
     */
    public void shutdown() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException e) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
