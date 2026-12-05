package org.chamber.infra.market;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataSourceConfigPort;

/** 按 mkt_market.provider 和有效配置路由；配置变更立即生效，禁用源回退默认源。 */
@Component
public class MarketDataProviderRouter {
    private final Map<String, MarketDataProvider> providers;
    private final List<MarketDataProvider> providerOrder;
    private final MarketDataProvider defaultProvider;
    private final MarketDataSourceConfigPort configService;

    public MarketDataProviderRouter(List<MarketDataProvider> providers,
                                    MarketDataProvider defaultProvider,
                                    MarketDataSourceConfigPort configService) {
        this.providerOrder = List.copyOf(providers);
        this.providers = providers.stream()
                .collect(Collectors.toUnmodifiableMap(
                        provider -> providerName(provider).toLowerCase(Locale.ROOT),
                        Function.identity()));
        this.defaultProvider = defaultProvider;
        this.configService = configService;
    }

    public MarketDataProvider route(String providerName) {
        MarketDataSourceConfigPort.Config config = configService.effective();
        String selectedName = Optional.ofNullable(providerName)
                .filter(name -> config.enabled(name))
                .orElseGet(config::defaultProviderName);
        return Optional.ofNullable(selectedName)
                .map(name -> providers.get(name.toLowerCase(Locale.ROOT)))
                .orElse(defaultProvider);
    }

    public MarketDataProvider defaultRoute() {
        String defaultName = configService.effective().defaultProviderName();
        return Optional.ofNullable(defaultName)
                .map(name -> providers.get(name.toLowerCase(Locale.ROOT)))
                .orElse(defaultProvider);
    }

    /** 检索没有已知 marketCode，合并所有已启用的检索源，避免默认报价源遮蔽真实检索。 */
    public List<MarketDataProvider> searchProviders() {
        MarketDataSourceConfigPort.Config config = configService.effective();
        return providerOrder.stream()
                .filter(provider -> provider.capabilities().search())
                .filter(provider -> config.enabled(providerName(provider)))
                .toList();
    }

    private static String providerName(MarketDataProvider provider) {
        String name = provider.getClass().getSimpleName();
        return name.substring(0, 1).toLowerCase(Locale.ROOT) + name.substring(1);
    }
}
