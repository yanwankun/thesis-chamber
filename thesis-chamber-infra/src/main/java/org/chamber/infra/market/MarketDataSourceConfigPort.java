package org.chamber.infra.market;

import java.util.List;
import java.util.Map;
import org.chamber.infra.market.StaticMarketDataProvider;

/**
 * 行情数据源有效配置端口：由应用层实现（读 sys_system_config），路由器只依赖此抽象，
 * 避免 infra 反向依赖 app/web 的 DTO 与异常类型。
 */
public interface MarketDataSourceConfigPort {

    Config effective();

    record Config(String defaultProvider, List<ProviderSetting> providers) {

        /** 未显式配置的 Provider 默认视为启用。 */
        public boolean enabled(String providerName) {
            return providers().stream()
                    .filter(item -> item.provider().equalsIgnoreCase(providerName))
                    .findFirst()
                    .map(ProviderSetting::enabled)
                    .orElse(true);
        }

        public String defaultProviderName() {
            return defaultProvider == null ? "StaticMarketDataProvider" : defaultProvider;
        }
    }

    record ProviderSetting(String provider, boolean enabled, int timeoutMs, int maxRetries,
                           Map<String, String> params) {
    }
}
