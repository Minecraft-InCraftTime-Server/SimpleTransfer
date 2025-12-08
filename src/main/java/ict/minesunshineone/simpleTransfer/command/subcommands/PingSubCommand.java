package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerLatencyMonitor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 延迟查看子命令
 * 显示玩家当前延迟状态和高级统计
 */
public class PingSubCommand extends AbstractSubCommand {

    public PingSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "ping";
    }

    @Override
    public String getDescription() {
        return "查看当前延迟状态";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) {
            sendError(source, "此命令只能由玩家执行！");
            return;
        }

        long ping = player.getPing();
        NamedTextColor pingColor = getPingColor(ping);
        boolean isHighPing = ping > configManager.getPingThreshold();

        sendEmpty(source);
        source.sendMessage(Component.text("延迟信息", COLOR_TITLE));
        sendEmpty(source);

        // 基本延迟信息
        sendKeyValue(source, "实时延迟: ", ping + "ms", pingColor);
        sendKeyValue(source, "阈值标准: ", configManager.getPingThreshold() + "ms", COLOR_WARNING);

        // 获取高级统计数据
        PlayerLatencyMonitor.LatencyStatistics stats = connectionManager.getLatencyStatistics(player.getUniqueId());

        if (stats != null && stats.sampleCount >= 3) {
            showAdvancedStatistics(source, stats);
        } else {
            showBasicStatus(source, isHighPing);
        }

        sendEmpty(source);

        // 如果延迟高，提供建议
        if (isHighPing || (stats != null && !"正常".equals(stats.alertStatus))) {
            showSuggestion(source);
        }
    }

    private void showAdvancedStatistics(CommandSource source, PlayerLatencyMonitor.LatencyStatistics stats) {
        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text("━━━ ", COLOR_MUTED))
                .append(Component.text("高级分析", COLOR_PRIMARY))
                .append(Component.text(" ━━━", COLOR_MUTED))
                .build());
        sendEmpty(source);

        // 统计数据
        sendKeyValue(source, "平均延迟: ", String.format("%.1fms", stats.avgPing), COLOR_SUCCESS);

        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_PRIMARY))
                .append(Component.text("延迟范围: ", NamedTextColor.WHITE))
                .append(Component.text(stats.minPing + "ms", NamedTextColor.GREEN))
                .append(Component.text(" ~ ", COLOR_MUTED))
                .append(Component.text(stats.maxPing + "ms",
                        stats.maxPing > 200 ? NamedTextColor.RED : NamedTextColor.YELLOW))
                .build());

        sendKeyValue(source, "标准差: ", String.format("±%.2fms", stats.stdDev), COLOR_WARNING);

        // 变异系数分析
        showCoefficientOfVariation(source, stats);

        // 百分位数分析
        sendEmpty(source);
        sendKeyValue(source, "P50 中位数: ", stats.p50 + "ms", COLOR_SUCCESS);
        sendKeyValue(source, "P95 分位数: ", stats.p95 + "ms",
                stats.p95 > 300 ? NamedTextColor.RED : COLOR_WARNING);
        sendKeyValue(source, "P99 分位数: ", stats.p99 + "ms",
                stats.p99 > 400 ? NamedTextColor.RED : COLOR_WARNING);
        sendKeyValue(source, "样本数量: ", stats.sampleCount + " 次", COLOR_MUTED);

        // 警告状态
        sendEmpty(source);
        showAlertStatus(source, stats);
    }

    private void showCoefficientOfVariation(CommandSource source,
            PlayerLatencyMonitor.LatencyStatistics stats) {
        NamedTextColor cvColor;
        String cvStatus;

        if (stats.avgPing < 80) {
            cvColor = stats.coefficientOfVariation < 0.30 ? NamedTextColor.GREEN
                    : stats.coefficientOfVariation < 0.60 ? NamedTextColor.YELLOW : NamedTextColor.RED;
            cvStatus = stats.coefficientOfVariation < 0.30 ? "优秀"
                    : stats.coefficientOfVariation < 0.60 ? "良好" : "波动";
        } else {
            cvColor = stats.coefficientOfVariation < 0.20 ? NamedTextColor.GREEN
                    : stats.coefficientOfVariation < 0.40 ? NamedTextColor.YELLOW : NamedTextColor.RED;
            cvStatus = stats.coefficientOfVariation < 0.20 ? "稳定"
                    : stats.coefficientOfVariation < 0.40 ? "一般" : "不稳定";
        }

        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_PRIMARY))
                .append(Component.text("变异系数: ", NamedTextColor.WHITE))
                .append(Component.text(String.format("%.2f%%", stats.coefficientOfVariation * 100), cvColor))
                .append(Component.text(" [", COLOR_MUTED))
                .append(Component.text(cvStatus, cvColor))
                .append(Component.text("]", COLOR_MUTED))
                .build());
    }

    private void showAlertStatus(CommandSource source, PlayerLatencyMonitor.LatencyStatistics stats) {
        net.kyori.adventure.text.format.TextColor alertColor = switch (stats.alertStatus) {
            case "正常" -> NamedTextColor.GREEN;
            case "警告" -> NamedTextColor.YELLOW;
            case "严重" -> NamedTextColor.RED;
            case "不稳定" -> COLOR_WARNING;
            default -> NamedTextColor.WHITE;
        };

        String alertIcon = switch (stats.alertStatus) {
            case "正常" -> "✓";
            case "警告" -> "⚠";
            case "严重" -> "✘";
            case "不稳定" -> "⚡";
            default -> "•";
        };

        source.sendMessage(Component.text()
                .append(Component.text(" " + alertIcon + " ", alertColor))
                .append(Component.text("连接状态: ", NamedTextColor.WHITE))
                .append(Component.text(stats.alertStatus, alertColor))
                .build());
    }

    private void showBasicStatus(CommandSource source, boolean isHighPing) {
        sendKeyValue(source, "连接状态: ", isHighPing ? "延迟较高" : "连接优秀",
                isHighPing ? NamedTextColor.RED : NamedTextColor.GREEN);

        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text(" ⓘ ", COLOR_MUTED))
                .append(Component.text("统计数据收集中，请稍后再查看高级分析", COLOR_MUTED))
                .build());
    }

    private void showSuggestion(CommandSource source) {
        source.sendMessage(Component.text()
                .append(Component.text(" ⚡ ", COLOR_WARNING))
                .append(Component.text("建议切换到延迟更低的线路", COLOR_WARNING))
                .build());
        source.sendMessage(Component.text()
                .append(Component.text("   └─ ", COLOR_MUTED))
                .append(Component.text("使用 ", COLOR_MUTED))
                .append(Component.text("/st list", COLOR_SUCCESS))
                .append(Component.text(" 查看所有线路", COLOR_MUTED))
                .build());
        sendEmpty(source);
    }
}
