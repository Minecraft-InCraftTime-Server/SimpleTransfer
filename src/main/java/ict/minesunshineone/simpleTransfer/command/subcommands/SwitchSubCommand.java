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

import java.util.ArrayList;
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
            source.sendMessage(Component.text("   管理员请使用: ", Messages.MUTED)
                    .append(Component.text("/st transfer <玩家> <线路>", Messages.INFO)));
            return;
        }

        if (args.length > 1) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st switch ");
            return;
        }

        if (args.length == 0) {
            sendRoutePicker(player, "请选择要切换的优化线路");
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
            sendInfo(player, heading);
        }

        List<Component> pills = new ArrayList<>();
        for (Map.Entry<String, ServerInfo> entry : servers.entrySet()) {
            String key = entry.getKey();
            ServerInfo info = entry.getValue();
            if (!canUseRoute(player, info) || key.equals(currentRoute)) {
                continue;
            }
            if (pills.size() >= 6) {
                break;
            }
            pills.add(Messages.pill(info.getDisplayName() + " /" + key, "/st switch " + key,
                    Messages.tooltip(
                            Component.text(info.getDisplayName() + " (" + key + ")", Messages.ACCENT),
                            Component.text(info.getDescription(), Messages.TEXT_SECONDARY),
                            Component.text("▸ 点击立即切换到此线路", Messages.SUCCESS)),
                    Messages.ACCENT));
        }

        if (pills.isEmpty()) {
            Messages.sendActionBar(player, List.of(
                    Messages.pill("查看全部线路", "/st list", "查看完整线路列表", Messages.ACCENT)), null);
            return;
        }
        pills.add(Messages.pill("完整列表", "/st list", "打开详细线路列表", Messages.MUTED));
        Messages.sendActionBar(player, pills, null);
    }
}
