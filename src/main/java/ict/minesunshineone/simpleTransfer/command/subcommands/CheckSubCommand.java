package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;

import java.util.List;

public final class CheckSubCommand extends AbstractSubCommand {
    private final ProxyServer proxy;

    public CheckSubCommand(ConfigManager config, PlayerConnectionManager connections, ProxyServer proxy) {
        super(config, connections);
        this.proxy = proxy;
    }

    @Override
    public String getName() { return "check"; }
    @Override
    public String getDescription() { return "预览玩家登录路由，不执行转移"; }
    @Override
    public String getUsage() { return "/st check [玩家]"; }
    @Override
    public boolean isAdminOnly() { return true; }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (args.length != 1 || !isAdmin(source)) {
            return List.of();
        }
        return proxy.getAllPlayers().stream().map(Player::getUsername)
                .filter(name -> name.regionMatches(true, 0, args[0], 0, args[0].length())).sorted().toList();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!hasPermission(source)) {
            sendError(source, "您没有权限执行此命令");
            return;
        }
        if (args.length > 1) {
            sendError(source, getUsage());
            return;
        }
        Player target = args.length == 0 ? (source instanceof Player player ? player : null)
                : proxy.getPlayer(args[0]).orElse(null);
        if (target == null) {
            sendError(source, "请指定一位在线玩家: " + getUsage());
            return;
        }
        sendKeyValue(source, "玩家: ", target.getUsername(), COLOR_INFO);
        sendKeyValue(source, "连接意图: ", target.getHandshakeIntent().name(), COLOR_INFO);
        sendKeyValue(source, "客户端支持转移: ", String.valueOf(connectionManager.isPlayerVersionSupported(target)), COLOR_INFO);
        sendKeyValue(source, "当前线路: ", String.valueOf(connectionManager.findConnectedRoute(target)), COLOR_INFO);
        TransferRule.PlayerContext context = connectionManager.createPlayerContext(target);
        if (configManager.isRulesEnabled() && !connectionManager.isFloodgatePlayer(target.getUniqueId())) {
            for (TransferRule rule : configManager.getTransferRules()) {
                if (rule.matches(context)) {
                    sendKeyValue(source, "首个匹配规则: ", rule.getName(), COLOR_WARNING);
                    String action = rule.executeAction();
                    sendKeyValue(source, "动作: ", action == null ? "skip" : action, COLOR_INFO);
                    if (action != null && !"REJECT".equals(action)) {
                        showTransferCheck(source, target, action);
                    }
                    return;
                }
            }
        }
        String route = connectionManager.getHistoryRoute(target.getUniqueId());
        if (route != null && !configManager.getTransferServers().containsKey(route)
                && configManager.isTransferTimeoutProtectionEnabled()) {
            route = configManager.getFallbackServer();
        }
        sendKeyValue(source, "历史线路候选: ", route == null ? "无" : route, COLOR_INFO);
        if (route != null) {
            showTransferCheck(source, target, route);
        }
    }

    private void showTransferCheck(CommandSource source, Player player, String route) {
        sendKeyValue(source, "自动转移校验: ", connectionManager.inspectTransfer(player, route, true).name(), COLOR_WARNING);
        sendPrefixed(source, "SUBMITTED 表示预检通过；诊断不会发送 Transfer 或写入线路记录", COLOR_INFO);
    }
}
