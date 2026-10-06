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

final class RulesLoader {
    private RulesLoader() {
    }

    static List<TransferRule> load(Path dataDirectory, String filename, Logger logger, boolean debugMode) throws IOException {
        Path directory = dataDirectory.toAbsolutePath().normalize();
        Path path = directory.resolve(filename).normalize();
        if (!path.startsWith(directory) || path.equals(directory)) {
            throw new IOException("规则文件必须位于插件数据目录内");
        }
        if (!Files.exists(path)) {
            Files.createDirectories(path.getParent());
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
        List<TransferRule> result = new ArrayList<>();
        for (ConfigurationNode rule : rules.childrenList()) {
            Map<String, Object> conditions = values(rule.node("conditions"));
            Map<String, Object> actions = values(rule.node("action"));
            if (conditions.isEmpty() || actions.size() != 1
                    || (!actions.containsKey("transfer") && !actions.containsKey("reject") && !actions.containsKey("skip"))) {
                throw new IOException("规则必须包含条件和唯一的 transfer、reject 或 skip 动作");
            }
            for (Map.Entry<String, Object> condition : conditions.entrySet()) {
                String key = condition.getKey();
                Object value = condition.getValue();
                if (!List.of("country", "province", "isp", "hostname", "uuid", "has_history").contains(key)
                        || (key.equals("has_history") ? !(value instanceof Boolean)
                        : key.equals("uuid") ? !(value instanceof String || value instanceof List)
                        : !(value instanceof String))) {
                    throw new IOException("规则条件名称或类型无效: " + key);
                }
            }
            if (actions.containsKey("skip") ? !(actions.get("skip") instanceof Boolean)
                    : !(actions.values().iterator().next() instanceof String)) {
                throw new IOException("规则动作类型无效");
            }
            result.add(new TransferRule(rule.node("enabled").getBoolean(true),
                    rule.node("name").getString("未命名规则"), conditions, actions, logger, debugMode));
        }
        return List.copyOf(result);
    }

    private static Map<String, Object> values(ConfigurationNode node) {
        Map<String, Object> result = new LinkedHashMap<>();
        node.childrenMap().forEach((key, value) -> result.put(key.toString(), value.raw()));
        return result;
    }
}
