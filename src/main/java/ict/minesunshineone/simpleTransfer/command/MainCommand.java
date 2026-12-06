package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.command.subcommands.AdminTransferSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.CheckSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.DisableSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.EnableSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.HelpSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.ListSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.PingSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.ReloadSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.RulesSubCommand;
import ict.minesunshineone.simpleTransfer.command.subcommands.StatusSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 主命令处理器
 * 负责子命令分发、权限过滤、模糊纠错提示与 Tab 补全
 */
public class MainCommand implements SimpleCommand {

    private final Map<String, SubCommand> subCommands = new LinkedHashMap<>();
    private final SubCommand helpCommand;

    public MainCommand(ConfigManager configManager, CommandRegistry commandRegistry,
                       PlayerConnectionManager connectionManager, ProxyServer server, SimpleTransfer plugin) {

        helpCommand = new HelpSubCommand(configManager, connectionManager);
        registerSubCommand(helpCommand);
        registerSubCommand(new ListSubCommand(configManager, connectionManager, server));
        registerSubCommand(new PingSubCommand(configManager, connectionManager, server));
        registerSubCommand(new EnableSubCommand(configManager, connectionManager));
        registerSubCommand(new DisableSubCommand(configManager, connectionManager));
        registerSubCommand(new StatusSubCommand(configManager, connectionManager, server, plugin));
        registerSubCommand(new RulesSubCommand(configManager, connectionManager));
        registerSubCommand(new CheckSubCommand(configManager, connectionManager, server, plugin));
        registerSubCommand(new AdminTransferSubCommand(configManager, connectionManager, server, plugin));
        registerSubCommand(new ReloadSubCommand(configManager, connectionManager, commandRegistry, server, plugin));
    }

    private void registerSubCommand(SubCommand subCommand) {
        subCommands.put(subCommand.getName().toLowerCase(Locale.ROOT), subCommand);
    }

    @Override
    public void execute(Invocation invocation) {
        String[] args = invocation.arguments();
        CommandSource source = invocation.source();

        if (args.length == 0) {
            helpCommand.execute(source, new String[0]);
            return;
        }

        String rawName = args[0];
        String subCommandName = rawName.toLowerCase(Locale.ROOT);
        SubCommand subCommand = subCommands.get(subCommandName);

        if (subCommand == null) {
            sendUnknownSubCommand(source, rawName);
            return;
        }

        if (!subCommand.hasPermission(source)) {
            Component denied = Messages.errorLine("您没有权限执行子命令 /st " + subCommand.getName());
            String node = subCommand.getPermissionNode();
            if (node != null && Messages.isInteractive(source)) {
                denied = denied.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text("缺少权限节点", Messages.DANGER),
                        Component.text(node, Messages.INFO))));
            }
            source.sendMessage(denied);
            return;
        }

        String[] subArgs = new String[args.length - 1];
        System.arraycopy(args, 1, subArgs, 0, subArgs.length);

        subCommand.execute(source, subArgs);
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        CommandSource source = invocation.source();

        if (args.length <= 1) {
            String input = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            List<String> suggestions = new ArrayList<>();
            for (SubCommand subCommand : subCommands.values()) {
                if (!subCommand.hasPermission(source)) {
                    continue;
                }
                String name = subCommand.getName();
                if (name.toLowerCase(Locale.ROOT).startsWith(input)) {
                    suggestions.add(name);
                }
            }
            suggestions.sort(String.CASE_INSENSITIVE_ORDER);
            return suggestions;
        }

        String subCommandName = args[0].toLowerCase(Locale.ROOT);
        SubCommand subCommand = subCommands.get(subCommandName);

        if (subCommand != null && subCommand.hasPermission(source)) {
            String[] subArgs = new String[args.length - 1];
            System.arraycopy(args, 1, subArgs, 0, subArgs.length);
            return subCommand.suggest(source, subArgs);
        }

        return List.of();
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        return true;
    }

    private void sendUnknownSubCommand(CommandSource source, String rawInput) {
        source.sendMessage(Messages.errorLine("未知子命令 \"" + rawInput + "\""));
        SubCommand closest = findClosestSubCommand(source, rawInput);
        List<Component> actions = new ArrayList<>();
        StringBuilder consoleHint = new StringBuilder();

        if (closest != null) {
            String cmd = "/st " + closest.getName();
            if (Messages.isInteractive(source)) {
                actions.add(Messages.pill("执行 " + cmd, cmd,
                        Messages.tooltip(
                                Component.text("您是不是想输入 " + cmd + "？", Messages.TEXT_PRIMARY),
                                Component.text(closest.getDescription(), Messages.TEXT_SECONDARY)),
                        Messages.WARNING));
            }
            consoleHint.append("您是不是想输入 ").append(cmd).append(" ?  |  ");
        }

        if (Messages.isInteractive(source)) {
            actions.add(Messages.pill("查看帮助", "/st help",
                    Messages.tooltip(
                            Component.text("打开 SimpleTransfer 命令面板", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st help", Messages.ACCENT)),
                    Messages.ACCENT));
        }
        consoleHint.append("输入 /st help 查看所有可用命令");
        Messages.sendActionBar(source, actions, consoleHint.toString());
    }

    private SubCommand findClosestSubCommand(CommandSource source, String input) {
        String normalized = input.toLowerCase(Locale.ROOT);
        SubCommand best = null;
        int bestScore = Integer.MAX_VALUE;
        for (SubCommand candidate : subCommands.values()) {
            if (!candidate.hasPermission(source)) {
                continue;
            }
            String name = candidate.getName().toLowerCase(Locale.ROOT);
            if (name.startsWith(normalized) || normalized.startsWith(name)) {
                return candidate;
            }
            int distance = editDistance(normalized, name);
            if (distance <= 2 && distance < bestScore) {
                bestScore = distance;
                best = candidate;
            }
        }
        return best;
    }

    private static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[b.length()];
    }
}
