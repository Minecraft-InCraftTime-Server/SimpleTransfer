package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.command.CommandRegistry;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 热重载配置/规则子命令（管理员专用）：一行一项，清晰无杂点
 */
public class ReloadSubCommand extends AbstractSubCommand {

    private static final List<String> VALID_TYPES = List.of("all", "config", "rules");

    private final CommandRegistry commandRegistry;
    private final ProxyServer server;
    private final SimpleTransfer plugin;

    public ReloadSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager,
                            CommandRegistry commandRegistry) {
        this(configManager, connectionManager, commandRegistry, null, null);
    }

    public ReloadSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager,
                            CommandRegistry commandRegistry, ProxyServer server, SimpleTransfer plugin) {
        super(configManager, connectionManager);
        this.commandRegistry = commandRegistry;
        this.server = server;
        this.plugin = plugin;
    }

    @Override
    public String getName() {
        return "reload";
    }

    @Override
    public String getDescription() {
        return "热重载插件配置与路由规则";
    }

    @Override
    public String getUsage() {
        return "/st reload [all|config|rules]";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        return (args.length <= 1 && isAdmin(source))
                ? suggestOptions(VALID_TYPES, args.length == 1 ? args[0] : "")
                : List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!hasPermission(source)) {
            sendNoPermission(source);
            return;
        }
        if (args.length > 1) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st reload ");
            return;
        }

        String reloadType = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "all";
        if (!VALID_TYPES.contains(reloadType)) {
            Messages.sendUsageError(source, "未知的重载模式: " + args[0], getUsage(), "/st reload ");
            return;
        }

        String scopeLabel = switch (reloadType) {
            case "config" -> "配置与命令";
            case "rules" -> "路由规则";
            default -> "全部配置与规则";
        };
        runAsync(server, plugin, () -> performReload(source, reloadType, scopeLabel));
    }

    private void performReload(CommandSource source, String reloadType, String scopeLabel) {
        long startNanos = System.nanoTime();
        boolean reloadConfigFile = !"rules".equals(reloadType);

        if (reloadConfigFile) {
            if (!configManager.loadConfig()) {
                sendError(source, "配置加载失败，已保留上一次有效配置，请检查控制台日志");
                return;
            }
            if (commandRegistry != null) {
                commandRegistry.reloadCommands();
            }
        } else if (!configManager.reloadRules()) {
            sendError(source, "规则加载失败，已保留上一次有效规则，请检查控制台日志");
            return;
        }

        long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        List<TransferRule> rules = getRules();
        long enabledRules = rules.stream().filter(TransferRule::isEnabled).count();
        Map<String, ServerInfo> servers = getServers();

        sendHeader(source, "热重载完成", scopeLabel + " / " + elapsedMs + "ms");
        sendKeyValue(source, "可用线路",
                servers.size() + " 条" + (servers.isEmpty() ? "" : " (" + String.join(", ", servers.keySet()) + ")"),
                Messages.TEXT_PRIMARY);
        sendKeyValue(source, "路由规则", enabledRules + "/" + rules.size() + " 条启用", Messages.TEXT_SECONDARY);
        sendKeyValue(source, "延迟监控", configManager.isPingMonitorEnabled()
                ? "已启用 (阈值 " + configManager.getPingThreshold() + "ms / 间隔 " + configManager.getCheckInterval() + "s)"
                : "已暂停", configManager.isPingMonitorEnabled() ? Messages.SUCCESS : Messages.MUTED);
        if (configManager.isTransferTimeoutProtectionEnabled()) {
            sendKeyValue(source, "超时保护", "兜底 /" + configManager.getFallbackServer()
                    + " (超时 " + configManager.getTransferTimeout() + "ms)", Messages.TEXT_SECONDARY);
        }

        Messages.sendActionBar(source, List.of(
                Messages.pill("总览", "/st status", "查看插件运行总览", Messages.TEXT_SECONDARY),
                Messages.pill("规则", "/st rules", "查看路由规则", Messages.TEXT_SECONDARY),
                Messages.pill("线路", "/st list", "查看可用线路", Messages.TEXT_SECONDARY)),
                "总览: /st status | 规则: /st rules | 线路: /st list");
    }
}
