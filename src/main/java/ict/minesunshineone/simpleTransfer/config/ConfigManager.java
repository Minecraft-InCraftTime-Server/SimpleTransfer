package ict.minesunshineone.simpleTransfer.config;

import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.hocon.HoconConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;

/**
 * 配置管理器
 */
public class ConfigManager {

    private final Logger logger;
    private final Path configPath;
    private final Path dataDirectory;
    private final Map<String, ServerInfo> servers = new HashMap<>();
    private final List<TransferRule> transferRules = new ArrayList<>();
    private int pingThreshold = 150;
    private boolean pingMonitorEnabled = true;
    private String warningMessage = "⚠ 您的延迟较高 ({ping}ms)，可能影响游戏体验！";
    private boolean debugMode = false;
    private String rulesFile = "rules.conf";
    private boolean rulesEnabled = true;
    private boolean welcomeMessageEnabled = true;
    private int minProtocolVersion = 766; // 1.20.5 对应的协议版本号

    // 转移超时保护配置
    private boolean transferTimeoutProtectionEnabled = true;
    private String fallbackServer = "bgp";
    private int transferTimeout = 4000;
    private int failureMemoryDuration = 300;

    public ConfigManager(Logger logger, Path dataDirectory) {
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.configPath = dataDirectory.resolve("config.conf");

        // 确保数据目录存在
        try {
            Files.createDirectories(dataDirectory);
        } catch (IOException e) {
            logger.error("无法创建数据目录: {}", dataDirectory, e);
        }

        // 如果配置文件不存在，从资源复制默认配置
        if (!Files.exists(configPath)) {
            try {
                logger.info("配置文件不存在，正在创建默认配置: {}", configPath);
                InputStream defaultConfig = getClass().getClassLoader().getResourceAsStream("config/config.conf");
                if (defaultConfig != null) {
                    Files.copy(defaultConfig, configPath, StandardCopyOption.REPLACE_EXISTING);
                    logger.info("默认配置文件已创建");
                } else {
                    logger.error("无法找到默认配置文件资源");
                    createDefaultConfig();
                }
            } catch (IOException e) {
                logger.error("无法创建默认配置文件", e);
                createDefaultConfig();
            }
        }

        loadConfig(configPath);
    }

    private void createDefaultConfig() {
        // 如果无法从资源复制，使用硬编码默认值
        logger.info("使用硬编码默认配置");
    }

    public void loadConfig(Path configPath) {
        if (debugMode) {
            logger.debug("====== 开始加载配置文件 ======");
            logger.debug("配置文件路径: {}", configPath);
        }

        servers.clear();
        transferRules.clear();

        try {
            HoconConfigurationLoader loader = HoconConfigurationLoader.builder()
                    .path(configPath)
                    .build();
            ConfigurationNode rootNode = loader.load();

            // 读取设置
            ConfigurationNode settings = rootNode.node("settings");
            if (!settings.virtual()) {
                pingThreshold = settings.node("ping_threshold").getInt(100);
                pingMonitorEnabled = settings.node("ping_monitor_enabled").getBoolean(true);
                warningMessage = settings.node("warning_message").getString("§e您的延迟较高，已为您切换到更优的服务器");
                debugMode = settings.node("debug_mode").getBoolean(false);
                rulesEnabled = settings.node("rules_enabled").getBoolean(true);
                welcomeMessageEnabled = settings.node("welcome_message_enabled").getBoolean(true);
                minProtocolVersion = settings.node("min_protocol_version").getInt(766);

                String rulesFilePath = settings.node("rules_file").getString("rules.conf");
                if (rulesFilePath != null) {
                    rulesFile = rulesFilePath;
                    if (debugMode) {
                        logger.debug("规则文件路径配置: {}", rulesFile);
                    }
                }

                // 读取转移超时保护配置
                ConfigurationNode timeoutProtection = settings.node("transfer_timeout_protection");
                if (!timeoutProtection.virtual()) {
                    transferTimeoutProtectionEnabled = timeoutProtection.node("enabled").getBoolean(true);
                    fallbackServer = timeoutProtection.node("fallback_server").getString("default.bgp");
                    transferTimeout = timeoutProtection.node("timeout").getInt(4000);
                    failureMemoryDuration = timeoutProtection.node("failure_memory_duration").getInt(300);

                    if (debugMode) {
                        logger.debug("转移超时保护: {}", transferTimeoutProtectionEnabled ? "已启用" : "已禁用");
                        logger.debug("  - 安全服务器: {}", fallbackServer);
                        logger.debug("  - 超时时间: {}ms", transferTimeout);
                        logger.debug("  - 失败记忆时长: {}秒", failureMemoryDuration);
                    }
                }

                // 在读取完调试模式后输出日志
                if (debugMode) {
                    logger.debug("调试模式: 已启用");
                    logger.debug("延迟阈值: {}ms", pingThreshold);
                    logger.debug("延迟监控: {}", pingMonitorEnabled ? "已启用" : "已禁用");
                    logger.debug("警告消息: {}", warningMessage);
                    logger.debug("规则系统: {}", rulesEnabled ? "已启用" : "已禁用");
                }
            }

            // 从单独的规则文件加载规则
            loadRulesFromFile();

            // 读取权限组配置（新格式：服务器配置直接在权限组内）
            ConfigurationNode permGroupsNode = rootNode.node("permission_groups");
            if (!permGroupsNode.virtual()) {
                for (Map.Entry<Object, ? extends ConfigurationNode> entry : permGroupsNode.childrenMap().entrySet()) {
                    String groupName = entry.getKey().toString();
                    ConfigurationNode groupConfig = entry.getValue();

                    String permission = groupConfig.node("permission").getString(""); // 默认空字符串表示无需权限

                    // 读取该权限组下的服务器配置
                    ConfigurationNode groupServersNode = groupConfig.node("servers");
                    if (!groupServersNode.virtual()) {
                        for (Map.Entry<Object, ? extends ConfigurationNode> serverEntry : groupServersNode.childrenMap()
                                .entrySet()) {
                            String serverName = serverEntry.getKey().toString();
                            ConfigurationNode serverConfig = serverEntry.getValue();

                            String host = serverConfig.node("host").getString();
                            Integer port = serverConfig.node("port").getInt(-1);
                            String displayName = serverConfig.node("display_name").getString(serverName);
                            String description = serverConfig.node("description").getString(serverName);

                            if (host != null && port != -1) {
                                // 将权限组的权限赋予服务器
                                servers.put(serverName,
                                        new ServerInfo(host, port, displayName, description, permission));
                                if (debugMode) {
                                    String permStr = permission.isEmpty() ? "无需权限(default)" : permission;
                                    logger.debug("  - [{}组] 服务器 [{}]: {}:{} (显示: {}, 权限: {})",
                                            groupName, serverName, host, port, displayName, permStr);
                                }
                            }
                        }
                    }
                }
            }

            if (debugMode) {
                logger.debug("====== 配置加载完成 ======");
                logger.debug("服务器数量: {}", servers.size());
                logger.debug("规则数量: {}", transferRules.size());
            }

        } catch (IOException e) {
            logger.error("无法读取配置文件: {}", configPath, e);
            createDefaultConfig();
        } catch (Exception e) {
            logger.error("配置文件解析失败", e);
            createDefaultConfig();
        }
    }

    public void loadConfig() {
        // 重载当前配置文件
        loadConfig(configPath);
    }

    /**
     * 从单独的规则文件加载转移规则
     */
    private void loadRulesFromFile() {
        transferRules.clear();

        // 检查规则系统是否启用
        if (!rulesEnabled) {
            logger.info("规则系统已禁用，跳过规则加载");
            return;
        }

        // 解析规则文件路径(相对于数据目录)
        Path rulesPath = dataDirectory.resolve(rulesFile);

        if (debugMode) {
            logger.debug("准备从规则文件加载: {}", rulesPath);
        }

        // 如果规则文件不存在，尝试从资源复制默认规则文件
        if (!Files.exists(rulesPath)) {
            try {
                if (debugMode) {
                    logger.debug("规则文件不存在，正在创建默认规则文件: {}", rulesPath);
                }
                logger.info("规则文件不存在，正在创建默认规则文件: {}", rulesPath);
                // 确保父目录存在
                Files.createDirectories(rulesPath.getParent());

                InputStream defaultRules = getClass().getClassLoader().getResourceAsStream("config/rules.conf");
                if (defaultRules != null) {
                    Files.copy(defaultRules, rulesPath, StandardCopyOption.REPLACE_EXISTING);
                    logger.info("默认规则文件已创建: {}", rulesPath);
                    if (debugMode) {
                        logger.debug("默认规则文件复制完成");
                    }
                } else {
                    logger.warn("无法找到默认规则文件资源，将不加载任何规则");
                    return;
                }
            } catch (IOException e) {
                logger.error("无法创建默认规则文件: {}", rulesPath, e);
                return;
            }
        }

        try {
            if (debugMode) {
                logger.debug("开始解析规则文件: {}", rulesPath);
            }

            HoconConfigurationLoader rulesLoader = HoconConfigurationLoader.builder()
                    .path(rulesPath)
                    .build();
            ConfigurationNode rulesRoot = rulesLoader.load();

            // 读取转移规则
            ConfigurationNode rulesNode = rulesRoot.node("rules");
            if (!rulesNode.virtual()) {
                List<? extends ConfigurationNode> rulesList = rulesNode.childrenList();
                if (debugMode) {
                    logger.debug("发现 {} 条规则定义", rulesList.size());
                }

                int enabledCount = 0;
                for (int i = 0; i < rulesList.size(); i++) {
                    ConfigurationNode ruleNode = rulesList.get(i);
                    try {
                        Boolean enabled = ruleNode.node("enabled").getBoolean();
                        String name = ruleNode.node("name").getString();
                        ConfigurationNode conditions = ruleNode.node("conditions");
                        ConfigurationNode action = ruleNode.node("action");

                        if (enabled != null && name != null && !conditions.virtual() && !action.virtual()) {
                            // 转换 conditions 为 Map
                            Map<String, Object> conditionsMap = new HashMap<>();
                            for (Map.Entry<Object, ? extends ConfigurationNode> entry : conditions.childrenMap()
                                    .entrySet()) {
                                conditionsMap.put(entry.getKey().toString(), entry.getValue().raw());
                            }

                            // 转换 action 为 Map
                            Map<String, Object> actionMap = new HashMap<>();
                            for (Map.Entry<Object, ? extends ConfigurationNode> entry : action.childrenMap()
                                    .entrySet()) {
                                actionMap.put(entry.getKey().toString(), entry.getValue().raw());
                            }

                            TransferRule rule = new TransferRule(enabled, name, conditionsMap, actionMap, logger, debugMode);
                            transferRules.add(rule);

                            if (enabled) {
                                enabledCount++;
                            }

                            if (debugMode) {
                                logger.debug("  [{}] 规则 #{}: {} - 条件: {} -> 动作: {}",
                                        enabled ? "启用" : "禁用", i + 1, name, conditionsMap, actionMap);
                            }
                        } else {
                            logger.warn("规则 #{} 配置不完整，已跳过", i + 1);
                        }
                    } catch (Exception e) {
                        logger.error("加载规则 #{} 失败: {}", i + 1, e.getMessage());
                        if (debugMode) {
                            logger.debug("规则 #{} 加载异常详情", i + 1, e);
                        }
                    }
                }

                logger.info("从 {} 加载了 {} 条规则 ({} 已启用, {} 已禁用)",
                        rulesPath.getFileName(), transferRules.size(), enabledCount,
                        transferRules.size() - enabledCount);
            } else {
                logger.warn("规则文件中未找到 rules 数组");
                if (debugMode) {
                    logger.debug("规则文件路径: {}", rulesPath);
                }
            }

        } catch (IOException e) {
            logger.error("无法读取规则文件: {}", rulesPath, e);
        } catch (Exception e) {
            logger.error("规则文件解析失败: {}", e.getMessage());
            if (debugMode) {
                logger.debug("规则文件解析异常详情", e);
            }
        }
    }

    /**
     * 重载规则文件（支持热重载）
     */
    public void reloadRules() {
        if (debugMode) {
            logger.debug("====== 开始热重载规则文件 ======");
            logger.debug("当前规则数: {}", transferRules.size());
        }

        logger.info("正在重载规则文件...");
        loadRulesFromFile();

        long enabledCount = transferRules.stream().filter(TransferRule::isEnabled).count();
        logger.info("规则文件重载完成 - 共 {} 条规则 ({} 已启用, {} 已禁用)",
                transferRules.size(), enabledCount, transferRules.size() - enabledCount);

        if (debugMode) {
            logger.debug("====== 规则重载完成 ======");
            transferRules.forEach(rule -> logger.debug("  - [{}] {}", rule.isEnabled() ? "✓" : "✗", rule.getName()));
        }
    }

    public Map<String, ServerInfo> getServers() {
        return servers;
    }

    public Map<String, ServerInfo> getTransferServers() {
        // 兼容旧方法名
        return servers;
    }

    public int getPingThreshold() {
        return pingThreshold;
    }

    public boolean isPingMonitorEnabled() {
        return pingMonitorEnabled;
    }

    public String getWarningMessage() {
        return warningMessage;
    }

    public boolean isDebugMode() {
        return debugMode;
    }

    public boolean isRulesEnabled() {
        return rulesEnabled;
    }

    /**
     * 获取所有转移规则
     * 
     * @return 规则列表
     */
    public List<TransferRule> getTransferRules() {
        return new ArrayList<>(transferRules);
    }

    // 转移超时保护相关getter方法

    public boolean isTransferTimeoutProtectionEnabled() {
        return transferTimeoutProtectionEnabled;
    }

    public String getFallbackServer() {
        // 解析格式: "groupName.serverName" (例如 "default.bgp")
        // 返回实际的服务器名称 (例如 "bgp")
        if (fallbackServer == null || fallbackServer.isEmpty()) {
            return null;
        }
        
        // 如果包含点号，说明是 "group.server" 格式，提取服务器名
        if (fallbackServer.contains(".")) {
            String[] parts = fallbackServer.split("\\.", 2);
            if (parts.length == 2) {
                return parts[1]; // 返回服务器名称部分（例如 "bgp"）
            }
        }
        
        // 如果不包含点号，直接返回（向后兼容旧配置）
        return fallbackServer;
    }

    /**
     * 根据 group.server 格式获取服务器信息
     * 
     * @param serverKey 格式: "groupName.serverName" 例如 "default.bgp"
     * @return 对应的 ServerInfo，如果未找到返回 null
     */
    public ServerInfo getServerByKey(String serverKey) {
        if (serverKey == null) {
            return null;
        }

        // 格式必须为: group.server
        return servers.get(serverKey);
    }

    public int getTransferTimeout() {
        return transferTimeout;
    }

    public int getFailureMemoryDuration() {
        return failureMemoryDuration;
    }

    public boolean isWelcomeMessageEnabled() {
        return welcomeMessageEnabled;
    }

    public int getMinProtocolVersion() {
        return minProtocolVersion;
    }
}
