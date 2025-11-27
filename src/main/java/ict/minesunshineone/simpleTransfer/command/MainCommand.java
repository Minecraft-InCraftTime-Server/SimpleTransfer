package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerLatencyMonitor;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import ict.minesunshineone.simpleTransfer.monitor.PingMonitor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class MainCommand implements SimpleCommand {

        private final ConfigManager configManager;
        private final PingMonitor pingMonitor;
        private final CommandRegistry commandRegistry;
        private final PlayerConnectionManager connectionManager;
        private final com.velocitypowered.api.proxy.ProxyServer server;
        private final SimpleTransfer plugin;

        public MainCommand(ConfigManager configManager, PingMonitor pingMonitor, CommandRegistry commandRegistry,
                        PlayerConnectionManager connectionManager, com.velocitypowered.api.proxy.ProxyServer server,
                        SimpleTransfer plugin) {
                this.configManager = configManager;
                this.pingMonitor = pingMonitor;
                this.commandRegistry = commandRegistry;
                this.connectionManager = connectionManager;
                this.server = server;
                this.plugin = plugin;
        }

        @Override
        public void execute(Invocation invocation) {
                String[] args = invocation.arguments();

                if (args.length == 0) {
                        showHelp(invocation);
                        return;
                }

                switch (args[0].toLowerCase()) {
                        case "help" -> showHelp(invocation);
                        case "list" -> listServers(invocation);
                        case "ping" -> showPing(invocation);
                        case "enable" -> enablePingMonitor(invocation);
                        case "disable" -> disablePingMonitor(invocation);
                        case "reload" -> reloadConfig(invocation, args); // 已有权限检查
                        case "rules" -> showRules(invocation); // 显示规则列表
                        case "status" -> showPlayerStatus(invocation, args); // 已有权限检查
                        case "transfer" -> adminTransferPlayer(invocation, args); // 已有权限检查
                        default -> invocation.source().sendMessage(
                                        Component.text("未知子命令！使用 /st help 查看帮助", NamedTextColor.RED));
                }
        }

        @Override
        public List<String> suggest(Invocation invocation) {
                String[] args = invocation.arguments();

                // 第一个参数：子命令补全
                if (args.length <= 1) {
                        List<String> suggestions = new ArrayList<>();
                        suggestions.add("help");
                        suggestions.add("list");
                        suggestions.add("ping");
                        suggestions.add("enable");
                        suggestions.add("disable");
                        suggestions.add("reload");
                        suggestions.add("rules");

                        // 只有管理员才显示 status 和 transfer 补全
                        if (invocation.source().hasPermission("simpletransfer.admin")) {
                                suggestions.add("status");
                                suggestions.add("transfer");
                        }

                        // 如果有输入，过滤匹配的建议
                        if (args.length == 1) {
                                String input = args[0].toLowerCase();
                                return suggestions.stream()
                                                .filter(s -> s.startsWith(input))
                                                .toList();
                        }

                        return suggestions;
                }

                // 第二个参数：根据子命令补全
                if (args.length == 2) {
                        String subCommand = args[0].toLowerCase();

                        // reload 子命令的补全
                        if (subCommand.equals("reload")) {
                                List<String> reloadOptions = List.of("config", "rules", "all");
                                String input = args[1].toLowerCase();
                                return reloadOptions.stream()
                                                .filter(s -> s.startsWith(input))
                                                .toList();
                        }

                        // status 和 transfer 命令的玩家名补全（需要管理员权限）
                        if ((subCommand.equals("status") || subCommand.equals("transfer"))
                                        && invocation.source().hasPermission("simpletransfer.admin")) {
                                String input = args[1].toLowerCase();
                                return server.getAllPlayers().stream()
                                                .map(player -> player.getUsername())
                                                .filter(name -> name.toLowerCase().startsWith(input))
                                                .sorted()
                                                .toList();
                        }
                }

                // 第三个参数：transfer 命令的线路名补全
                if (args.length == 3 && args[0].equalsIgnoreCase("transfer")
                                && invocation.source().hasPermission("simpletransfer.admin")) {
                        String input = args[2].toLowerCase();
                        return configManager.getTransferServers().keySet().stream()
                                        .filter(route -> route.toLowerCase().startsWith(input))
                                        .sorted()
                                        .toList();
                }

                return new ArrayList<>();
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
                return true;
        }

        private void showHelp(Invocation invocation) {
                boolean isAdmin = invocation.source().hasPermission("simpletransfer.admin");

                // 使用 MiniMessage 格式的渐变色标题
                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("Simple",
                                                net.kyori.adventure.text.format.TextColor.color(0x00AAFF)))
                                .append(Component.text("Transfer",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text(" 帮助菜单",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                // 普通玩家显示基础命令
                if (!isAdmin) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("/st help", NamedTextColor.WHITE))
                                        .append(Component.text(" - 显示帮助信息",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("/st list", NamedTextColor.WHITE))
                                        .append(Component.text(" - 查看所有可用线路",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("/st ping", NamedTextColor.WHITE))
                                        .append(Component.text(" - 查看当前延迟状态",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("/st enable", NamedTextColor.WHITE))
                                        .append(Component.text(" - 启用延迟监控",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("/st disable", NamedTextColor.WHITE))
                                        .append(Component.text(" - 禁用延迟监控",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());

                        invocation.source().sendMessage(Component.text(" "));
                        return;
                }

                // 管理员显示完整命令
                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st help", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("显示帮助信息",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st list", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("查看所有可用线路",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st ping", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("查看当前延迟状态",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st enable", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("启用延迟监控",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st disable", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("关闭延迟监控",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st reload", NamedTextColor.WHITE))
                                .append(Component.text(" [rules|config|all]", NamedTextColor.GRAY))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("重载插件配置/规则",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("/st rules", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("查看路由规则列表",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text(" "));

                // 管理员命令
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("✦ ", NamedTextColor.GOLD))
                                .append(Component.text("管理员命令",
                                                net.kyori.adventure.text.format.TextColor.color(0xFF8800)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0xFF8800)))
                                .append(Component.text("/st status <玩家>", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("查看玩家状态",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFCC88)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0xFF8800)))
                                .append(Component.text("/st transfer <玩家> <线路>", NamedTextColor.WHITE))
                                .append(Component.text(" | ",
                                                net.kyori.adventure.text.format.TextColor.color(0xDDDDDD)))
                                .append(Component.text("手动转移玩家线路",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFCC88)))
                                .build());

                invocation.source().sendMessage(Component.text(" "));
        }

        private void listServers(Invocation invocation) {
                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("✦ ", NamedTextColor.GOLD))
                                .append(Component.text("可用优化线路",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                // 获取玩家当前线路
                String currentRoute = null;
                if (invocation.source() instanceof com.velocitypowered.api.proxy.Player player) {
                        currentRoute = connectionManager.getCurrentRoute(player.getUniqueId());
                }

                Map<String, ServerInfo> servers = configManager.getTransferServers();

                // 如果是玩家，过滤出有权限的线路
                Map<String, ServerInfo> visibleServers = servers;
                if (invocation.source() instanceof com.velocitypowered.api.proxy.Player player) {
                        visibleServers = servers.entrySet().stream()
                                        .filter(entry -> {
                                                ServerInfo serverInfo = entry.getValue();
                                                // 如果线路需要权限，检查玩家是否拥有该权限
                                                if (serverInfo.requiresPermission()) {
                                                        return player.hasPermission(serverInfo.getPermission());
                                                }
                                                // 不需要权限的线路对所有人可见
                                                return true;
                                        })
                                        .collect(java.util.stream.Collectors.toMap(
                                                        Map.Entry::getKey,
                                                        Map.Entry::getValue));
                }

                if (visibleServers.isEmpty()) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("当前没有配置任何线路",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                } else {
                        String finalCurrentRoute = currentRoute;
                        visibleServers.forEach((command, serverInfo) -> {
                                boolean isCurrent = command.equals(finalCurrentRoute);

                                // 显示线路，当前线路用特殊标记
                                Component message = Component.text()
                                                .append(Component.text(isCurrent ? " 📍 " : " ◆ ",
                                                                net.kyori.adventure.text.format.TextColor.color(
                                                                                isCurrent ? 0x00FF88 : 0xFFD700)))
                                                .append(Component.text("[" + command.toUpperCase() + "] ",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0x00DDFF)))
                                                .append(Component.text(serverInfo.getDescription(),
                                                                NamedTextColor.WHITE))
                                                .append(isCurrent ? Component.text(" (您在这里)",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0x00FF88))
                                                                : Component.empty())
                                                .build();

                                invocation.source().sendMessage(message);
                                invocation.source().sendMessage(Component.text()
                                                .append(Component.text("   └─ ",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0x888888)))
                                                .append(Component.text("命令: ",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0xAAAAAA)))
                                                .append(Component.text("/" + command,
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0x00FF88)))
                                                .build());
                        });
                }

                invocation.source().sendMessage(Component.text(" "));
        }

        private void showPing(Invocation invocation) {
                if (!(invocation.source() instanceof Player player)) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("此命令只能由玩家执行！",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        return;
                }

                long ping = player.getPing();
                NamedTextColor pingColor = getPingColor(ping);
                boolean isHighPing = ping > configManager.getPingThreshold();

                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("延迟信息",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                // 基本延迟信息
                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("实时延迟: ", NamedTextColor.WHITE))
                                .append(Component.text(ping + "ms", pingColor))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("阈值标准: ", NamedTextColor.WHITE))
                                .append(Component.text(configManager.getPingThreshold() + "ms",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .build());

                // 获取高级统计数据
                PlayerLatencyMonitor.LatencyStatistics stats = connectionManager
                                .getLatencyStatistics(player.getUniqueId());

                if (stats != null && stats.sampleCount >= 3) {
                        // 显示分隔线
                        invocation.source().sendMessage(Component.text(" "));
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text("━━━ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x888888)))
                                        .append(Component.text("高级分析",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text(" ━━━",
                                                        net.kyori.adventure.text.format.TextColor.color(0x888888)))
                                        .build());
                        invocation.source().sendMessage(Component.text(" "));

                        // 统计数据
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("平均延迟: ", NamedTextColor.WHITE))
                                        .append(Component.text(String.format("%.1fms", stats.avgPing),
                                                        net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("延迟范围: ", NamedTextColor.WHITE))
                                        .append(Component.text(stats.minPing + "ms", NamedTextColor.GREEN))
                                        .append(Component.text(" ~ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x888888)))
                                        .append(Component.text(stats.maxPing + "ms",
                                                        stats.maxPing > 200 ? NamedTextColor.RED
                                                                        : NamedTextColor.YELLOW))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("标准差: ", NamedTextColor.WHITE))
                                        .append(Component.text(String.format("±%.2fms", stats.stdDev),
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                        .build());

                        // 变异系数 - 核心指标 (结合平均延迟综合判断)
                        NamedTextColor cvColor;
                        String cvStatus;

                        // 低延迟场景(<80ms)放宽标准,高延迟场景更严格
                        if (stats.avgPing < 80) {
                                // 低延迟: 即使波动大影响也小
                                cvColor = stats.coefficientOfVariation < 0.30 ? NamedTextColor.GREEN
                                                : stats.coefficientOfVariation < 0.60 ? NamedTextColor.YELLOW
                                                                : NamedTextColor.RED;
                                cvStatus = stats.coefficientOfVariation < 0.30 ? "优秀"
                                                : stats.coefficientOfVariation < 0.60 ? "良好" : "波动";
                        } else {
                                // 高延迟: 严格要求稳定性
                                cvColor = stats.coefficientOfVariation < 0.20 ? NamedTextColor.GREEN
                                                : stats.coefficientOfVariation < 0.40 ? NamedTextColor.YELLOW
                                                                : NamedTextColor.RED;
                                cvStatus = stats.coefficientOfVariation < 0.20 ? "稳定"
                                                : stats.coefficientOfVariation < 0.40 ? "一般" : "不稳定";
                        }

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("变异系数: ", NamedTextColor.WHITE))
                                        .append(Component.text(
                                                        String.format("%.2f%%", stats.coefficientOfVariation * 100),
                                                        cvColor))
                                        .append(Component.text(" [",
                                                        net.kyori.adventure.text.format.TextColor.color(0x888888)))
                                        .append(Component.text(cvStatus, cvColor))
                                        .append(Component.text("]",
                                                        net.kyori.adventure.text.format.TextColor.color(0x888888)))
                                        .build());

                        // 百分位数分析
                        invocation.source().sendMessage(Component.text(" "));
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("P50 中位数: ", NamedTextColor.WHITE))
                                        .append(Component.text(stats.p50 + "ms",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("P95 分位数: ", NamedTextColor.WHITE))
                                        .append(Component.text(stats.p95 + "ms",
                                                        stats.p95 > 300 ? NamedTextColor.RED
                                                                        : net.kyori.adventure.text.format.TextColor
                                                                                        .color(0xFFDD00)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("P99 分位数: ", NamedTextColor.WHITE))
                                        .append(Component.text(stats.p99 + "ms",
                                                        stats.p99 > 400 ? NamedTextColor.RED
                                                                        : net.kyori.adventure.text.format.TextColor
                                                                                        .color(0xFFDD00)))
                                        .build());

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("样本数量: ", NamedTextColor.WHITE))
                                        .append(Component.text(stats.sampleCount + " 次",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                        .build());

                        // 警告状态
                        invocation.source().sendMessage(Component.text(" "));
                        net.kyori.adventure.text.format.TextColor alertColor = switch (stats.alertStatus) {
                                case "正常" -> NamedTextColor.GREEN;
                                case "警告" -> NamedTextColor.YELLOW;
                                case "严重" -> NamedTextColor.RED;
                                case "不稳定" -> net.kyori.adventure.text.format.TextColor.color(0xFF8800);
                                default -> NamedTextColor.WHITE;
                        };

                        String alertIcon = switch (stats.alertStatus) {
                                case "正常" -> "✓";
                                case "警告" -> "⚠";
                                case "严重" -> "✘";
                                case "不稳定" -> "⚡";
                                default -> "•";
                        };

                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" " + alertIcon + " ", alertColor))
                                        .append(Component.text("连接状态: ", NamedTextColor.WHITE))
                                        .append(Component.text(stats.alertStatus, alertColor))
                                        .build());

                } else {
                        // 数据不足时显示基本状态
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("连接状态: ", NamedTextColor.WHITE))
                                        .append(Component.text(
                                                        isHighPing ? "延迟较高" : "连接优秀",
                                                        isHighPing ? NamedTextColor.RED : NamedTextColor.GREEN))
                                        .build());

                        invocation.source().sendMessage(Component.text(" "));
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ⓘ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                        .append(Component.text("统计数据收集中，请稍后再查看高级分析",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                        .build());
                }

                invocation.source().sendMessage(Component.text(" "));

                // 如果延迟高，提供建议
                if (isHighPing || (stats != null && !"正常".equals(stats.alertStatus))) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ⚡ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                        .append(Component.text("建议切换到延迟更低的线路",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                                        .build());
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text("   └─ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x888888)))
                                        .append(Component.text("使用 ",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                        .append(Component.text("/st list",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                        .append(Component.text(" 查看所有线路",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                        .build());
                        invocation.source().sendMessage(Component.text(" "));
                }
        }

        private void reloadConfig(Invocation invocation, String[] args) {
                // 权限检查:控制台始终有权限,玩家需要 simpletransfer.admin 权限
                if (invocation.source() instanceof Player) {
                        if (!invocation.source().hasPermission("simpletransfer.admin")) {
                                invocation.source().sendMessage(Component.text()
                                                .append(Component.text(" ➤ ",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0xFF8888)))
                                                .append(Component.text("您没有权限执行此命令!",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0xFFAAAA)))
                                                .build());
                                return;
                        }
                }
                // 控制台无需权限检查

                String reloadType = args.length > 1 ? args[1].toLowerCase() : "all";

                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("⚙ ", net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .append(Component.text("正在重载",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                                .append(Component.text(
                                                switch (reloadType) {
                                                        case "config" -> "配置文件";
                                                        case "rules" -> "路由规则";
                                                        default -> "配置和规则";
                                                },
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .append(Component.text("...",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                boolean reloadConfigFile = reloadType.equals("config") || reloadType.equals("all");
                boolean reloadRulesFile = reloadType.equals("rules");

                // 重新加载配置
                if (reloadConfigFile) {
                        configManager.loadConfig();
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("配置文件已重载",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFAA)))
                                        .build());
                }

                // 重新加载规则
                if (reloadRulesFile) {
                        configManager.reloadRules();
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("路由规则已重载 (",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFAA)))
                                        .append(Component.text(String.valueOf(configManager.getTransferRules().size()),
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                        .append(Component.text(" 条规则)",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFAA)))
                                        .build());
                } else if (reloadConfigFile) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("路由规则已重载 (",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFAA)))
                                        .append(Component.text(String.valueOf(configManager.getTransferRules().size()),
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                        .append(Component.text(" 条规则)",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFAA)))
                                        .append(Component.text(" [随配置重载]", NamedTextColor.GRAY))
                                        .build());
                }

                // 重新加载命令
                if (reloadConfigFile) {
                        commandRegistry.reloadCommands();
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("命令已重新注册",
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFAA)))
                                        .build());
                }

                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("新配置详情",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("延迟阈值: ", NamedTextColor.WHITE))
                                .append(Component.text(configManager.getPingThreshold() + "ms",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("延迟监控: ", NamedTextColor.WHITE))
                                .append(Component.text(
                                                configManager.isPingMonitorEnabled() ? "已启用" : "已禁用",
                                                configManager.isPingMonitorEnabled() ? NamedTextColor.GREEN
                                                                : NamedTextColor.RED))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("线路数量: ", NamedTextColor.WHITE))
                                .append(Component.text(String.valueOf(configManager.getTransferServers().size()),
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("可用命令: ", NamedTextColor.WHITE))
                                .append(Component.text(String.join(", ", configManager.getTransferServers().keySet()),
                                                net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                .build());

                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("路由规则: ", NamedTextColor.WHITE))
                                .append(Component.text(configManager.getTransferRules().size() + " 条",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .append(Component.text(" (", NamedTextColor.GRAY))
                                .append(Component.text(
                                                String.valueOf(configManager.getTransferRules().stream()
                                                                .filter(rule -> rule.isEnabled()).count()),
                                                NamedTextColor.GREEN))
                                .append(Component.text(" 已启用)", NamedTextColor.GRAY))
                                .build());

                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("重载完成！",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));
        }

        private void showRules(Invocation invocation) {
                var rules = configManager.getTransferRules();
                long enabledCount = rules.stream().filter(rule -> rule.isEnabled()).count();

                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("路由规则列表",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                                .append(Component.text(" (共 ", NamedTextColor.GRAY))
                                .append(Component.text(String.valueOf(rules.size()),
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .append(Component.text(" 条，", NamedTextColor.GRAY))
                                .append(Component.text(String.valueOf(enabledCount), NamedTextColor.GREEN))
                                .append(Component.text(" 已启用)", NamedTextColor.GRAY))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                if (rules.isEmpty()) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFF8888)))
                                        .append(Component.text("未配置任何规则", NamedTextColor.GRAY))
                                        .build());
                        invocation.source().sendMessage(Component.text(" "));
                        return;
                }

                int index = 1;
                for (var rule : rules) {
                        // 规则序号和状态
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(String.format("%2d. ", index), NamedTextColor.GRAY))
                                        .append(Component.text(rule.isEnabled() ? "✓ " : "✗ ",
                                                        rule.isEnabled() ? NamedTextColor.GREEN : NamedTextColor.RED))
                                        .append(Component.text(rule.getName(),
                                                        rule.isEnabled() ? NamedTextColor.WHITE : NamedTextColor.GRAY))
                                        .build());

                        // 规则条件（缩进显示）
                        if (!rule.getConditions().isEmpty()) {
                                var conditionText = Component.text()
                                                .append(Component.text("     条件: ", NamedTextColor.DARK_GRAY));

                                boolean first = true;
                                for (var entry : rule.getConditions().entrySet()) {
                                        if (!first)
                                                conditionText.append(Component.text(", ", NamedTextColor.GRAY));
                                        conditionText.append(Component.text(entry.getKey(),
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                                        .append(Component.text("=", NamedTextColor.GRAY))
                                                        .append(Component.text(String.valueOf(entry.getValue()),
                                                                        net.kyori.adventure.text.format.TextColor
                                                                                        .color(0xFFDD00)));
                                        first = false;
                                }
                                invocation.source().sendMessage(conditionText.build());
                        }

                        // 规则动作（缩进显示）
                        if (!rule.getAction().isEmpty()) {
                                var actionText = Component.text()
                                                .append(Component.text("     动作: ", NamedTextColor.DARK_GRAY));

                                if (rule.getAction().containsKey("transfer")) {
                                        actionText.append(Component.text("转移到 ", NamedTextColor.GRAY))
                                                        .append(Component.text(
                                                                        String.valueOf(rule.getAction()
                                                                                        .get("transfer")),
                                                                        NamedTextColor.GREEN));
                                } else if (rule.getAction().containsKey("skip")) {
                                        actionText.append(Component.text("跳过", NamedTextColor.YELLOW));
                                } else {
                                        actionText.append(Component.text(rule.getAction().toString(),
                                                        NamedTextColor.GRAY));
                                }
                                invocation.source().sendMessage(actionText.build());
                        }

                        invocation.source().sendMessage(Component.text(" "));
                        index++;
                }

                invocation.source().sendMessage(Component.text()
                                .append(Component.text("提示: ",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                                .append(Component.text("可使用 ", NamedTextColor.GRAY))
                                .append(Component.text("/st reload rules", NamedTextColor.WHITE))
                                .append(Component.text(" 热重载规则文件", NamedTextColor.GRAY))
                                .build());
                invocation.source().sendMessage(Component.text(" "));
        }

        private NamedTextColor getPingColor(long ping) {
                if (ping < 50) {
                        return NamedTextColor.GREEN;
                } else if (ping < configManager.getPingThreshold()) {
                        return NamedTextColor.YELLOW;
                } else {
                        return NamedTextColor.RED;
                }
        }

        private void enablePingMonitor(Invocation invocation) {
                if (!(invocation.source() instanceof Player player)) {
                        invocation.source().sendMessage(Component.text("此命令只能由玩家执行！", NamedTextColor.RED));
                        return;
                }

                connectionManager.setPingMonitorEnabled(player.getUniqueId(), true);

                player.sendMessage(Component.text(" "));
                player.sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("延迟监控已启用",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                .build());
                player.sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("系统将监控您的网络延迟并在延迟过高时提醒您",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                .build());
                player.sendMessage(Component.text(" "));
        }

        private void disablePingMonitor(Invocation invocation) {
                if (!(invocation.source() instanceof Player player)) {
                        invocation.source().sendMessage(Component.text("此命令只能由玩家执行！", NamedTextColor.RED));
                        return;
                }

                connectionManager.setPingMonitorEnabled(player.getUniqueId(), false);

                player.sendMessage(Component.text(" "));
                player.sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("延迟监控已关闭",
                                                net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                .build());
                player.sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("您将不会再收到延迟警告提醒",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                .build());
                player.sendMessage(Component.text(" "));
        }

        /**
         * 管理员命令: 查看玩家状态
         */
        private void showPlayerStatus(Invocation invocation, String[] args) {
                // 权限检查
                if (!invocation.source().hasPermission("simpletransfer.admin")) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("您没有权限使用此命令！",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        return;
                }

                if (args.length < 2) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("用法: /st status <玩家名>",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        return;
                }

                String playerName = args[1];
                Player targetPlayer = server.getPlayer(playerName).orElse(null);

                if (targetPlayer == null) {
                        invocation.source().sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("玩家 " + playerName + " 不在线或不存在！",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        return;
                }

                // 获取玩家信息
                String playerStatus = connectionManager.getPlayerStatusInfo(targetPlayer);

                invocation.source().sendMessage(Component.text(" "));
                invocation.source().sendMessage(Component.text()
                                .append(Component.text("玩家状态信息",
                                                net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                                .append(Component.text(" - ",
                                                net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                                .append(Component.text(targetPlayer.getUsername(),
                                                net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                .build());
                invocation.source().sendMessage(Component.text(" "));

                // 解析并显示玩家状态（JSON格式）
                invocation.source().sendMessage(Component.text(playerStatus));

                invocation.source().sendMessage(Component.text(" "));
        }

        /**
         * 管理员命令: 手动转移玩家线路
         */
        private void adminTransferPlayer(Invocation invocation, String[] args) {
                CommandSource source = invocation.source();

                if (!source.hasPermission("simpletransfer.admin")) {
                        source.sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("您没有权限使用此命令！",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        return;
                }

                if (args.length < 3) {
                        source.sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("用法: /st transfer <玩家名或UUID> <线路>",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        source.sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("可用线路: ", NamedTextColor.WHITE))
                                        .append(Component.text(
                                                        String.join(", ", configManager.getTransferServers().keySet()),
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());
                        return;
                }

                String targetInput = args[1];
                String routeName = args[2].toLowerCase();

                ServerInfo serverInfo = configManager.getTransferServers().get(routeName);

                if (serverInfo == null) {
                        source.sendMessage(Component.text()
                                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                                        .append(Component.text("线路 " + routeName + " 不存在！",
                                                        net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                                        .build());
                        source.sendMessage(Component.text()
                                        .append(Component.text(" ➤ ",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("可用线路: ", NamedTextColor.WHITE))
                                        .append(Component.text(
                                                        String.join(", ", configManager.getTransferServers().keySet()),
                                                        net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                                        .build());
                        return;
                }

                Player onlinePlayer = server.getPlayer(targetInput).orElse(null);

                if (onlinePlayer != null) {
                        // 若在线玩家为 Geyser/Floodgate（Bedrock）连接，则跳过处理
                        if (connectionManager.isFloodgatePlayer(onlinePlayer.getUniqueId())) {
                                source.sendMessage(Component.text()
                                                .append(Component.text(" ✦ ", NamedTextColor.GOLD))
                                                .append(Component.text(
                                                                "目标玩家通过 Geyser/Floodgate 连接，已跳过 SimpleTransfer 处理",
                                                                net.kyori.adventure.text.format.TextColor
                                                                                .color(0xFFDD55)))
                                                .build());
                                return;
                        }
                        source.sendMessage(Component.text(" "));
                        source.sendMessage(Component.text()
                                        .append(Component.text("正在将玩家 ", NamedTextColor.WHITE))
                                        .append(Component.text(onlinePlayer.getUsername(),
                                                        net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                                        .append(Component.text(" 转移到线路 ", NamedTextColor.WHITE))
                                        .append(Component.text("[" + routeName.toUpperCase() + "]",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .append(Component.text("...", NamedTextColor.WHITE))
                                        .build());
                        source.sendMessage(Component.text(" "));

                        onlinePlayer.sendMessage(Component.text(" "));
                        onlinePlayer.sendMessage(Component.text()
                                        .append(Component.text("管理员正在将您转移到线路 ", NamedTextColor.WHITE))
                                        .append(Component.text("[" + serverInfo.getDisplayName() + "]",
                                                        net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                        .build());
                        onlinePlayer.sendMessage(Component.text(" "));

                        connectionManager.adminTransferPlayer(onlinePlayer, routeName, serverInfo);
                        return;
                }

                source.sendMessage(Component.text()
                                .append(Component.text(" ➤ ",
                                                net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                                .append(Component.text("玩家当前不在线，正在更新其历史线路记录...", NamedTextColor.WHITE))
                                .build());

                UUID directUuid = tryParseUuid(targetInput);
                if (directUuid != null) {
                        updateOfflineRouteRecord(source, directUuid, targetInput, routeName, serverInfo);
                        return;
                }

                connectionManager.findPlayerUuidByName(targetInput)
                                .ifPresentOrElse(
                                                uuid -> updateOfflineRouteRecord(source, uuid, targetInput, routeName,
                                                                serverInfo),
                                                () -> sendAsyncMessage(source, Component.text()
                                                                .append(Component.text(" ✘ ", NamedTextColor.RED))
                                                                .append(Component.text("未找到玩家 " + targetInput
                                                                                + " 的历史线路记录，请确认名称是否正确或直接使用 UUID",
                                                                                net.kyori.adventure.text.format.TextColor
                                                                                                .color(0xFFAAAA)))
                                                                .build()));
        }

        private void updateOfflineRouteRecord(CommandSource source, UUID targetUuid, String targetName,
                        String routeName, ServerInfo serverInfo) {
                String operatorName = getSourceName(source);
                String resolvedName = targetName;
                if (resolvedName == null || tryParseUuid(resolvedName) != null) {
                        resolvedName = connectionManager.getLastKnownUsername(targetUuid)
                                        .orElse(resolvedName != null ? resolvedName : targetUuid.toString());
                }

                final String displayName = resolvedName;

                connectionManager.updateOfflineRoute(targetUuid, routeName, displayName, operatorName)
                                .whenComplete((success, error) -> {
                                        if (error != null || !Boolean.TRUE.equals(success)) {
                                                sendAsyncMessage(source, Component.text()
                                                                .append(Component.text(" ✘ ", NamedTextColor.RED))
                                                                .append(Component.text("更新线路记录失败，请检查控制台日志。",
                                                                                net.kyori.adventure.text.format.TextColor
                                                                                                .color(0xFFAAAA)))
                                                                .build());
                                                return;
                                        }

                                        sendAsyncMessage(source, Component.text()
                                                        .append(Component.text(" ✓ ", NamedTextColor.GREEN))
                                                        .append(Component.text("已将玩家 ", NamedTextColor.WHITE))
                                                        .append(Component.text(displayName,
                                                                        net.kyori.adventure.text.format.TextColor
                                                                                        .color(0x00FF88)))
                                                        .append(Component.text(" 的历史线路更新为 ", NamedTextColor.WHITE))
                                                        .append(Component.text("[" + routeName.toUpperCase() + "] ",
                                                                        net.kyori.adventure.text.format.TextColor
                                                                                        .color(0x00DDFF)))
                                                        .append(Component.text(serverInfo.getDescription(),
                                                                        net.kyori.adventure.text.format.TextColor
                                                                                        .color(0xAAFFFF)))
                                                        .append(Component.text("，玩家下次登录时将自动应用。", NamedTextColor.WHITE))
                                                        .build());
                                });
        }

        private void sendAsyncMessage(CommandSource source, Component message) {
                server.getScheduler().buildTask(plugin, () -> source.sendMessage(message)).schedule();
        }

        private String getSourceName(CommandSource source) {
                if (source instanceof Player player) {
                        return player.getUsername();
                }
                return "控制台";
        }

        private UUID tryParseUuid(String input) {
                try {
                        return UUID.fromString(input);
                } catch (IllegalArgumentException ignored) {
                        return null;
                }
        }
}
