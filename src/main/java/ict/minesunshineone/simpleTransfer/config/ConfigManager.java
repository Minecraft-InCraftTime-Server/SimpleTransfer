package ict.minesunshineone.simpleTransfer.config;

import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.hocon.HoconConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

public class ConfigManager {
    private static final Pattern ROUTE_NAME_PATTERN = Pattern.compile("[a-z0-9_-]+");
    private static final Set<String> RESERVED_ROUTE_NAMES = Set.of("st", "transfer", "simpletransfer");

    private final Logger logger;
    private final Path dataDirectory;
    private final Path configPath;
    private final AtomicLong reloadCount = new AtomicLong();
    private volatile ConfigSnapshot snapshot;

    public ConfigManager(Logger logger, Path dataDirectory) {
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.configPath = dataDirectory.resolve("config.conf");
        try {
            Files.createDirectories(dataDirectory);
            if (!Files.exists(configPath)) {
                try (InputStream resource = getClass().getResourceAsStream("/config/config.conf")) {
                    if (resource == null) {
                        throw new IOException("缺少默认配置资源");
                    }
                    Files.copy(resource, configPath);
                }
            }
        } catch (IOException exception) {
            throw new IllegalStateException("无法创建插件配置", exception);
        }
        if (!loadConfig()) {
            throw new IllegalStateException("插件配置无效，请检查 config.conf 和 rules.conf");
        }
    }

    public synchronized boolean loadConfig() {
        return loadConfig(configPath);
    }

    public synchronized boolean loadConfig(Path path) {
        try {
            ConfigurationNode root = HoconConfigurationLoader.builder().path(path).build().load();
            ConfigurationNode settings = root.node("settings");
            ConfigurationNode protection = settings.node("transfer_timeout_protection");
            boolean debugMode = settings.node("debug_mode").getBoolean(false);
            String rulesFile = settings.node("rules_file").getString("rules.conf");
            Map<String, ServerInfo> servers = readServers(root.node("permission_groups"));
            List<TransferRule> rules = RulesLoader.load(dataDirectory, rulesFile, logger, debugMode);
            String fallback = normalizeRoute(protection.node("fallback_server").getString("default.bgp"));
            boolean protectionEnabled = protection.node("enabled").getBoolean(true);
            if (protectionEnabled && (fallback == null || !servers.containsKey(fallback))) {
                throw new IOException("备用线路不存在: " + fallback);
            }
            int pingThreshold = positive(settings.node("ping_threshold").get(Integer.class, 100), "ping_threshold");
            int checkInterval = positive(settings.node("check_interval").get(Integer.class, 30), "check_interval");
            int timeout = positive(protection.node("timeout").get(Integer.class, 4000), "timeout");
            int memoryDuration = positive(protection.node("failure_memory_duration").get(Integer.class, 300),
                    "failure_memory_duration");
            List<TransferRule> enabledRules = filterEnabled(rules);
            ConfigSnapshot loaded = new ConfigSnapshot(
                    servers,
                    indexServers(servers),
                    rules,
                    enabledRules,
                    rulesFile,
                    pingThreshold,
                    checkInterval,
                    settings.node("ping_monitor_enabled").getBoolean(true),
                    settings.node("warning_message").getString("您的延迟较高 ({ping}ms)"),
                    debugMode,
                    settings.node("rules_enabled").getBoolean(true),
                    settings.node("welcome_message_enabled").getBoolean(true),
                    settings.node("startup_banner_enabled").getBoolean(true),
                    Math.max(766, settings.node("min_protocol_version").get(Integer.class, 766)),
                    protectionEnabled,
                    fallback,
                    timeout,
                    memoryDuration,
                    System.currentTimeMillis());
            validateRules(loaded);
            snapshot = loaded;
            reloadCount.incrementAndGet();
            logger.info("配置已加载 | 线路: {} | 规则: {} ({} 已启用)", servers.size(), rules.size(), enabledRules.size());
            return true;
        } catch (Exception exception) {
            logger.error("配置加载失败，保留上一次有效配置", exception);
            return false;
        }
    }

    public synchronized boolean reloadRules() {
        ConfigSnapshot current = snapshot;
        if (current == null) {
            return false;
        }
        try {
            List<TransferRule> rules = RulesLoader.load(dataDirectory, current.rulesFile(), logger, current.debugMode());
            List<TransferRule> enabledRules = filterEnabled(rules);
            ConfigSnapshot loaded = new ConfigSnapshot(
                    current.servers(),
                    current.endpoints(),
                    rules,
                    enabledRules,
                    current.rulesFile(),
                    current.pingThreshold(),
                    current.checkInterval(),
                    current.pingMonitorEnabled(),
                    current.warningMessage(),
                    current.debugMode(),
                    current.rulesEnabled(),
                    current.welcomeMessageEnabled(),
                    current.startupBannerEnabled(),
                    current.minProtocolVersion(),
                    current.protectionEnabled(),
                    current.fallbackServer(),
                    current.timeout(),
                    current.memoryDuration(),
                    System.currentTimeMillis());
            validateRules(loaded);
            snapshot = loaded;
            reloadCount.incrementAndGet();
            logger.info("规则已重载 | 规则: {} ({} 已启用)", rules.size(), enabledRules.size());
            return true;
        } catch (Exception exception) {
            logger.error("规则加载失败，保留上一次有效规则", exception);
            return false;
        }
    }

    private static Map<String, ServerInfo> readServers(ConfigurationNode groups) throws IOException {
        Map<String, ServerInfo> servers = new LinkedHashMap<>();
        for (ConfigurationNode group : groups.childrenMap().values()) {
            String permission = group.node("permission").get(String.class, "");
            for (Map.Entry<Object, ? extends ConfigurationNode> entry : group.node("servers").childrenMap().entrySet()) {
                String name = entry.getKey().toString();
                ConfigurationNode server = entry.getValue();
                String host = server.node("host").get(String.class, "");
                int port = server.node("port").get(Integer.class, 25565);
                if (name.length() > 50 || !ROUTE_NAME_PATTERN.matcher(name).matches()
                        || RESERVED_ROUTE_NAMES.contains(name)
                        || host.isBlank() || hasWhitespace(host)
                        || port < 1 || port > 65535 || servers.containsKey(name)) {
                    throw new IOException("线路名称、地址或端口无效，或线路重复: " + name);
                }
                servers.put(name, new ServerInfo(host, port, server.node("display_name").getString(name),
                        server.node("description").getString(name), permission));
            }
        }
        if (servers.isEmpty()) {
            throw new IOException("至少需要配置一条线路");
        }
        // 使用 unmodifiableMap(LinkedHashMap) 既保留配置顺序，也兼容 null key 查询而不抛 NPE
        return Collections.unmodifiableMap(servers);
    }

    private static boolean hasWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static Map<Endpoint, String> indexServers(Map<String, ServerInfo> servers) {
        Map<Endpoint, String> endpoints = new LinkedHashMap<>(servers.size());
        servers.forEach((route, server) ->
                endpoints.putIfAbsent(new Endpoint(server.getNormalizedHost(), server.getPort()), route));
        return Map.copyOf(endpoints);
    }

    private static List<TransferRule> filterEnabled(List<TransferRule> rules) {
        return rules.stream().filter(TransferRule::isEnabled).toList();
    }

    private static void validateRules(ConfigSnapshot loaded) throws IOException {
        for (TransferRule rule : loaded.enabledRules()) {
            if (rule.getAction().containsKey("transfer")) {
                String target = rule.executeAction();
                if (target == null || !loaded.servers().containsKey(target)) {
                    throw new IOException("规则指向不存在的线路: " + rule.getName());
                }
            }
        }
    }

    private static int positive(int value, String name) throws IOException {
        if (value <= 0) {
            throw new IOException(name + " 必须大于 0");
        }
        return value;
    }

    private static String normalizeRoute(String route) {
        if (route == null || route.isBlank()) {
            return null;
        }
        String trimmed = route.trim();
        int dot = trimmed.indexOf('.');
        return dot >= 0 ? trimmed.substring(dot + 1) : trimmed;
    }

    /**
     * 获取当前不可变配置快照（用于单次业务流程原子读取多个配置项，避免并发重载导致的撕裂状态）
     */
    public ConfigSnapshot getSnapshot() {
        return snapshot;
    }

    public Map<String, ServerInfo> getTransferServers() {
        return snapshot.servers();
    }

    public String findConnectedRoute(InetSocketAddress address) {
        if (address == null) {
            return null;
        }
        String host = address.getHostString();
        if (host == null || host.isBlank()) {
            return null;
        }
        String normalized = ServerInfo.normalizeHost(host);
        return snapshot.endpoints().get(new Endpoint(normalized, address.getPort()));
    }

    public List<TransferRule> getTransferRules() {
        return snapshot.rules();
    }

    public List<TransferRule> getEnabledTransferRules() {
        return snapshot.enabledRules();
    }

    public int getPingThreshold() { return snapshot.pingThreshold(); }
    public int getCheckInterval() { return snapshot.checkInterval(); }
    public boolean isPingMonitorEnabled() { return snapshot.pingMonitorEnabled(); }
    public String getWarningMessage() { return snapshot.warningMessage(); }
    public boolean isDebugMode() { return snapshot.debugMode(); }
    public boolean isRulesEnabled() { return snapshot.rulesEnabled(); }
    public boolean isWelcomeMessageEnabled() { return snapshot.welcomeMessageEnabled(); }
    public boolean isStartupBannerEnabled() { return snapshot.startupBannerEnabled(); }
    public int getMinProtocolVersion() { return snapshot.minProtocolVersion(); }
    public boolean isTransferTimeoutProtectionEnabled() { return snapshot.protectionEnabled(); }
    public String getFallbackServer() { return snapshot.fallbackServer(); }
    public int getTransferTimeout() { return snapshot.timeout(); }
    public int getFailureMemoryDuration() { return snapshot.memoryDuration(); }
    public long getLastReloadTimestamp() { return snapshot.loadedAtMillis(); }
    public long getReloadCount() { return reloadCount.get(); }

    public record Endpoint(String host, int port) {
    }

    public record ConfigSnapshot(
            Map<String, ServerInfo> servers,
            Map<Endpoint, String> endpoints,
            List<TransferRule> rules,
            List<TransferRule> enabledRules,
            String rulesFile,
            int pingThreshold,
            int checkInterval,
            boolean pingMonitorEnabled,
            String warningMessage,
            boolean debugMode,
            boolean rulesEnabled,
            boolean welcomeMessageEnabled,
            boolean startupBannerEnabled,
            int minProtocolVersion,
            boolean protectionEnabled,
            String fallbackServer,
            int timeout,
            int memoryDuration,
            long loadedAtMillis) {
    }
}
