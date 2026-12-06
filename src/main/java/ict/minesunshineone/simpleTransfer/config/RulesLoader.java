package ict.minesunshineone.simpleTransfer.config;

import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.hocon.HoconConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RulesLoader {
    private static final Set<String> VALID_CONDITIONS = Set.of(
            "country", "province", "isp", "hostname", "uuid", "has_history");
    private static final Set<String> VALID_ACTIONS = Set.of("transfer", "reject", "skip");

    private RulesLoader() {
    }

    static List<TransferRule> load(Path dataDirectory, String filename, Logger logger, boolean debugMode) throws IOException {
        if (filename == null || filename.isBlank()) {
            throw new IOException("规则文件名不能为空");
        }
        Path directory = dataDirectory.toAbsolutePath().normalize();
        Path path = directory.resolve(filename).normalize();
        if (!path.startsWith(directory) || path.equals(directory)) {
            throw new IOException("规则文件必须位于插件数据目录内");
        }
        if (!Files.exists(path)) {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (InputStream resource = RulesLoader.class.getResourceAsStream("/config/rules.conf")) {
                if (resource == null) {
                    throw new IOException("缺少默认规则资源");
                }
                Files.copy(resource, path);
            }
        }
        ConfigurationNode root = HoconConfigurationLoader.builder().path(path).build().load();
        ConfigurationNode rules = root.node("rules");
        if (!rules.isList()) {
            throw new IOException("规则文件必须包含 rules 数组");
        }
        List<? extends ConfigurationNode> ruleNodes = rules.childrenList();
        List<TransferRule> result = new ArrayList<>(ruleNodes.size());
        for (ConfigurationNode rule : ruleNodes) {
            Map<String, Object> conditions = values(rule.node("conditions"));
            Map<String, Object> actions = values(rule.node("action"));
            if (conditions.isEmpty() || actions.size() != 1) {
                throw new IOException("规则必须包含条件和唯一的 transfer、reject 或 skip 动作");
            }
            String actionKey = actions.keySet().iterator().next();
            if (!VALID_ACTIONS.contains(actionKey)) {
                throw new IOException("规则必须包含条件和唯一的 transfer、reject 或 skip 动作");
            }
            for (Map.Entry<String, Object> condition : conditions.entrySet()) {
                validateCondition(condition.getKey(), condition.getValue());
            }
            validateAction(actionKey, actions.get(actionKey));
            result.add(new TransferRule(rule.node("enabled").getBoolean(true),
                    rule.node("name").getString("未命名规则"), conditions, actions, logger, debugMode));
        }
        return List.copyOf(result);
    }

    private static void validateCondition(String key, Object value) throws IOException {
        if (!VALID_CONDITIONS.contains(key)) {
            throw new IOException("规则条件名称或类型无效: " + key);
        }
        if ("has_history".equals(key)) {
            if (!(value instanceof Boolean)) {
                throw new IOException("规则条件名称或类型无效: " + key);
            }
        } else if ("uuid".equals(key)) {
            if (value instanceof String) {
                return;
            }
            if (value instanceof List<?> list) {
                for (Object item : list) {
                    if (!(item instanceof String)) {
                        throw new IOException("规则条件名称或类型无效: " + key);
                    }
                }
                return;
            }
            throw new IOException("规则条件名称或类型无效: " + key);
        } else if (!(value instanceof String)) {
            throw new IOException("规则条件名称或类型无效: " + key);
        }
    }

    private static void validateAction(String actionKey, Object actionValue) throws IOException {
        if ("skip".equals(actionKey)) {
            if (!Boolean.TRUE.equals(actionValue)) {
                throw new IOException("skip 规则动作必须为 true");
            }
            return;
        }
        if (!(actionValue instanceof String strValue)) {
            throw new IOException("规则动作类型无效");
        }
        if ("transfer".equals(actionKey) && strValue.isBlank()) {
            throw new IOException("transfer 规则动作目标线路不能为空");
        }
    }

    private static Map<String, Object> values(ConfigurationNode node) {
        Map<Object, ? extends ConfigurationNode> children = node.childrenMap();
        if (children.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>(children.size());
        children.forEach((key, value) -> result.put(key.toString(), value.raw()));
        return result;
    }
}
