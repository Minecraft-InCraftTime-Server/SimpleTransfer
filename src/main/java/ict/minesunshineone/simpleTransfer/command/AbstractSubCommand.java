package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

/**
 * 子命令基类
 * 提供通用工具方法
 */
public abstract class AbstractSubCommand implements SubCommand {

    protected final ConfigManager configManager;
    protected final PlayerConnectionManager connectionManager;

    // 常用颜色常量
    protected static final TextColor COLOR_PRIMARY = TextColor.color(0x00DDFF);
    protected static final TextColor COLOR_SUCCESS = TextColor.color(0x00FF88);
    protected static final TextColor COLOR_WARNING = TextColor.color(0xFFDD00);
    protected static final TextColor COLOR_ERROR = TextColor.color(0xFFAAAA);
    protected static final TextColor COLOR_INFO = TextColor.color(0xAAFFFF);
    protected static final TextColor COLOR_MUTED = TextColor.color(0xAAAAAA);
    protected static final TextColor COLOR_TITLE = TextColor.color(0x00FFFF);

    protected AbstractSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        this.configManager = configManager;
        this.connectionManager = connectionManager;
    }

    // ========== 消息构建工具方法 ==========

    /**
     * 发送带箭头前缀的消息
     */
    protected void sendPrefixed(CommandSource source, String text, TextColor color) {
        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_PRIMARY))
                .append(Component.text(text, color))
                .build());
    }

    /**
     * 发送带箭头前缀的键值对消息
     */
    protected void sendKeyValue(CommandSource source, String key, String value, TextColor valueColor) {
        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_PRIMARY))
                .append(Component.text(key, NamedTextColor.WHITE))
                .append(Component.text(value, valueColor))
                .build());
    }

    /**
     * 发送错误消息
     */
    protected void sendError(CommandSource source, String message) {
        source.sendMessage(Component.text()
                .append(Component.text(" ✘ ", NamedTextColor.RED))
                .append(Component.text(message, COLOR_ERROR))
                .build());
    }

    /**
     * 发送成功消息
     */
    protected void sendSuccess(CommandSource source, String message) {
        source.sendMessage(Component.text()
                .append(Component.text(" ✓ ", NamedTextColor.GREEN))
                .append(Component.text(message, COLOR_SUCCESS))
                .build());
    }

    /**
     * 发送空行
     */
    protected void sendEmpty(CommandSource source) {
        source.sendMessage(Component.text(" "));
    }

    /**
     * 发送标题
     */
    protected void sendTitle(CommandSource source, String title) {
        source.sendMessage(Component.text()
                .append(Component.text("✦ ", NamedTextColor.GOLD))
                .append(Component.text(title, COLOR_TITLE))
                .build());
    }

    /**
     * 获取延迟颜色
     */
    protected NamedTextColor getPingColor(long ping) {
        if (ping < 50) {
            return NamedTextColor.GREEN;
        } else if (ping < configManager.getPingThreshold()) {
            return NamedTextColor.YELLOW;
        } else {
            return NamedTextColor.RED;
        }
    }

    /**
     * 检查是否为管理员
     */
    protected boolean isAdmin(CommandSource source) {
        return source.hasPermission("simpletransfer.admin");
    }

    @Override
    public boolean hasPermission(CommandSource source) {
        if (isAdminOnly()) {
            return isAdmin(source);
        }
        return true;
    }
}
