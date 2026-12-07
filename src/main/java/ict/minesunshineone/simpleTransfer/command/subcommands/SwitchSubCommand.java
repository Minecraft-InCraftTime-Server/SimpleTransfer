package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 玩家游戏内线路切换子命令（/st switch <线路>，别名 go / to）
 */
public final class SwitchSubCommand extends AbstractSubCommand {

    public SwitchSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "switch";
    }

    @Override
    public List<String> getAliases() {
        return List.of("go", "to");
    }

    @Override
    public String getDescription() {
        return "游戏内切换至指定优化线路";
    }

    @Override
    public String getUsage() {
        return "/st switch <线路>";
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (args.length <= 1) {
            return suggestPermittedRoutes(source, args.length == 1 ? args[0] : "");
        }
        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) {
            sendError(source, "此命令仅支持玩家在游戏内执行");
            source.sendMessage(Component.text("管理员请使用: ", Messages.MUTED)
                    .append(Component.text("/st transfer <玩家> <线路>", Messages.ACCENT)));
            return;
        }

        if (args.length > 1) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st switch ");
            return;
        }

        if (args.length == 0) {
            sendRoutePicker(player, "选择线路");
            return;
        }

        String routeName = args[0].toLowerCase(Locale.ROOT);
        Map<String, ServerInfo> servers = getServers();
        if (!servers.containsKey(routeName)) {
            sendError(player, "线路 \"" + args[0] + "\" 不存在");
            sendRoutePicker(player, null);
            return;
        }

        TransferService.Result result = connectionManager.transfer(player, routeName, false);
        Messages.sendPlayerSwitchFeedback(player, routeName, result);
    }

    private void sendRoutePicker(Player player, String heading) {
        String currentRoute = resolveCurrentRoute(player);
        Map<String, ServerInfo> servers = getServers();

        if (heading != null) {
            sendHeader(player, heading, "点击直接切换");
        }

        int shown = 0;
        for (Map.Entry<String, ServerInfo> entry : servers.entrySet()) {
            String key = entry.getKey();
            ServerInfo info = entry.getValue();
            if (!canUseRoute(player, info) || key.equals(currentRoute)) {
                continue;
            }
            if (shown >= 6) {
                break;
            }
            String desc = info.getDescription() != null ? info.getDescription() : "";
            Component line = Component.text(info.getDisplayName(), Messages.TEXT_PRIMARY)
                    .append(Component.text(" (/" + key + ")", Messages.ACCENT));
            if (!desc.isBlank() && !desc.equals(info.getDisplayName())) {
                line = line.append(Component.text(" - " + desc, Messages.TEXT_SECONDARY));
            }
            line = line.clickEvent(ClickEvent.runCommand("/st switch " + key))
                    .hoverEvent(HoverEvent.showText(Messages.tooltip(
                            Component.text(info.getDisplayName() + " (/" + key + ")", Messages.TEXT_PRIMARY),
                            Component.text("点击切换: /st switch " + key, Messages.ACCENT))));
            player.sendMessage(line);
            shown++;
        }

        if (shown == 0) {
            Messages.sendActionBar(player, List.of(
                    Messages.pill("查看全部线路", "/st list", "查看完整线路列表", Messages.ACCENT)), null);
        }
    }
}
