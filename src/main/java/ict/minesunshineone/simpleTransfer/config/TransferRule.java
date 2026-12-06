package ict.minesunshineone.simpleTransfer.config;

import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 自动转移规则（构造时预编译所有条件与动作，避免登录热路径重复解析与内存分配）
 */
public class TransferRule {
    private static final int DEFAULT_PORT = 25565;

    private final boolean enabled;
    private final String name;
    private final Map<String, Object> conditions;
    private final Map<String, Object> action;
    private final Logger logger;
    private final boolean debugMode;

    private final boolean hasUnknownCondition;
    private final Boolean expectedHasHistory;
    private final Set<UUID> expectedUuids;
    private final HostnameMatcher hostnameMatcher;
    private final ValueMatcher countryMatcher;
    private final ValueMatcher provinceMatcher;
    private final ValueMatcher ispMatcher;

    private final String resolvedAction;
    private final String rejectReason;

    public TransferRule(boolean enabled, String name, Map<String, Object> conditions, Map<String, Object> action,
            Logger logger, boolean debugMode) {
        this.enabled = enabled;
        this.name = name != null ? name : "未命名规则";
        this.conditions = copyConditions(conditions);
        this.action = action == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(action));
        this.logger = logger;
        this.debugMode = debugMode;

        boolean unknown = false;
        Boolean hasHistory = null;
        Set<UUID> uuids = null;
        HostnameMatcher hostname = null;
        ValueMatcher country = null;
        ValueMatcher province = null;
        ValueMatcher isp = null;

        for (Map.Entry<String, Object> entry : this.conditions.entrySet()) {
            Object value = entry.getValue();
            switch (entry.getKey()) {
                case "has_history" -> {
                    if (value instanceof Boolean b) {
                        hasHistory = b;
                    } else {
                        unknown = true;
                    }
                }
                case "uuid" -> uuids = compileUuids(value);
                case "hostname" -> hostname = HostnameMatcher.compile(value == null ? null : value.toString());
                case "country" -> country = ValueMatcher.compile(value == null ? null : value.toString());
                case "province" -> province = ValueMatcher.compile(value == null ? null : value.toString());
                case "isp" -> isp = ValueMatcher.compile(value == null ? null : value.toString());
                default -> unknown = true;
            }
        }

        this.hasUnknownCondition = unknown;
        this.expectedHasHistory = hasHistory;
        this.expectedUuids = uuids;
        this.hostnameMatcher = hostname;
        this.countryMatcher = country;
        this.provinceMatcher = province;
        this.ispMatcher = isp;

        if (this.action.containsKey("transfer")) {
            this.resolvedAction = this.action.get("transfer") instanceof String s ? s : null;
            this.rejectReason = null;
        } else if (this.action.containsKey("reject")) {
            Object reason = this.action.get("reject");
            this.resolvedAction = "REJECT";
            this.rejectReason = reason != null ? reason.toString() : "不满足转移条件";
        } else {
            this.resolvedAction = null;
            this.rejectReason = null;
        }
    }

    private static Map<String, Object> copyConditions(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(raw.size());
        raw.forEach((k, v) -> copy.put(k,
                v instanceof List<?> list ? Collections.unmodifiableList(new ArrayList<>(list)) : v));
        return Collections.unmodifiableMap(copy);
    }

    public boolean isEnabled() { return enabled; }
    public String getName() { return name; }
    public Map<String, Object> getConditions() { return conditions; }
    public Map<String, Object> getAction() { return action; }
    public String executeAction() { return resolvedAction; }
    public String getRejectReason() { return rejectReason; }

    public enum Match { YES, NO, GEO_UNAVAILABLE }

    public boolean matches(PlayerContext context) {
        return evaluate(context) == Match.YES;
    }

    public Match evaluate(PlayerContext context) {
        if (!enabled || hasUnknownCondition || context == null
                || (expectedHasHistory != null && context.hasHistory() != expectedHasHistory)
                || (expectedUuids != null && (context.getUuid() == null || !expectedUuids.contains(context.getUuid())))
                || (hostnameMatcher != null && !hostnameMatcher.matches(context.getVirtualHost(), context.getPort(),
                        debugMode ? logger : null, name))) {
            return Match.NO;
        }
        if (context.geoUnavailable && (countryMatcher != null || provinceMatcher != null || ispMatcher != null)) {
            return Match.GEO_UNAVAILABLE;
        }
        return (countryMatcher == null || countryMatcher.matches(context.getCountry()))
                && (provinceMatcher == null || provinceMatcher.matches(context.getProvince()))
                && (ispMatcher == null || ispMatcher.matches(context.getIsp())) ? Match.YES : Match.NO;
    }

    private static List<String> splitPipe(String input) {
        List<String> parts = new ArrayList<>(4);
        int start = 0;
        while (start <= input.length()) {
            int idx = input.indexOf('|', start);
            if (idx < 0) {
                parts.add(input.substring(start));
                break;
            }
            parts.add(input.substring(start, idx));
            start = idx + 1;
        }
        while (parts.size() > 1 && parts.get(parts.size() - 1).isEmpty()) {
            parts.remove(parts.size() - 1);
        }
        return parts;
    }

    private static Set<UUID> compileUuids(Object expected) {
        if (expected == null) {
            return Set.of();
        }
        Set<UUID> parsed = new HashSet<>();
        Iterable<?> items = expected instanceof List<?> list ? list : splitPipe(expected.toString());
        for (Object item : items) {
            if (item == null) {
                continue;
            }
            String token = item.toString().trim();
            if (!token.isEmpty()) {
                try {
                    parsed.add(UUID.fromString(token));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return Set.copyOf(parsed);
    }

    private record ValueMatcher(boolean negate, Set<String> values) {
        static ValueMatcher compile(String expected) {
            if (expected == null) {
                return new ValueMatcher(false, null);
            }
            boolean negate = expected.startsWith("!");
            String pattern = negate ? expected.substring(1) : expected;
            Set<String> set = pattern.indexOf('|') >= 0 ? Set.copyOf(splitPipe(pattern)) : Set.of(pattern);
            return new ValueMatcher(negate, set);
        }

        boolean matches(String actual) {
            if (actual == null || values == null) {
                return false;
            }
            boolean matched = values.contains(actual);
            return negate ? !matched : matched;
        }
    }

    private record HostPort(String host, int port) {
    }

    private record HostnameMatcher(String rawPattern, boolean negate, HostPort[] targets) {
        static HostnameMatcher compile(String expected) {
            if (expected == null) {
                return new HostnameMatcher(null, false, new HostPort[0]);
            }
            boolean negate = expected.startsWith("!");
            String body = negate ? expected.substring(1) : expected;
            Set<HostPort> parsed = new LinkedHashSet<>();
            for (String token : body.indexOf('|') >= 0 ? splitPipe(body) : List.of(body)) {
                String trimmed = token.trim();
                if (!trimmed.isEmpty()) {
                    HostPort hostPort = parseHostPort(trimmed);
                    if (hostPort != null) {
                        parsed.add(hostPort);
                    }
                }
            }
            return new HostnameMatcher(expected, negate, parsed.toArray(HostPort[]::new));
        }

        private static HostPort parseHostPort(String trimmed) {
            if (trimmed.startsWith("[")) {
                int close = trimmed.indexOf(']');
                if (close <= 1) {
                    return null;
                }
                String host = ServerInfo.normalizeHost(trimmed.substring(1, close));
                if (close + 1 == trimmed.length()) {
                    return new HostPort(host, DEFAULT_PORT);
                }
                if (trimmed.charAt(close + 1) == ':') {
                    int port = parsePort(trimmed.substring(close + 2).trim());
                    return port >= 0 ? new HostPort(host, port) : null;
                }
                return null;
            }
            int firstColon = trimmed.indexOf(':');
            if (firstColon < 0 || firstColon != trimmed.lastIndexOf(':')) {
                return new HostPort(ServerInfo.normalizeHost(trimmed), DEFAULT_PORT);
            }
            int port = parsePort(trimmed.substring(firstColon + 1).trim());
            return port >= 0 ? new HostPort(ServerInfo.normalizeHost(trimmed.substring(0, firstColon)), port) : null;
        }

        private static int parsePort(String portStr) {
            try {
                int port = Integer.parseInt(portStr);
                return (port >= 0 && port <= 65535) ? port : -1;
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }

        boolean matches(String actualHost, int actualPort, Logger debugLogger, String ruleName) {
            if (rawPattern == null || actualHost == null) {
                return false;
            }
            String normalizedActual = ServerInfo.normalizeHost(actualHost);
            boolean matched = false;
            for (HostPort target : targets) {
                if (target.port == actualPort && target.host.equals(normalizedActual)) {
                    matched = true;
                    break;
                }
            }
            boolean finalResult = negate ? !matched : matched;
            if (debugLogger != null) {
                debugLogger.info(
                        "[Rule Debug] Hostname Check: Rule='{}' (Pattern='{}'), Actual='{}:{}', MatchRaw={}, Negate={}, Final={}",
                        ruleName, rawPattern, actualHost, actualPort, matched, negate, finalResult);
            }
            return finalResult;
        }
    }

    /**
     * 玩家上下文信息
     */
    public static class PlayerContext {
        private final String country;
        private final String province;
        private final String isp;
        private final boolean hasHistory;
        private final UUID uuid;
        private final String virtualHost;
        private final int port;
        private final boolean geoUnavailable;

        public PlayerContext(String country, String province, String isp, boolean hasHistory, UUID uuid,
                String virtualHost, int port) {
            this(country, province, isp, hasHistory, uuid, virtualHost, port, false);
        }

        public PlayerContext(String country, String province, String isp, boolean hasHistory, UUID uuid,
                String virtualHost, int port, boolean geoUnavailable) {
            this.geoUnavailable = geoUnavailable;
            this.country = country;
            this.province = province;
            this.isp = isp;
            this.hasHistory = hasHistory;
            this.uuid = uuid;
            this.virtualHost = virtualHost;
            this.port = port;
        }

        public PlayerContext(String country, String province, String isp, boolean hasHistory, UUID uuid,
                String virtualHost) {
            this(country, province, isp, hasHistory, uuid, virtualHost, DEFAULT_PORT);
        }

        public String getCountry() { return country; }
        public String getProvince() { return province; }
        public String getIsp() { return isp; }
        public boolean hasHistory() { return hasHistory; }
        public UUID getUuid() { return uuid; }
        public String getVirtualHost() { return virtualHost; }
        public int getPort() { return port; }
    }
}
