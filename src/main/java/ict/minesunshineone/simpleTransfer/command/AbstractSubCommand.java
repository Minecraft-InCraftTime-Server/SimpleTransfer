package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.Scheduler;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 子命令基类
 * 提供统一视觉组件、权限过滤、补全、玩家查找与异步调度工具
 */
public abstract class AbstractSubCommand implements SubCommand {

    protected final ConfigManager configManager;
    protected final PlayerConnectionManager connectionManager;

    protected static final TextColor COLOR_PRIMARY = Messages.ACCENT;
    protected static final TextColor COLOR_SUCCESS = Messages.SUCCESS;
    protected static final TextColor COLOR_WARNING = Messages.WARNING;
    protected static final TextColor COLOR_ERROR = Messages.DANGER;
    protected static final TextColor COLOR_INFO = Messages.INFO;
    protected static final TextColor COLOR_MUTED = Messages.MUTED;
    protected static final TextColor COLOR_TITLE = Messages.TEXT_PRIMARY;

    protected AbstractSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        this.configManager = configManager;
        this.connectionManager = connectionManager;
    }

    // ========== 统一消息与布局工具 ==========

    protected boolean isInteractive(CommandSource source) {
        return Messages.isInteractive(source);
    }

    protected void sendHeader(CommandSource source, String title, String subtitle) {
        source.sendMessage(Messages.header(title, subtitle));
    }

    protected void sendDivider(CommandSource source) {
        source.sendMessage(Messages.divider());
    }

    protected void sendSection(CommandSource source, String title) {
        source.sendMessage(Messages.section(title));
    }

    protected void sendSection(CommandSource source, String title, String meta) {
        source.sendMessage(Messages.section(title, meta));
    }

    protected void sendKeyValue(CommandSource source, String key, String value, TextColor valueColor) {
        source.sendMessage(Messages.kv(key, value, valueColor));
    }

    protected void sendKeyValue(CommandSource source, String key, Component value) {
        source.sendMessage(Messages.kv(key, value));
    }

    protected void sendError(CommandSource source, String message) {
        source.sendMessage(Messages.errorLine(message));
    }

    protected void sendWarn(CommandSource source, String message) {
        source.sendMessage(Messages.warnLine(message));
    }

    protected void sendSuccess(CommandSource source, String message) {
        source.sendMessage(Messages.successLine(message));
    }

    protected void sendInfo(CommandSource source, String message) {
        source.sendMessage(Messages.infoLine(message));
    }

    protected void sendNoPermission(CommandSource source) {
        String node = getPermissionNode();
        Component msg = Messages.errorLine("您没有权限执行此命令");
        if (node != null && isInteractive(source)) {
            msg = msg.hoverEvent(HoverEvent.showText(Messages.tooltip(
                    Component.text("缺少权限节点", Messages.DANGER),
                    Component.text(node, Messages.INFO))));
        }
        source.sendMessage(msg);
    }

    protected void sendEmpty(CommandSource source) {
        source.sendMessage(Component.empty());
    }

    protected NamedTextColor getPingColor(long ping) {
        if (ping < 0) {
            return NamedTextColor.GRAY;
        }
        return ping < 50 ? NamedTextColor.GREEN : ping < 120 ? NamedTextColor.YELLOW : NamedTextColor.RED;
    }

    // ========== 配置、玩家与补全工具 ==========

    protected Map<String, ServerInfo> getServers() {
        Map<String, ServerInfo> servers = configManager.getTransferServers();
        return servers != null ? servers : Map.of();
    }

    protected List<TransferRule> getRules() {
        List<TransferRule> rules = configManager.getTransferRules();
        return rules != null ? rules : List.of();
    }

    protected boolean canUseRoute(CommandSource source, ServerInfo info) {
        return info != null && (!info.requiresPermission() || source.hasPermission(info.getPermission()));
    }

    protected String resolveCurrentRoute(Player player) {
        String route = connectionManager.getCurrentRoute(player.getUniqueId());
        return route != null ? route : connectionManager.findConnectedRoute(player);
    }

    protected Player findOnlinePlayer(ProxyServer server, String input) {
        if (server == null || input == null || input.isBlank()) {
            return null;
        }
        UUID uuid = tryParseUuid(input);
        return uuid != null ? server.getPlayer(uuid).orElse(null) : server.getPlayer(input).orElse(null);
    }

    protected UUID tryParseUuid(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(input);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    protected List<String> suggestPlayers(ProxyServer server, String rawPrefix) {
        if (server == null) {
            return List.of();
        }
        Collection<Player> players = server.getAllPlayers();
        if (players == null || players.isEmpty()) {
            return List.of();
        }
        String prefix = rawPrefix.toLowerCase(Locale.ROOT);
        return players.stream()
                .map(Player::getUsername)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    protected List<String> suggestRoutes(String rawPrefix) {
        String prefix = rawPrefix.toLowerCase(Locale.ROOT);
        return getServers().keySet().stream()
                .filter(route -> route.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    protected List<String> suggestPermittedRoutes(CommandSource source, String rawPrefix) {
        String prefix = rawPrefix.toLowerCase(Locale.ROOT);
        return getServers().entrySet().stream()
                .filter(entry -> canUseRoute(source, entry.getValue()))
                .map(Map.Entry::getKey)
                .filter(route -> route.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    protected List<String> suggestOptions(List<String> options, String rawPrefix) {
        String prefix = rawPrefix.toLowerCase(Locale.ROOT);
        return options.stream()
                .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
    }

    protected int countPlayersOnRoute(ProxyServer server, String routeName) {
        if (server == null) {
            return 0;
        }
        Collection<Player> players = server.getAllPlayers();
        if (players == null || players.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Player player : players) {
            if (routeName.equals(connectionManager.findConnectedRoute(player))) {
                count++;
            }
        }
        return count;
    }

    // ========== 异步调度工具（避免阻塞命令线程，并兼容无 Scheduler 的测试环境） ==========

    protected void runAsync(ProxyServer server, Object plugin, Runnable task) {
        if (server != null && plugin != null) {
            Scheduler scheduler = server.getScheduler();
            if (scheduler != null) {
                Scheduler.TaskBuilder builder = scheduler.buildTask(plugin, task);
                if (builder != null) {
                    builder.schedule();
                    return;
                }
            }
        }
        task.run();
    }

    protected void sendAsync(ProxyServer server, Object plugin, CommandSource source, Component message) {
        runAsync(server, plugin, () -> source.sendMessage(message));
    }

    // ========== 权限检查 ==========

    protected boolean isAdmin(CommandSource source) {
        return source.hasPermission("simpletransfer.admin");
    }

    @Override
    public boolean hasPermission(CommandSource source) {
        return !isAdminOnly() || isAdmin(source);
    }
}
