package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.Scheduler;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * 子命令基类
 * 提供统一视觉组件、权限校验、补全过滤与异步调度工具方法
 */
public abstract class AbstractSubCommand implements SubCommand {

    protected final ConfigManager configManager;
    protected final PlayerConnectionManager connectionManager;

    // 统一色板常量（保留旧字段名以保证完全向后兼容）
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

    protected void sendHeader(CommandSource source, String title) {
        source.sendMessage(Messages.header(title));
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

    protected void sendPrefixed(CommandSource source, String text, TextColor color) {
        source.sendMessage(Messages.line(Component.text(text, color != null ? color : Messages.TEXT_PRIMARY)));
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

    protected void sendTitle(CommandSource source, String title) {
        source.sendMessage(Messages.header(title));
    }

    /**
     * 获取延迟颜色（保留向后兼容返回类型）
     */
    protected NamedTextColor getPingColor(long ping) {
        if (ping < 0) {
            return NamedTextColor.GRAY;
        }
        if (ping < 50) {
            return NamedTextColor.GREEN;
        } else if (ping < 120) {
            return NamedTextColor.YELLOW;
        } else {
            return NamedTextColor.RED;
        }
    }

    // ========== 补全与查询工具 ==========

    protected List<String> suggestPlayers(ProxyServer server, String rawPrefix) {
        if (server == null) {
            return List.of();
        }
        Collection<Player> players = server.getAllPlayers();
        if (players == null || players.isEmpty()) {
            return List.of();
        }
        String prefix = rawPrefix == null ? "" : rawPrefix.toLowerCase(Locale.ROOT);
        return players.stream()
                .map(Player::getUsername)
                .filter(name -> name != null && name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    protected List<String> suggestRoutes(String rawPrefix) {
        var servers = configManager.getTransferServers();
        if (servers == null || servers.isEmpty()) {
            return List.of();
        }
        String prefix = rawPrefix == null ? "" : rawPrefix.toLowerCase(Locale.ROOT);
        return servers.keySet().stream()
                .filter(route -> route != null && route.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    protected List<String> suggestOptions(List<String> options, String rawPrefix) {
        String prefix = rawPrefix == null ? "" : rawPrefix.toLowerCase(Locale.ROOT);
        return options.stream()
                .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
    }

    protected int countPlayersOnRoute(ProxyServer server, String routeName) {
        if (server == null || routeName == null) {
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

    // ========== 异步调度工具（避免阻塞命令线程，同时兼容无 Scheduler 的单元测试） ==========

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
        if (source == null || message == null) {
            return;
        }
        runAsync(server, plugin, () -> source.sendMessage(message));
    }

    // ========== 权限检查 ==========

    protected boolean isAdmin(CommandSource source) {
        return source != null && source.hasPermission("simpletransfer.admin");
    }

    @Override
    public boolean hasPermission(CommandSource source) {
        if (source == null) {
            return false;
        }
        if (isAdminOnly()) {
            return isAdmin(source);
        }
        return true;
    }
}
