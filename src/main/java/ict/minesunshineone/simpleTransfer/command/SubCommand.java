package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;

import java.util.List;

/**
 * 子命令接口
 * 所有 /st 的子命令都需要实现此接口
 */
public interface SubCommand {

    /**
     * 执行子命令
     *
     * @param source 命令来源
     * @param args   参数（不包含子命令名）
     */
    void execute(CommandSource source, String[] args);

    /**
     * 获取命令补全建议
     *
     * @param source 命令来源
     * @param args   当前输入的参数
     * @return 补全建议列表
     */
    default List<String> suggest(CommandSource source, String[] args) {
        return List.of();
    }

    /**
     * 检查是否有权限执行此命令
     *
     * @param source 命令来源
     * @return 是否有权限
     */
    default boolean hasPermission(CommandSource source) {
        return true;
    }

    /**
     * 获取命令名称
     */
    String getName();

    /**
     * 获取命令描述（用于帮助信息）
     */
    String getDescription();

    /**
     * 获取命令用法
     */
    default String getUsage() {
        return "/st " + getName();
    }

    /**
     * 是否需要管理员权限
     */
    default boolean isAdminOnly() {
        return false;
    }

    /**
     * 所需权限节点（null 表示所有玩家可用）
     */
    default String getPermissionNode() {
        return isAdminOnly() ? "simpletransfer.admin" : null;
    }
}
