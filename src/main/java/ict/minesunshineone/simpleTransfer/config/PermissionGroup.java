package ict.minesunshineone.simpleTransfer.config;

import java.util.List;

/**
 * 权限组配置
 */
public class PermissionGroup {
    private final String permission;
    private final String displayName;
    private final String description;
    private final List<String> servers;

    public PermissionGroup(String permission, String displayName, String description, List<String> servers) {
        this.permission = permission;
        this.displayName = displayName;
        this.description = description;
        this.servers = servers;
    }

    public String getPermission() {
        return permission;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public List<String> getServers() {
        return servers;
    }

    public boolean hasServer(String serverName) {
        return servers != null && servers.contains(serverName);
    }

    /**
     * 是否需要权限（权限为空或 null 表示无需权限）
     */
    public boolean requiresPermission() {
        return permission != null && !permission.isEmpty();
    }

    @Override
    public String toString() {
        String permStr = requiresPermission() ? permission : "无需权限";
        return String.format("%s (%s) - 可访问线路: %s", displayName, permStr, servers);
    }
}
