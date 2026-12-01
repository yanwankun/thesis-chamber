package org.chamber.app.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.chamber.app.admin.dto.DataSourceConfigResponse;
import org.chamber.app.audit.AuditService;
import org.chamber.app.system.SysSystemConfig;
import org.chamber.app.system.SysSystemConfigMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 095/096 行情源有效配置。配置只保存非凭据参数，读接口会再兜底脱敏。
 */
@Service
public class MarketDataSourceConfigService {
    public static final String CONFIG_KEY = "market_datasources";
    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "passwd", "secret", "token", "apikey", "api_key",
            "accesskey", "access_key", "privatekey", "private_key", "authorization");

    private final SysSystemConfigMapper configMapper;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final Set<String> knownProviders;

    public MarketDataSourceConfigService(SysSystemConfigMapper configMapper,
                                         ObjectMapper objectMapper,
                                         AuditService auditService,
                                         List<MarketDataProvider> providers) {
        this.configMapper = configMapper;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.knownProviders = providers.stream()
                .map(provider -> provider.getClass().getSimpleName())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public DataSourceConfigResponse get() {
        return sanitize(parse(readConfig()));
    }

    public Config effective() {
        return parse(readConfig());
    }

    public Config validate(DataSourceConfigResponse request) {
        if (request == null || request.providers() == null || request.providers().isEmpty()) {
            throw invalid("providers 不能为空");
        }
        if (request.defaultProvider() == null || request.defaultProvider().isBlank()) {
            throw invalid("defaultProvider 不能为空");
        }
        Map<String, DataSourceConfigResponse.ProviderConfig> byName = new LinkedHashMap<>();
        for (DataSourceConfigResponse.ProviderConfig item : request.providers()) {
            String name = item.provider() == null ? "" : item.provider().trim();
            if (!knownProviders.contains(name)) {
                throw invalid("未知 Provider: " + name);
            }
            if (byName.containsKey(name)) {
                throw invalid("Provider 重复: " + name);
            }
            if (item.timeoutMs() < 100 || item.timeoutMs() > 30_000) {
                throw invalid("timeoutMs 必须在 100～30000 之间");
            }
            if (item.maxRetries() < 0 || item.maxRetries() > 5) {
                throw invalid("maxRetries 必须在 0～5 之间");
            }
            Map<String, String> params = item.params() == null ? Map.of() : item.params();
            for (String key : params.keySet()) {
                if (isSensitive(key)) {
                    throw invalid("配置不允许包含连接凭据: " + key);
                }
            }
            byName.put(name, item);
        }
        DataSourceConfigResponse.ProviderConfig selected = byName.get(request.defaultProvider().trim());
        if (selected == null || !selected.enabled()) {
            throw invalid("defaultProvider 必须是已启用 Provider");
        }
        return new Config(request.defaultProvider().trim(), List.copyOf(byName.values()));
    }

    @Transactional
    public DataSourceConfigResponse update(Config config, long operatorId, String ip) {
        String beforeValue = readConfig();
        DataSourceConfigResponse before = sanitize(parse(beforeValue));
        String nextValue = write(config);
        if (nextValue.equals(beforeValue)) {
            return before;
        }
        SysSystemConfig row = configMapper.selectById(CONFIG_KEY);
        if (row == null) {
            row = new SysSystemConfig();
            row.setConfigKey(CONFIG_KEY);
            row.setConfigValue(nextValue);
            row.setDescription("行情源路由配置；凭据禁止写入此配置");
            row.setUpdatedBy(operatorId);
            configMapper.insert(row);
        } else {
            row.setConfigValue(nextValue);
            row.setDescription("行情源路由配置；凭据禁止写入此配置");
            row.setUpdatedBy(operatorId);
            configMapper.updateById(row);
        }
        DataSourceConfigResponse after = sanitize(config);
        auditService.record(operatorId, "ADMIN", null, "DATASOURCE_UPDATE", before, after,
                "SUCCESS", null, ip);
        return after;
    }

    public String write(Config config) {
        try {
            return objectMapper.writeValueAsString(new DataSourceConfigResponse(
                    config.defaultProvider(), config.providers()));
        } catch (Exception e) {
            throw new IllegalStateException("行情源配置序列化失败", e);
        }
    }

    public DataSourceConfigResponse sanitize(Config config) {
        return sanitize(new DataSourceConfigResponse(config.defaultProvider(), config.providers()));
    }

    public DataSourceConfigResponse sanitize(DataSourceConfigResponse config) {
        List<DataSourceConfigResponse.ProviderConfig> providers = config.providers() == null ? List.of()
                : config.providers().stream()
                .map(item -> new DataSourceConfigResponse.ProviderConfig(
                        item.provider(), item.enabled(), item.timeoutMs(), item.maxRetries(),
                        sanitizeParams(item.params())))
                .toList();
        return new DataSourceConfigResponse(config.defaultProvider(), providers);
    }

    public Map<String, String> sanitizeParams(Map<String, String> params) {
        Map<String, String> result = new LinkedHashMap<>();
        if (params == null) {
            return result;
        }
        params.forEach((key, value) -> {
            if (!isSensitive(key)) {
                result.put(key, value);
            }
        });
        return result;
    }

    private Config parse(String value) {
        if (value == null || value.isBlank()) {
            return new Config("StaticMarketDataProvider", List.of());
        }
        try {
            JsonNode root = objectMapper.readTree(value);
            String defaultProvider = root.path("defaultProvider").asText("StaticMarketDataProvider");
            List<DataSourceConfigResponse.ProviderConfig> providers = new ArrayList<>();
            for (JsonNode node : root.path("providers")) {
                Map<String, String> params = new LinkedHashMap<>();
                node.path("params").fields().forEachRemaining(entry ->
                        params.put(entry.getKey(), entry.getValue().asText()));
                providers.add(new DataSourceConfigResponse.ProviderConfig(
                        node.path("provider").asText(), node.path("enabled").asBoolean(true),
                        node.path("timeoutMs").asInt(5000), node.path("maxRetries").asInt(1), params));
            }
            return new Config(defaultProvider, List.copyOf(providers));
        } catch (Exception e) {
            throw new IllegalStateException("行情源配置解析失败", e);
        }
    }

    private String readConfig() {
        SysSystemConfig row = configMapper.selectById(CONFIG_KEY);
        return row == null ? null : row.getConfigValue();
    }

    private boolean isSensitive(String key) {
        String normalized = key.toLowerCase(Locale.ROOT).replace("-", "_");
        return SENSITIVE_KEYS.contains(normalized)
                || normalized.endsWith("_key") || normalized.endsWith("_secret") || normalized.endsWith("_token");
    }

    private BizException invalid(String message) {
        return new BizException(BizCode.PARAM_INVALID, message);
    }

    public record Config(String defaultProvider, List<DataSourceConfigResponse.ProviderConfig> providers) {
        public boolean enabled(String providerName) {
            return providers().stream()
                    .filter(item -> item.provider().equalsIgnoreCase(providerName))
                    .findFirst()
                    .map(DataSourceConfigResponse.ProviderConfig::enabled)
                    .orElse(true);
        }

        public String defaultProviderName() {
            return defaultProvider == null ? "StaticMarketDataProvider" : defaultProvider;
        }
    }
}
