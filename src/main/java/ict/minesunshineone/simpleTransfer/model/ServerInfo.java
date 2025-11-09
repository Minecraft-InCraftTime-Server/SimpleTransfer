package ict.minesunshineone.simpleTransfer.model;

public class ServerInfo {
    private final String host;
    private final int port;
    private final String displayName;
    private final String description;
    private final String permission; // 需要的权限，为 null 表示无需权限

    public ServerInfo(String host, int port, String displayName, String description) {
        this(host, port, displayName, description, null);
    }

    public ServerInfo(String host, int port, String displayName, String description, String permission) {
        this.host = host;
        this.port = port;
        this.displayName = displayName;
        this.description = description;
        this.permission = permission;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public String getPermission() {
        return permission;
    }

    public boolean requiresPermission() {
        return permission != null && !permission.isEmpty();
    }

    @Override
    public String toString() {
        return String.format("%s:%d (%s)", host, port, description);
    }
}
