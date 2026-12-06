package ict.minesunshineone.simpleTransfer.model;

import java.util.Locale;
import java.util.Objects;

public class ServerInfo {
    private final String host;
    private final String normalizedHost;
    private final int port;
    private final String displayName;
    private final String description;
    private final String permission; // 需要的权限，为 null 或空表示无需权限

    public ServerInfo(String host, int port, String displayName, String description) {
        this(host, port, displayName, description, null);
    }

    public ServerInfo(String host, int port, String displayName, String description, String permission) {
        this.host = host;
        this.normalizedHost = normalizeHost(host);
        this.port = port;
        this.displayName = displayName;
        this.description = description;
        this.permission = permission;
    }

    public String getHost() {
        return host;
    }

    public String getNormalizedHost() {
        return normalizedHost;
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
        return permission != null && !permission.isBlank();
    }

    public static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        String trimmed = host.trim();
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '.') {
            end--;
        }
        if (end < trimmed.length()) {
            trimmed = trimmed.substring(0, end);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof ServerInfo that
                && port == that.port
                && Objects.equals(host, that.host)
                && Objects.equals(displayName, that.displayName)
                && Objects.equals(description, that.description)
                && Objects.equals(permission, that.permission));
    }

    @Override
    public int hashCode() {
        return Objects.hash(host, port, displayName, description, permission);
    }

    @Override
    public String toString() {
        return String.format("%s:%d (%s)", host, port, description);
    }
}
