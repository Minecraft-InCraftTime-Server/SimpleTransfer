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
import net.kyori.adventure.text.Component;

import java.util.List;
import java.util.Locale;

/**
 * 热重载配置/规则子命令（管理员专用）
 * 异步执行磁盘配置加载与命令重新注册，并输出耗时与新配置摘要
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
        if (args.length <= 1 && isAdmin(source)) {
            return suggestOptions(VALID_TYPES, args.length == 1 ? args[0] : "");
        }
        return List.of();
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
            case "config" -> "配置文件与命令";
            case "rules" -> "路由规则";
            default -> "全部配置与规则";
        };

        runAsync(server, plugin, () -> performReload(source, reloadType, scopeLabel));
    }

    private void performReload(CommandSource source, String reloadType, String scopeLabel) {
        long startNanos = System.nanoTime();
        boolean reloadConfigFile = "config".equals(reloadType) || "all".equals(reloadType);
        boolean reloadRulesOnly = "rules".equals(reloadType);

        if (reloadConfigFile) {
            if (!configManager.loadConfig()) {
                sendError(source, "配置加载失败，已保留上一次有效配置，请检查控制台日志");
                return;
            }
            if (commandRegistry != null) {
                commandRegistry.reloadCommands();
            }
        } else if (reloadRulesOnly) {
            if (!configManager.reloadRules()) {
                sendError(source, "规则加载失败，已保留上一次有效规则，请检查控制台日志");
                return;
            }
        }

        long elapsedMs = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        List<TransferRule> rules = configManager.getTransferRules();
        if (rules == null) {
            rules = List.of();
        }
        long enabledRules = rules.stream().filter(TransferRule::isEnabled).count();
        var servers = configManager.getTransferServers();
        int routeCount = servers != null ? servers.size() : 0;

        sendEmpty(source);
        sendHeader(source, "热重载完成", scopeLabel + " · " + elapsedMs + "ms");

        if (reloadConfigFile) {
            sendKeyValue(source, "配置文件", Component.text("✓ config.conf 已应用", Messages.SUCCESS));
            sendKeyValue(source, "线路命令", Component.text("✓ 已同步注册 " + routeCount + " 条线路命令", Messages.SUCCESS));
            sendKeyValue(source, "路由规则", Component.text()
                    .append(Component.text("✓ 随配置重载 ", Messages.SUCCESS))
                    .append(Component.text("(" + enabledRules + "/" + rules.size() + " 条已启用)", Messages.MUTED))
                    .build());
        } else {
            sendKeyValue(source, "路由规则", Component.text()
                    .append(Component.text("✓ rules.conf 已热重载 ", Messages.SUCCESS))
                    .append(Component.text("(" + enabledRules + "/" + rules.size() + " 条已启用)", Messages.MUTED))
                    .build());
        }

        sendSection(source, "当前生效摘要");
        sendKeyValue(source, "延迟守护", Component.text()
                .append(Messages.statusDot(configManager.isPingMonitorEnabled(), "已启用", "已暂停"))
                .append(Component.text(" · 阈值 " + configManager.getPingThreshold()
                        + "ms · 间隔 " + configManager.getCheckInterval() + "s", Messages.TEXT_SECONDARY))
                .build());
        sendKeyValue(source, "线路列表",
                servers != null && !servers.isEmpty() ? String.join(", ", servers.keySet()) : "无", Messages.INFO);

        if (configManager.isTransferTimeoutProtectionEnabled()) {
            sendKeyValue(source, "兜底保护", Component.text()
                    .append(Component.text("兜底 /" + configManager.getFallbackServer(), Messages.TEXT_PRIMARY))
                    .append(Component.text(" · 超时 " + configManager.getTransferTimeout() + "ms", Messages.MUTED))
                    .build());
        }

        sendDivider(source);

        List<Component> actions = List.of(
                Messages.pill("插件总览", "/st status",
                        Messages.tooltip(Component.text("查看插件运行总览", Messages.TEXT_PRIMARY)),
                        Messages.ACCENT),
                Messages.pill("路由规则", "/st rules",
                        Messages.tooltip(Component.text("检查已生效的路由规则", Messages.TEXT_PRIMARY)),
                        Messages.WARNING),
                Messages.pill("线路列表", "/st list",
                        Messages.tooltip(Component.text("查看已注册的全部线路", Messages.TEXT_PRIMARY)),
                        Messages.SUCCESS));
        Messages.sendActionBar(source, actions, "总览: /st status · 规则: /st rules · 线路: /st list");
        sendEmpty(source);
    }
}
