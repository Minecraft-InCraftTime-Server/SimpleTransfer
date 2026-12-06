package ict.minesunshineone.simpleTransfer.model;

import java.net.InetSocketAddress;
import java.util.Objects;

public class ServerInfo {
    private final String host;
    private final String normalizedHost;
    private final int port;
    private final String displayName;
    private final String description;
    private final String permission; // 需要的权限，为 null 或空表示无需权限
    private final InetSocketAddress unresolvedAddress;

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
        this.unresolvedAddress = (host != null && !host.isBlank() && port >= 0 && port <= 65535)
                ? InetSocketAddress.createUnresolved(host, port)
                : null;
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

    public InetSocketAddress toUnresolvedAddress() {
        return unresolvedAddress != null ? unresolvedAddress : InetSocketAddress.createUnresolved(host, port);
    }

    public boolean matchesAddress(InetSocketAddress address) {
        if (address == null || normalizedHost == null || address.getPort() != port) {
            return false;
        }
        String candidate = normalizeHost(address.getHostString());
        return normalizedHost.equals(candidate);
    }

    public static String normalizeHost(String host) {
        if (host == null) {
            return null;
        }
        int start = 0;
        int end = host.length();
        while (start < end && Character.isWhitespace(host.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(host.charAt(end - 1))) {
            end--;
        }
        while (end > start && host.charAt(end - 1) == '.') {
            end--;
        }
        if (start == 0 && end == host.length() && isLowerAscii(host)) {
            return host;
        }
        StringBuilder normalized = new StringBuilder(end - start);
        for (int offset = start; offset < end;) {
            int codePoint = host.codePointAt(offset);
            if (codePoint >= 'A' && codePoint <= 'Z') {
                normalized.append((char) (codePoint + ('a' - 'A')));
            } else if (codePoint < 128) {
                normalized.append((char) codePoint);
            } else {
                normalized.appendCodePoint(Character.toLowerCase(Character.toUpperCase(codePoint)));
            }
            offset += Character.charCount(codePoint);
        }
        return normalized.toString();
    }

    private static boolean isLowerAscii(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch >= 128 || (ch >= 'A' && ch <= 'Z')) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ServerInfo that)) {
            return false;
        }
        return port == that.port
                && Objects.equals(host, that.host)
                && Objects.equals(displayName, that.displayName)
                && Objects.equals(description, that.description)
                && Objects.equals(permission, that.permission);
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
