package ict.minesunshineone.simpleTransfer.command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 主命令处理器
 * 委托各子命令执行具体操作
 */
public class MainCommand implements SimpleCommand {

    private final Map<String, SubCommand> subCommands = new HashMap<>();
    private final SubCommand helpCommand;

    public MainCommand(ConfigManager configManager, CommandRegistry commandRegistry,
            PlayerConnectionManager connectionManager, ProxyServer server, SimpleTransfer plugin) {

        // 初始化子命令
        helpCommand = new HelpSubCommand(configManager, connectionManager);
        registerSubCommand(helpCommand);
        registerSubCommand(new ListSubCommand(configManager, connectionManager));
        registerSubCommand(new PingSubCommand(configManager, connectionManager));
        registerSubCommand(new EnableSubCommand(configManager, connectionManager));
        registerSubCommand(new DisableSubCommand(configManager, connectionManager));
        registerSubCommand(new ReloadSubCommand(configManager, connectionManager, commandRegistry));
        registerSubCommand(new RulesSubCommand(configManager, connectionManager));
        registerSubCommand(new CheckSubCommand(configManager, connectionManager, server));
        registerSubCommand(new StatusSubCommand(configManager, connectionManager, server));
        registerSubCommand(new AdminTransferSubCommand(configManager, connectionManager, server, plugin));
    }

    private void registerSubCommand(SubCommand subCommand) {
        subCommands.put(subCommand.getName().toLowerCase(), subCommand);
    }

    @Override
    public void execute(Invocation invocation) {
        String[] args = invocation.arguments();
        CommandSource source = invocation.source();

        // 无参数时显示帮助
        if (args.length == 0) {
            helpCommand.execute(source, new String[0]);
            return;
        }

        String subCommandName = args[0].toLowerCase();
        SubCommand subCommand = subCommands.get(subCommandName);

        if (subCommand == null) {
            source.sendMessage(Component.text("未知子命令！使用 /st help 查看帮助", NamedTextColor.RED));
            return;
        }

        // 权限检查
        if (!subCommand.hasPermission(source)) {
            source.sendMessage(Component.text()
                    .append(Component.text(" ✘ ", NamedTextColor.RED))
                    .append(Component.text("您没有权限执行此命令！", NamedTextColor.RED))
                    .build());
            return;
        }

        // 移除子命令名，传递剩余参数
        String[] subArgs = new String[args.length - 1];
        System.arraycopy(args, 1, subArgs, 0, subArgs.length);

        subCommand.execute(source, subArgs);
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        CommandSource source = invocation.source();

        // 第一个参数：子命令补全
        if (args.length <= 1) {
            List<String> suggestions = new ArrayList<>();

            for (SubCommand subCommand : subCommands.values()) {
                // 只显示有权限的命令
                if (subCommand.hasPermission(source)) {
                    suggestions.add(subCommand.getName());
                }
            }

            // 如果有输入，过滤匹配的建议
            if (args.length == 1) {
                String input = args[0].toLowerCase();
                return suggestions.stream()
                        .filter(s -> s.startsWith(input))
                        .sorted()
                        .toList();
            }

            return suggestions.stream().sorted().toList();
        }

        // 后续参数：委托给子命令处理
        String subCommandName = args[0].toLowerCase();
        SubCommand subCommand = subCommands.get(subCommandName);

        if (subCommand != null && subCommand.hasPermission(source)) {
            // 移除子命令名，传递剩余参数给子命令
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
}
