package ict.minesunshineone.simpleTransfer.message;

import ict.minesunshineone.simpleTransfer.connection.TransferService;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

public final class Messages {
    public static final TextColor ACCENT = TextColor.color(0x53D6E7);
    public static final TextColor SUCCESS = TextColor.color(0x75E3B1);
    public static final TextColor MUTED = TextColor.color(0x91A9C1);

    private Messages() {
    }

    public static Component line(Component content) {
        return Component.text("ST › ", ACCENT).append(content);
    }

    public static void send(Audience audience, String message, TextColor color) {
        audience.sendMessage(line(Component.text(message, color)));
    }

    public static Component action(String label, String command, String description) {
        return Component.text("[" + label + "]", ACCENT)
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Component.text(description, NamedTextColor.WHITE)));
    }

    public static String transferResult(TransferService.Result result) {
        return switch (result) {
            case SUBMITTED -> "已提交线路切换请求，等待客户端重连。";
            case ALREADY_CONNECTED -> "你已在这条线路，无需再次切换。";
            case BUSY -> "当前无法再次切换，请稍候再试。";
            case UNSUPPORTED -> "客户端不满足切换要求：需要 Java 版 1.20.5+，暂不支持 Bedrock。";
            case DENIED -> "你没有这条线路的权限，请选择其他可用线路。";
            case UNAVAILABLE -> "这条线路已不可用，或玩家已离线。";
            case FAILED -> "未能发起线路切换，请稍后重试；仍有问题请联系管理员。";
        };
    }
}
