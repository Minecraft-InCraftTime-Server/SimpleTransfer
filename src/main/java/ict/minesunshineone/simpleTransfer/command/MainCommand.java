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
import ict.minesunshineone.simpleTransfer.command.subcommands.SwitchSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 主命令处理器（/simpletransfer, /st, /transfer）
 * 负责子命令与别名分发、游戏内直达切线（/transfer <线路>）、权限过滤与 Tab 补全
 */
public class MainCommand implements SimpleCommand {

    private final ConfigManager configManager;
    private final Map<String, SubCommand> canonicalSubCommands = new LinkedHashMap<>();
    private final Map<String, SubCommand> dispatchMap = new LinkedHashMap<>();
    private final SubCommand helpCommand;
    private final SubCommand switchCommand;

    public MainCommand(ConfigManager configManager, CommandRegistry commandRegistry,
                       PlayerConnectionManager connectionManager, ProxyServer server, SimpleTransfer plugin) {
        this.configManager = configManager;

        helpCommand = new HelpSubCommand(configManager, connectionManager);
        switchCommand = new SwitchSubCommand(configManager, connectionManager);

        registerSubCommand(helpCommand);
        registerSubCommand(new ListSubCommand(configManager, connectionManager, server));
        registerSubCommand(switchCommand);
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
        String key = subCommand.getName().toLowerCase(Locale.ROOT);
        canonicalSubCommands.put(key, subCommand);
        dispatchMap.put(key, subCommand);
        for (String alias : subCommand.getAliases()) {
            dispatchMap.putIfAbsent(alias.toLowerCase(Locale.ROOT), subCommand);
        }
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
        SubCommand subCommand = dispatchMap.get(subCommandName);

        // 支持直接输入 /transfer <线路> 或 /st <线路> 进行游戏内快速切线
        if (subCommand == null && args.length == 1) {
            Map<String, ServerInfo> servers = configManager.getTransferServers();
            if (servers != null && servers.containsKey(subCommandName)) {
                switchCommand.execute(source, args);
                return;
            }
        }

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

        subCommand.execute(source, Arrays.copyOfRange(args, 1, args.length));
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        CommandSource source = invocation.source();

        if (args.length <= 1) {
            String input = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            return canonicalSubCommands.values().stream()
                    .filter(cmd -> cmd.hasPermission(source))
                    .map(SubCommand::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(input))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        }

        SubCommand subCommand = dispatchMap.get(args[0].toLowerCase(Locale.ROOT));
        if (subCommand != null && subCommand.hasPermission(source)) {
            return subCommand.suggest(source, Arrays.copyOfRange(args, 1, args.length));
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
            actions.add(Messages.pill("执行 " + cmd, cmd, closest.getDescription(), Messages.ACCENT));
            consoleHint.append("您是不是想输入 ").append(cmd).append(" ? | ");
        }
        actions.add(Messages.pill("帮助", "/st help", "打开 SimpleTransfer 命令帮助", Messages.TEXT_SECONDARY));
        consoleHint.append("输入 /st help 查看所有可用命令");
        Messages.sendActionBar(source, actions, consoleHint.toString());
    }

    private SubCommand findClosestSubCommand(CommandSource source, String input) {
        String normalized = input.toLowerCase(Locale.ROOT);
        SubCommand best = null;
        int bestScore = Integer.MAX_VALUE;
        for (SubCommand candidate : canonicalSubCommands.values()) {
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
