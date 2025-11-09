package ict.minesunshineone.simpleTransfer.config;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 自动转移规则
 */
public class TransferRule {
    private final boolean enabled;
    private final String name;
    private final Map<String, Object> conditions;
    private final Map<String, Object> action;
    
    public TransferRule(boolean enabled, String name, Map<String, Object> conditions, Map<String, Object> action) {
        this.enabled = enabled;
        this.name = name;
        this.conditions = conditions;
        this.action = action;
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
                case "hostname" -> matchesValue(expectedValue.toString(), context.getVirtualHost());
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
        
        public PlayerContext(String country, String province, String isp, boolean hasHistory, UUID uuid, String virtualHost) {
            this.country = country;
            this.province = province;
            this.isp = isp;
            this.hasHistory = hasHistory;
            this.uuid = uuid;
            this.virtualHost = virtualHost;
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
    }
}
