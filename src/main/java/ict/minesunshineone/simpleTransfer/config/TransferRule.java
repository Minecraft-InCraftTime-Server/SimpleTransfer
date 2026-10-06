package ict.minesunshineone.simpleTransfer.config;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;

/**
 * 自动转移规则
 */
public class TransferRule {
    private final boolean enabled;
    private final String name;
    private final Map<String, Object> conditions;
    private final Map<String, Object> action;
    private final Logger logger;
    private final boolean debugMode;

    public TransferRule(boolean enabled, String name, Map<String, Object> conditions, Map<String, Object> action,
            Logger logger, boolean debugMode) {
        this.enabled = enabled;
        this.name = name;
        this.conditions = Map.copyOf(conditions);
        this.action = Map.copyOf(action);
        this.logger = logger;
        this.debugMode = debugMode;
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

    /**
     * 检查规则是否匹配
     * 
     * @param context 玩家上下文信息
     * @return 是否匹配
     */
    public boolean matches(PlayerContext context) {
        if (!enabled) {
            return false;
        }

        // 检查所有条件（AND 关系）
        for (Map.Entry<String, Object> condition : conditions.entrySet()) {
            String key = condition.getKey();
            Object expectedValue = condition.getValue();

            boolean conditionMet = switch (key) {
                case "country" -> matchesValue(expectedValue.toString(), context.getCountry());
                case "province" -> matchesValue(expectedValue.toString(), context.getProvince());
                case "isp" -> matchesValue(expectedValue.toString(), context.getIsp());
                case "has_history" -> context.hasHistory() == (Boolean) expectedValue;
                case "uuid" -> matchesUuidList(expectedValue, context.getUuid());
                case "hostname" ->
                    matchesHostname(expectedValue.toString(), context.getVirtualHost(), context.getPort());
                default -> {
                    // 未知条件，视为不匹配
                    yield false;
                }
            };

            if (!conditionMet) {
                return false;
            }
        }

        return true;
    }

    /**
     * 匹配主机名（支持端口）
     * 如果规则中未指定端口，默认视为 25565
     */
    private boolean matchesHostname(String expected, String actualHost, int actualPort) {
        if (expected == null || actualHost == null) {
            return false;
        }

        // 检查是否为否定匹配（! 前缀）
        boolean negate = expected.startsWith("!");
        String pattern = negate ? expected.substring(1) : expected;

        boolean matches;
        // 支持 | 分隔的多值匹配
        if (pattern.contains("|")) {
            String[] values = pattern.split("\\|");
            matches = false;
            for (String val : values) {
                if (checkSingleHostnameMatch(val, actualHost, actualPort)) {
                    matches = true;
                    break;
                }
            }
        } else {
            matches = checkSingleHostnameMatch(pattern, actualHost, actualPort);
        }

        boolean finalResult = negate ? !matches : matches;

        if (debugMode) {
            logger.info(
                    "[Rule Debug] Hostname Check: Rule='{}' (Pattern='{}'), Actual='{}:{}', MatchRaw={}, Negate={}, Final={}",
                    name, expected, actualHost, actualPort, matches, negate, finalResult);
        }

        return finalResult;
    }

    private boolean checkSingleHostnameMatch(String pattern, String actualHost, int actualPort) {
        // 如果模式中包含端口，则直接匹配 host:port
        if (pattern.contains(":")) {
            String actualFull = actualHost + ":" + actualPort;
            return pattern.trim().equalsIgnoreCase(actualFull);
        }

        // 如果模式中不包含端口，默认视为 25565
        // 即 pattern "example.com" 等价于 "example.com:25565"
        String patternWithDefaultPort = pattern + ":25565";
        String actualFull = actualHost + ":" + actualPort;
        return patternWithDefaultPort.trim().equalsIgnoreCase(actualFull);
    }

    /**
     * 匹配值（支持 | 分隔的多值匹配和 ! 否定前缀）
     */
    private boolean matchesValue(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }

        // 检查是否为否定匹配（! 前缀）
        boolean negate = expected.startsWith("!");
        if (negate) {
            expected = expected.substring(1); // 移除 ! 前缀
        }

        boolean matches;
        // 支持 | 分隔的多值匹配
        if (expected.contains("|")) {
            String[] values = expected.split("\\|");
            matches = Arrays.asList(values).contains(actual);
        } else {
            matches = expected.equals(actual);
        }

        // 如果是否定匹配，则反转结果
        return negate ? !matches : matches;
    }

    /**
     * 匹配 UUID 列表（支持数组或 | 分隔的字符串）
     */
    @SuppressWarnings("unchecked")
    private boolean matchesUuidList(Object expected, UUID actual) {
        if (expected == null || actual == null) {
            return false;
        }

        String actualStr = actual.toString();

        // 如果是 List 类型（配置文件中的数组格式）
        if (expected instanceof List) {
            List<?> uuidList = (List<?>) expected;
            for (Object uuid : uuidList) {
                if (uuid != null && uuid.toString().equals(actualStr)) {
                    return true;
                }
            }
            return false;
        }

        // 如果是字符串类型（兼容旧的 | 分隔格式）
        String expectedStr = expected.toString();
        if (expectedStr.contains("|")) {
            String[] uuids = expectedStr.split("\\|");
            return Arrays.asList(uuids).contains(actualStr);
        }

        return expectedStr.equals(actualStr);
    }

    /**
     * 执行规则动作
     * 
     * @return 要转移的线路名称，如果没有转移动作则返回 null
     */
    public String executeAction() {
        if (action == null) {
            return null;
        }

        // 检查是否有 transfer 动作
        if (action.containsKey("transfer")) {
            return (String) action.get("transfer");
        }

        // 检查是否为 skip 动作
        if (action.containsKey("skip") && (Boolean) action.get("skip")) {
            return null;
        }

        // 检查是否为 reject 动作
        if (action.containsKey("reject")) {
            return "REJECT"; // 返回特殊标记表示拒绝
        }

        return null;
    }

    /**
     * 获取 reject 动作的拒绝理由
     * 
     * @return 拒绝理由，如果不是 reject 动作则返回 null
     */
    public String getRejectReason() {
        if (action != null && action.containsKey("reject")) {
            Object reason = action.get("reject");
            return reason != null ? reason.toString() : "不满足转移条件";
        }
        return null;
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
            this(country, province, isp, hasHistory, uuid, virtualHost, 25565);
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
}}
