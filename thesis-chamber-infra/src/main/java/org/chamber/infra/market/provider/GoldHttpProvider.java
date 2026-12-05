package org.chamber.infra.market.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.chamber.infra.market.MarketDataProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 075：贵金属只声明报价/K线，不声明盘口；实物克/盎司无委托簿。 */
@Component
public class GoldHttpProvider implements MarketDataProvider {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final boolean enabled;
    private final MarketDataProvider fallback;
    private final String quoteUrl;
    private final RestClient restClient;

    public GoldHttpProvider(
            @Value("${market.providers.gold.enabled:false}") boolean enabled,
            @Value("${market.providers.gold.quote-url:https://api.gold-api.com/price/XAU}") String quoteUrl, MarketDataProvider fallback) {
        this.enabled = enabled;
        this.fallback = fallback;
        this.quoteUrl = quoteUrl;
        this.restClient = RestClient.create();
    }

    @Override
    public ProviderCapabilities capabilities() {
        return MarketDataProvider.capabilitiesOf(true, false, true, false);
    }

    @Override
    public List<InstrumentCandidate> searchInstruments(String assetType, String keyword, int limit) {
        return List.of();
    }

    @Override
    public Optional<Quote> fetchQuote(String marketCode, String symbol) {
        if (!enabled) {
            return fallback.fetchQuote(marketCode, symbol);
        }
        try {
            String body = restClient.get().uri(quoteUrl).retrieve().body(String.class);
            JsonNode root = MAPPER.readTree(body);
            BigDecimal price = new BigDecimal(root.path("price").asText());
            Instant capturedAt = root.hasNonNull("updatedAt")
                    ? Instant.parse(root.get("updatedAt").asText()) : Instant.now();
            return Optional.of(new Quote(marketCode, symbol, price, capturedAt, false));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<OrderBook> fetchOrderBook(String marketCode, String symbol, int depth) {
        // 静态能力已 false；这里显式 empty，防止降级路由误当可用。
        return Optional.empty();
    }
}




