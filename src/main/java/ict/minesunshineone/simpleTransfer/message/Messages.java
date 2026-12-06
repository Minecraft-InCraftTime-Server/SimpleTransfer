package ict.minesunshineone.simpleTransfer.message;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.Arrays;
import java.util.List;

/**
 * SimpleTransfer 统一视觉设计系统与组件工厂
 */
public final class Messages {

    // ========== 品牌与语义色板（保留公开常量名以兼容外部调用方） ==========
    public static final TextColor ACCENT = TextColor.color(0x38BDF8);          // 品牌主色：晴空青
    public static final TextColor BRAND_SECONDARY = TextColor.color(0x818CF8); // 品牌辅色：柔和靛蓝
    public static final TextColor SUCCESS = TextColor.color(0x34D399);         // 成功/极佳：翡翠绿
    public static final TextColor WARNING = TextColor.color(0xFBBF24);         // 警告/良好：暖琥珀
    public static final TextColor DANGER = TextColor.color(0xF87171);          // 错误/偏高：珊瑚红
    public static final TextColor INFO = TextColor.color(0x7DD3FC);            // 技术信息：冰蓝
    public static final TextColor TEXT_PRIMARY = TextColor.color(0xF1F5F9);    // 主正文：柔白
    public static final TextColor TEXT_SECONDARY = TextColor.color(0xCBD5E1);  // 次正文：冷浅灰
    public static final TextColor MUTED = TextColor.color(0x64748B);           // 元信息：板岩灰
    public static final TextColor CHROME = TextColor.color(0x334155);          // 分隔线/括号：深板岩

    private static final Component PREFIX = Component.text()
            .append(Component.text("ST", ACCENT, TextDecoration.BOLD))
            .append(Component.text(" › ", CHROME))
            .build();
    private static final Component DIVIDER = Component.text("━━━━━━━━━━━━━━━━━━━━━━━━━━━━", CHROME);

    private Messages() {
    }

    // ========== 基础消息方法（向后兼容） ==========

    public static Component line(Component content) {
        return Component.text().append(PREFIX).append(content).build();
    }

    public static void send(Audience audience, String message, TextColor color) {
        audience.sendMessage(line(Component.text(message, color != null ? color : TEXT_PRIMARY)));
    }

    public static Component action(String label, String command, String description) {
        return pill(label, command, tooltip(
                Component.text(description, TEXT_PRIMARY),
                Component.text("点击执行: ", MUTED).append(Component.text(command, ACCENT))), ACCENT);
    }

    // ========== 布局与交互组件 ==========

    public static boolean isInteractive(CommandSource source) {
        return source instanceof Player;
    }

    public static Component header(String title) {
        return header(title, null);
    }

    public static Component header(String title, String subtitle) {
        TextComponent.Builder builder = Component.text()
                .append(Component.text("━━ ", CHROME))
                .append(Component.text("ST", ACCENT, TextDecoration.BOLD))
                .append(Component.text(" · ", MUTED))
                .append(Component.text(title, TEXT_PRIMARY, TextDecoration.BOLD));
        if (subtitle != null && !subtitle.isBlank()) {
            builder.append(Component.text(" (", CHROME))
                    .append(Component.text(subtitle, MUTED))
                    .append(Component.text(")", CHROME));
        }
        return builder.append(Component.text(" ━━━━━━", CHROME)).build();
    }

    public static Component divider() {
        return DIVIDER;
    }

    public static Component section(String title) {
        return section(title, null);
    }

    public static Component section(String title, String meta) {
        TextComponent.Builder builder = Component.text()
                .append(Component.text(" ▸ ", ACCENT))
                .append(Component.text(title, TEXT_SECONDARY, TextDecoration.BOLD));
        if (meta != null && !meta.isBlank()) {
            builder.append(Component.text("  " + meta, MUTED));
        }
        return builder.build();
    }

    public static Component kv(String key, Component value) {
        return Component.text()
                .append(Component.text("   " + key + " ", MUTED))
                .append(value)
                .build();
    }

    public static Component kv(String key, String value, TextColor valueColor) {
        return kv(key, Component.text(value != null ? value : "-", valueColor));
    }

    public static Component badge(String label, TextColor color) {
        return Component.text()
                .append(Component.text("[", CHROME))
                .append(Component.text(label, color))
                .append(Component.text("]", CHROME))
                .build();
    }

    public static Component statusDot(boolean active, String onLabel, String offLabel) {
        return active
                ? Component.text("● " + onLabel, SUCCESS)
                : Component.text("○ " + offLabel, DANGER);
    }

    public static Component pill(String label, String runCommand, String hoverText, TextColor color) {
        return pill(label, runCommand, tooltip(
                Component.text(hoverText, TEXT_PRIMARY),
                Component.text("点击执行 " + runCommand, color)), color);
    }

    public static Component pill(String label, String runCommand, Component hover, TextColor color) {
        return badge(label, color)
                .clickEvent(ClickEvent.runCommand(runCommand))
                .hoverEvent(HoverEvent.showText(hover));
    }

    public static Component suggestPill(String label, String suggestCommand, String hoverText, TextColor color) {
        return suggestPill(label, suggestCommand, tooltip(
                Component.text(hoverText, TEXT_PRIMARY),
                Component.text("点击填充 " + suggestCommand, color)), color);
    }

    public static Component suggestPill(String label, String suggestCommand, Component hover, TextColor color) {
        return badge(label, color)
                .clickEvent(ClickEvent.suggestCommand(suggestCommand))
                .hoverEvent(HoverEvent.showText(hover));
    }

    public static Component tooltip(Component... lines) {
        return lines == null ? Component.empty() : tooltip(Arrays.asList(lines));
    }

    public static Component tooltip(List<Component> lines) {
        TextComponent.Builder builder = Component.text();
        boolean first = true;
        for (Component line : lines) {
            if (line == null) {
                continue;
            }
            if (!first) {
                builder.append(Component.newline());
            }
            builder.append(line);
            first = false;
        }
        return builder.build();
    }

    /**
     * 底部快捷操作栏：玩家渲染可点击胶囊，控制台降级为可读命令提示
     */
    public static void sendActionBar(CommandSource source, List<Component> actions, String consoleHint) {
        if (isInteractive(source)) {
            if (actions == null || actions.isEmpty()) {
                return;
            }
            TextComponent.Builder bar = Component.text().append(Component.text("  "));
            for (int i = 0; i < actions.size(); i++) {
                if (i > 0) {
                    bar.append(Component.text("  "));
                }
                bar.append(actions.get(i));
            }
            source.sendMessage(bar.build());
        } else if (consoleHint != null && !consoleHint.isBlank()) {
            source.sendMessage(Component.text("  提示: ", MUTED).append(Component.text(consoleHint, TEXT_SECONDARY)));
        }
    }

    // ========== 语义单行提示 ==========

    public static Component successLine(String message) {
        return line(Component.text("✓ ", SUCCESS).append(Component.text(message, TEXT_PRIMARY)));
    }

    public static Component warnLine(String message) {
        return line(Component.text("⚠ ", WARNING).append(Component.text(message, WARNING)));
    }

    public static Component errorLine(String message) {
        return line(Component.text("✘ ", DANGER).append(Component.text(message, DANGER)));
    }

    public static Component infoLine(String message) {
        return line(Component.text("ⓘ ", INFO).append(Component.text(message, TEXT_SECONDARY)));
    }

    public static void sendUsageError(CommandSource source, String message, String usage, String suggestCommand) {
        source.sendMessage(errorLine(message));
        Component usageComponent = Component.text(usage, INFO);
        if (isInteractive(source) && suggestCommand != null) {
            usageComponent = usageComponent
                    .clickEvent(ClickEvent.suggestCommand(suggestCommand))
                    .hoverEvent(HoverEvent.showText(tooltip(
                            Component.text("点击填充命令模板", TEXT_PRIMARY),
                            Component.text(suggestCommand, ACCENT))));
        }
        source.sendMessage(Component.text("   用法: ", MUTED).append(usageComponent));
    }

    // ========== 延迟分级与可视化 ==========

    public static TextColor pingColor(long ping) {
        if (ping < 0) {
            return MUTED;
        }
        return ping < 50 ? SUCCESS : ping < 120 ? WARNING : DANGER;
    }

    public static String pingTier(long ping) {
        if (ping < 0) {
            return "测量中";
        }
        if (ping < 50) {
            return "极佳";
        }
        if (ping < 120) {
            return "良好";
        }
        return ping < 200 ? "偏高" : "拥堵";
    }

    public static String formatPing(long ping) {
        return ping < 0 ? "测量中..." : ping + "ms";
    }

    public static Component signalBar(long ping) {
        if (ping < 0) {
            return Component.text("▯▯▯▯▯", MUTED);
        }
        if (ping < 50) {
            return Component.text("▮▮▮▮▮", SUCCESS);
        }
        if (ping < 90) {
            return Component.text("▮▮▮▮", SUCCESS).append(Component.text("▯", CHROME));
        }
        if (ping < 120) {
            return Component.text("▮▮▮", WARNING).append(Component.text("▯▯", CHROME));
        }
        if (ping < 200) {
            return Component.text("▮▮", DANGER).append(Component.text("▯▯▯", CHROME));
        }
        return Component.text("▮", DANGER).append(Component.text("▯▯▯▯", CHROME));
    }

    // ========== 转移结果反馈与语义徽章 ==========

    public static String transferResult(TransferService.Result result) {
        return switch (result) {
            case SUBMITTED -> "已提交线路切换请求，等待客户端重连。";
            case ALREADY_CONNECTED -> "你已在这条线路，无需再次切换。";
            case BUSY -> "当前有转移正在进行或处于冷却期，请稍候再试。";
            case UNSUPPORTED -> "客户端不满足切换要求：需要 Java 版 1.20.5+，暂不支持 Bedrock。";
            case DENIED -> "你没有这条线路的权限，请选择其他可用线路。";
            case UNAVAILABLE -> "这条线路已不可用，或玩家已离线。";
            case FAILED -> "未能发起线路切换，请稍后重试；仍有问题请联系管理员。";
        };
    }

    public static String adminTransferResult(String targetPlayerName, TransferService.Result result) {
        return switch (result) {
            case SUBMITTED -> "已向 " + targetPlayerName + " 提交线路切换请求，等待客户端重连。";
            case ALREADY_CONNECTED -> "玩家 " + targetPlayerName + " 已位于目标线路，无需重复切换。";
            case BUSY -> "玩家 " + targetPlayerName + " 当前处于转移中或冷却期，请稍后再试。";
            case UNSUPPORTED -> "玩家 " + targetPlayerName + " 的客户端不支持转移（需 Java 1.20.5+，暂不支持 Bedrock）。";
            case DENIED -> "玩家 " + targetPlayerName + " 缺少目标线路所需的访问权限。";
            case UNAVAILABLE -> "目标线路不可用，或玩家 " + targetPlayerName + " 已离线。";
            case FAILED -> "向玩家 " + targetPlayerName + " 发起转移失败，请检查代理端日志。";
        };
    }

    public static Component transferResultBadge(TransferService.Result result) {
        if (result == null) {
            return badge("未知", MUTED);
        }
        return switch (result) {
            case SUBMITTED -> badge("✓ 预检通过", SUCCESS);
            case ALREADY_CONNECTED -> badge("● 已在该线路", INFO);
            case BUSY -> badge("⚠ 转移中/冷却", WARNING);
            case UNSUPPORTED -> badge("✘ 版本不支持", DANGER);
            case DENIED -> badge("✘ 缺少权限", DANGER);
            case UNAVAILABLE -> badge("✘ 线路不可用", DANGER);
            case FAILED -> badge("✘ 提交失败", DANGER);
        };
    }

    /**
     * 统一渲染玩家游戏内主动切线的非 SUBMITTED 结果反馈与后续快捷操作
     */
    public static void sendPlayerSwitchFeedback(Player player, String routeName, TransferService.Result result) {
        switch (result) {
            case SUBMITTED -> { }
            case ALREADY_CONNECTED -> {
                player.sendMessage(infoLine(transferResult(result)));
                sendActionBar(player, List.of(
                        pill("切换其他线路", "/st list", "浏览并切换到其他优化线路", ACCENT),
                        pill("查看延迟", "/st ping", "查看当前线路实时延迟与统计", SUCCESS)), null);
            }
            case BUSY, FAILED -> {
                player.sendMessage(warnLine(transferResult(result)));
                sendActionBar(player, List.of(
                        pill("重试切换", "/st switch " + routeName, "重新尝试切换到 " + routeName, WARNING),
                        pill("可用线路", "/st list", "查看其他可用线路", ACCENT)), null);
            }
            case DENIED, UNAVAILABLE -> {
                player.sendMessage(errorLine(transferResult(result)));
                sendActionBar(player, List.of(
                        pill("查看可用线路", "/st list", "重新选择有权限的可用线路", ACCENT)), null);
            }
            case UNSUPPORTED -> player.sendMessage(errorLine(transferResult(result)));
        }
    }
}
