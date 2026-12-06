package ict.minesunshineone.simpleTransfer.config;

import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 自动转移规则（构造时预编译所有匹配条件与动作，避免登录热路径重复解析与内存分配）
 */
public class TransferRule {
    private static final int DEFAULT_PORT = 25565;

    private final boolean enabled;
    private final String name;
    private final Map<String, Object> conditions;
    private final Map<String, Object> action;
    private final Logger logger;
    private final boolean debugMode;

    // 预编译条件（按开销从低到高短路评估）
    private final boolean hasUnknownCondition;
    private final Boolean expectedHasHistory;
    private final UuidMatcher uuidMatcher;
    private final HostnameMatcher hostnameMatcher;
    private final ValueMatcher countryMatcher;
    private final ValueMatcher provinceMatcher;
    private final ValueMatcher ispMatcher;

    // 预编译动作
    private final String resolvedAction;
    private final String rejectReason;
    private final String actionType;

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
        UuidMatcher compiledUuid = null;
        HostnameMatcher compiledHostname = null;
        ValueMatcher compiledCountry = null;
        ValueMatcher compiledProvince = null;
        ValueMatcher compiledIsp = null;

        for (Map.Entry<String, Object> entry : this.conditions.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            switch (key) {
                case "has_history" -> {
                    if (value instanceof Boolean boolVal) {
                        hasHistory = boolVal;
                    } else {
                        unknown = true;
                    }
                }
                case "uuid" -> compiledUuid = UuidMatcher.compile(value);
                case "hostname" -> compiledHostname = HostnameMatcher.compile(value == null ? null : value.toString());
                case "country" -> compiledCountry = ValueMatcher.compile(value == null ? null : value.toString());
                case "province" -> compiledProvince = ValueMatcher.compile(value == null ? null : value.toString());
                case "isp" -> compiledIsp = ValueMatcher.compile(value == null ? null : value.toString());
                default -> unknown = true;
            }
        }

        this.hasUnknownCondition = unknown;
        this.expectedHasHistory = hasHistory;
        this.uuidMatcher = compiledUuid;
        this.hostnameMatcher = compiledHostname;
        this.countryMatcher = compiledCountry;
        this.provinceMatcher = compiledProvince;
        this.ispMatcher = compiledIsp;

        if (this.action.containsKey("transfer")) {
            Object target = this.action.get("transfer");
            this.resolvedAction = target instanceof String str ? str : null;
            this.rejectReason = null;
            this.actionType = "transfer";
        } else if (this.action.containsKey("skip")) {
            this.resolvedAction = null;
            this.rejectReason = null;
            this.actionType = "skip";
        } else if (this.action.containsKey("reject")) {
            Object reason = this.action.get("reject");
            this.resolvedAction = "REJECT";
            this.rejectReason = reason != null ? reason.toString() : "不满足转移条件";
            this.actionType = "reject";
        } else {
            this.resolvedAction = null;
            this.rejectReason = null;
            this.actionType = "none";
        }
    }

    private static Map<String, Object> copyConditions(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(raw.size());
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof List<?> list) {
                List<Object> safeList = new ArrayList<>(list.size());
                safeList.addAll(list);
                copy.put(entry.getKey(), Collections.unmodifiableList(safeList));
            } else {
                copy.put(entry.getKey(), value);
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getName() {
        return name;
    }

    public Map<String, Object> getConditions() {
        return conditions;
    }

    public Map<String, Object> getAction() {
        return action;
    }

    public String getActionType() {
        return actionType;
    }

    public boolean isRejectAction() {
        return "reject".equals(actionType);
    }

    public boolean isSkipAction() {
        return "skip".equals(actionType);
    }

    /**
     * 检查规则是否匹配
     *
     * @param context 玩家上下文信息
     * @return 是否匹配
     */
    public boolean matches(PlayerContext context) {
        if (!enabled || hasUnknownCondition || context == null) {
            return false;
        }
        if (expectedHasHistory != null && context.hasHistory() != expectedHasHistory) {
            return false;
        }
        if (uuidMatcher != null && !uuidMatcher.matches(context.getUuid())) {
            return false;
        }
        if (countryMatcher != null && !countryMatcher.matches(context.getCountry())) {
            return false;
        }
        if (provinceMatcher != null && !provinceMatcher.matches(context.getProvince())) {
            return false;
        }
        if (ispMatcher != null && !ispMatcher.matches(context.getIsp())) {
            return false;
        }
        if (hostnameMatcher != null) {
            boolean result = hostnameMatcher.matches(context.getVirtualHost(), context.getPort(),
                    debugMode ? logger : null, name);
            if (!result) {
                return false;
            }
        }
        return true;
    }

    /**
     * 执行规则动作
     *
     * @return 要转移的线路名称；reject 返回 "REJECT"；skip 或无动作返回 null
     */
    public String executeAction() {
        return resolvedAction;
    }

    /**
     * 获取 reject 动作的拒绝理由
     *
     * @return 拒绝理由，如果不是 reject 动作则返回 null
     */
    public String getRejectReason() {
        return rejectReason;
    }

    private static List<String> splitPipe(String input) {
        List<String> parts = new ArrayList<>(4);
        int start = 0;
        int len = input.length();
        while (start <= len) {
            int idx = input.indexOf('|', start);
            if (idx < 0) {
                parts.add(input.substring(start));
                break;
            }
            parts.add(input.substring(start, idx));
            start = idx + 1;
        }
        // 与 String.split("\\|") 一致，移除末尾空串（但保留单元素）
        while (parts.size() > 1 && parts.get(parts.size() - 1).isEmpty()) {
            parts.remove(parts.size() - 1);
        }
        return parts;
    }

    private static final class ValueMatcher {
        private final boolean negate;
        private final String singleValue;
        private final Set<String> values;

        private ValueMatcher(boolean negate, String singleValue, Set<String> values) {
            this.negate = negate;
            this.singleValue = singleValue;
            this.values = values;
        }

        static ValueMatcher compile(String expected) {
            if (expected == null) {
                return new ValueMatcher(false, null, null);
            }
            boolean negate = expected.startsWith("!");
            String pattern = negate ? expected.substring(1) : expected;
            if (pattern.indexOf('|') >= 0) {
                List<String> parts = splitPipe(pattern);
                if (parts.size() == 1) {
                    return new ValueMatcher(negate, parts.get(0), null);
                }
                return new ValueMatcher(negate, null, Set.copyOf(parts));
            }
            return new ValueMatcher(negate, pattern, null);
        }

        boolean matches(String actual) {
            if (actual == null || (singleValue == null && values == null)) {
                return false;
            }
            boolean matched = values != null ? values.contains(actual) : singleValue.equals(actual);
            return negate ? !matched : matched;
        }
    }

    private static final class UuidMatcher {
        private final Set<UUID> uuids;
        private final Set<String> rawLowerFallback;

        private UuidMatcher(Set<UUID> uuids, Set<String> rawLowerFallback) {
            this.uuids = uuids;
            this.rawLowerFallback = rawLowerFallback;
        }

        static UuidMatcher compile(Object expected) {
            if (expected == null) {
                return new UuidMatcher(Set.of(), Set.of());
            }
            Set<UUID> parsed = new HashSet<>();
            Set<String> fallback = null;
            if (expected instanceof List<?> list) {
                for (Object item : list) {
                    if (item != null) {
                        fallback = addToken(item.toString(), parsed, fallback);
                    }
                }
            } else {
                String raw = expected.toString();
                if (raw.indexOf('|') >= 0) {
                    for (String token : splitPipe(raw)) {
                        fallback = addToken(token, parsed, fallback);
                    }
                } else {
                    fallback = addToken(raw, parsed, fallback);
                }
            }
            return new UuidMatcher(Set.copyOf(parsed), fallback == null ? Set.of() : Set.copyOf(fallback));
        }

        private static Set<String> addToken(String token, Set<UUID> parsed, Set<String> fallback) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                return fallback;
            }
            try {
                parsed.add(UUID.fromString(trimmed));
            } catch (IllegalArgumentException ignored) {
                if (fallback == null) {
                    fallback = new HashSet<>();
                }
                fallback.add(trimmed.toLowerCase(Locale.ROOT));
            }
            return fallback;
        }

        boolean matches(UUID actual) {
            if (actual == null) {
                return false;
            }
            if (uuids.contains(actual)) {
                return true;
            }
            return !rawLowerFallback.isEmpty() && rawLowerFallback.contains(actual.toString());
        }
    }

    private static final class HostnameMatcher {
        private final String rawPattern;
        private final boolean negate;
        private final HostPort singleTarget;
        private final HostPort[] smallTargets;
        private final Set<HostPort> targetSet;
        private final Set<String> rawFallbackSet;

        private HostnameMatcher(String rawPattern, boolean negate, HostPort singleTarget,
                HostPort[] smallTargets, Set<HostPort> targetSet, Set<String> rawFallbackSet) {
            this.rawPattern = rawPattern;
            this.negate = negate;
            this.singleTarget = singleTarget;
            this.smallTargets = smallTargets;
            this.targetSet = targetSet;
            this.rawFallbackSet = rawFallbackSet;
        }

        static HostnameMatcher compile(String expected) {
            if (expected == null) {
                return new HostnameMatcher(null, false, null, null, null, Set.of());
            }
            boolean negate = expected.startsWith("!");
            String body = negate ? expected.substring(1) : expected;
            List<String> tokens = body.indexOf('|') >= 0 ? splitPipe(body) : List.of(body);

            Set<HostPort> parsed = new LinkedHashSet<>();
            Set<String> rawFallback = null;
            for (String token : tokens) {
                String trimmed = token.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                HostPort hostPort = parseHostPort(trimmed);
                if (hostPort != null) {
                    parsed.add(hostPort);
                } else {
                    if (rawFallback == null) {
                        rawFallback = new HashSet<>();
                    }
                    rawFallback.add(trimmed.toLowerCase(Locale.ROOT));
                }
            }

            HostPort single = null;
            HostPort[] small = null;
            Set<HostPort> set = null;
            if (parsed.size() == 1) {
                single = parsed.iterator().next();
            } else if (parsed.size() > 1 && parsed.size() <= 4) {
                small = parsed.toArray(HostPort[]::new);
            } else if (parsed.size() > 4) {
                set = Set.copyOf(parsed);
            }
            return new HostnameMatcher(expected, negate, single, small, set,
                    rawFallback == null ? Set.of() : Set.copyOf(rawFallback));
        }

        private static HostPort parseHostPort(String trimmed) {
            // 处理 [ipv6]:port 形式
            if (trimmed.startsWith("[")) {
                int closeBracket = trimmed.indexOf(']');
                if (closeBracket > 1) {
                    String hostPart = ServerInfo.normalizeHost(trimmed.substring(1, closeBracket));
                    if (closeBracket + 1 == trimmed.length()) {
                        return new HostPort(hostPart, DEFAULT_PORT);
                    }
                    if (trimmed.charAt(closeBracket + 1) == ':') {
                        int port = parsePort(trimmed.substring(closeBracket + 2).trim());
                        return port >= 0 ? new HostPort(hostPart, port) : null;
                    }
                    return null;
                }
                return null;
            }
            int firstColon = trimmed.indexOf(':');
            if (firstColon < 0) {
                return new HostPort(ServerInfo.normalizeHost(trimmed), DEFAULT_PORT);
            }
            int lastColon = trimmed.lastIndexOf(':');
            if (firstColon != lastColon) {
                // 未加方括号的 IPv6 地址，按默认端口处理
                return new HostPort(ServerInfo.normalizeHost(trimmed), DEFAULT_PORT);
            }
            String hostPart = ServerInfo.normalizeHost(trimmed.substring(0, firstColon));
            int port = parsePort(trimmed.substring(firstColon + 1).trim());
            return port >= 0 ? new HostPort(hostPart, port) : null;
        }

        private static int parsePort(String portStr) {
            if (portStr.isEmpty()) {
                return -1;
            }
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
            if (singleTarget != null) {
                matched = singleTarget.port == actualPort && singleTarget.host.equals(normalizedActual);
            } else if (smallTargets != null) {
                for (HostPort target : smallTargets) {
                    if (target.port == actualPort && target.host.equals(normalizedActual)) {
                        matched = true;
                        break;
                    }
                }
            } else if (targetSet != null) {
                matched = targetSet.contains(new HostPort(normalizedActual, actualPort));
            }
            if (!matched && !rawFallbackSet.isEmpty()) {
                matched = rawFallbackSet.contains(normalizedActual + ":" + actualPort);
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

    private record HostPort(String host, int port) {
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

        public PlayerContext(String country, String province, String isp, boolean hasHistory, UUID uuid,
                String virtualHost, int port) {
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

        public String getCountry() {
            return country;
        }

        public String getProvince() {
            return province;
        }

        public String getIsp() {
            return isp;
        }

        public boolean hasHistory() {
            return hasHistory;
        }

        public UUID getUuid() {
            return uuid;
        }

        public String getVirtualHost() {
            return virtualHost;
        }

        public int getPort() {
            return port;
        }
    }
}
