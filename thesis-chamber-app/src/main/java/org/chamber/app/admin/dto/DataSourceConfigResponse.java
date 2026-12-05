package org.chamber.app.admin.dto;

import java.util.List;
import java.util.Map;

/** 095/096 行情源有效配置。params 只保留无敏感键的非凭据参数。 */
public record DataSourceConfigResponse(String defaultProvider, List<ProviderConfig> providers) {
    public record ProviderConfig(String provider, boolean enabled, int timeoutMs, int maxRetries,
                                 Map<String, String> params) {}
}
