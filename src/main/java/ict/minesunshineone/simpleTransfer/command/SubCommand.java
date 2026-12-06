package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;

import java.util.List;

/**
 * 子命令接口
 * 所有 /st 的子命令都需要实现此接口
 */
public interface SubCommand {

    void execute(CommandSource source, String[] args);

    default List<String> suggest(CommandSource source, String[] args) {
        return List.of();
    }

    default boolean hasPermission(CommandSource source) {
        return true;
    }

    String getName();

    default List<String> getAliases() {
        return List.of();
    }

    String getDescription();

    default String getUsage() {
        return "/st " + getName();
    }

    default boolean isAdminOnly() {
        return false;
    }

    default String getPermissionNode() {
        return isAdminOnly() ? "simpletransfer.admin" : null;
    }
}
