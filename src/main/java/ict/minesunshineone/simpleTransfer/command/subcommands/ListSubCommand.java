package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 线路列表子命令：简约单行列表，不显示人数，点击任意线路直接切换
 */
public class ListSubCommand extends AbstractSubCommand {

    public ListSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    public ListSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager, ProxyServer server) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "list";
    }

    @Override
    public String getDescription() {
        return "查看所有可用线路";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        boolean admin = isAdmin(source);
        boolean interactive = isInteractive(source);
        Map<String, ServerInfo> allServers = getServers();

        // 使用 LinkedHashMap 严格保留 config.conf 中的顺序
        Map<String, ServerInfo> visibleServers = new LinkedHashMap<>();
        allServers.forEach((key, info) -> {
            if (canUseRoute(source, info)) {
                visibleServers.put(key, info);
            }
        });

        String currentRoute = null;
        String headerSub = visibleServers.size() + " 条";
        if (source instanceof Player player) {
            currentRoute = resolveCurrentRoute(player);
            ServerInfo currentInfo = currentRoute != null ? allServers.get(currentRoute) : null;
            String currentDisplay = currentInfo != null ? currentInfo.getDisplayName() : "默认入口";
            headerSub = "当前: " + currentDisplay + " / " + Messages.formatPing(player.getPing());
        }

        sendHeader(source, "可用线路", headerSub);

        if (allServers.isEmpty()) {
            sendError(source, "当前未配置任何可用线路");
            return;
        }
        if (visibleServers.isEmpty()) {
            sendWarn(source, "您当前没有权限访问任何优化线路");
            return;
        }

        String fallbackRoute = configManager.isTransferTimeoutProtectionEnabled()
                ? configManager.getFallbackServer()
                : null;

        for (Map.Entry<String, ServerInfo> entry : visibleServers.entrySet()) {
            String route = entry.getKey();
            ServerInfo info = entry.getValue();
            source.sendMessage(buildRouteLine(route, info, route.equals(currentRoute),
                    route.equals(fallbackRoute), admin, interactive));
        }

        List<Component> actions = new ArrayList<>();
        actions.add(Messages.pill("刷新", "/st list", "刷新线路列表", Messages.TEXT_SECONDARY));
        actions.add(Messages.pill("延迟", "/st ping", "查看实时延迟与统计", Messages.TEXT_SECONDARY));
        if (admin) {
            actions.add(Messages.pill("总览", "/st status", "查看插件运行总览", Messages.TEXT_SECONDARY));
            actions.add(Messages.pill("规则", "/st rules", "查看路由规则", Messages.TEXT_SECONDARY));
        }

        Messages.sendActionBar(source, actions,
                admin ? "切线: /st transfer <玩家> <线路> | 诊断: /st check <玩家>"
                        : "点击线路或输入 /st switch <线路> 切换");
    }

    private Component buildRouteLine(String route, ServerInfo info, boolean isCurrent, boolean isFallback,
                                     boolean admin, boolean interactive) {
        String displayName = info.getDisplayName() != null ? info.getDisplayName() : route;
        String description = info.getDescription() != null ? info.getDescription() : "";

        TextComponent.Builder row = Component.text()
                .append(Component.text(displayName, isCurrent ? Messages.SUCCESS : Messages.TEXT_PRIMARY))
                .append(Component.text(" (/" + route + ")", isCurrent ? Messages.MUTED : Messages.ACCENT));

        if (!description.isBlank() && !description.equals(displayName)) {
            row.append(Component.text(" - " + description, Messages.TEXT_SECONDARY));
        }
        if (isCurrent) {
            row.append(Component.text(" [当前]", Messages.SUCCESS));
        }

        if (!interactive) {
            if (admin && isFallback) {
                row.append(Component.text(" [兜底]", Messages.MUTED));
            }
            row.append(Component.text("  " + info.getHost() + ":" + info.getPort(), Messages.MUTED));
            if (info.requiresPermission()) {
                row.append(Component.text(" [" + info.getPermission() + "]", Messages.MUTED));
            }
            return row.build();
        }

        List<Component> hoverLines = new ArrayList<>();
        hoverLines.add(Component.text(displayName + " (/" + route + ")", Messages.TEXT_PRIMARY, TextDecoration.BOLD));
        if (!description.isBlank() && !description.equals(displayName)) {
            hoverLines.add(Component.text(description, Messages.TEXT_SECONDARY));
        }
        if (admin) {
            hoverLines.add(Component.text("地址: " + info.getHost() + ":" + info.getPort(), Messages.MUTED));
            if (info.requiresPermission()) {
                hoverLines.add(Component.text("权限: " + info.getPermission(), Messages.MUTED));
            }
            if (isFallback) {
                hoverLines.add(Component.text("角色: 兜底安全线路", Messages.WARNING));
            }
        }
        hoverLines.add(isCurrent
                ? Component.text("当前已连接此线路", Messages.SUCCESS)
                : Component.text("点击切换: /st switch " + route, Messages.ACCENT));

        Component result = row.build().hoverEvent(HoverEvent.showText(Messages.tooltip(hoverLines)));
        if (!isCurrent) {
            result = result.clickEvent(ClickEvent.runCommand("/st switch " + route));
        }
        return result;
    }
}
