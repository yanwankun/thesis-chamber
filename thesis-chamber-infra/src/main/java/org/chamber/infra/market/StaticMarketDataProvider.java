package org.chamber.infra.market;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.chamber.infra.market.MarketDataProvider;

/**
 * 022 验收用固定样本 Provider：能力齐全但报价只返回样本价。
 * 集成测试可以注入同类型 Bean/测试替身替换真实 HTTP Provider。
 */
@Component
@Primary
public class StaticMarketDataProvider implements MarketDataProvider {
    private final List<InstrumentCandidate> candidates = List.of(
            new InstrumentCandidate("SSE", "600519.SH", "贵州茅台", "STOCK", "CNY", "股", "StaticMarketDataProvider"),
            new InstrumentCandidate("SGE", "AU9999", "上海金", "GOLD", "CNY", "克", "StaticMarketDataProvider"),
            new InstrumentCandidate("XAU_SPOT", "XAU", "国际现货黄金", "GOLD", "USD", "克", "StaticMarketDataProvider"),
            new InstrumentCandidate("BINANCE", "BTC", "比特币", "CRYPTO", "USDT", "个", "StaticMarketDataProvider"),
            new InstrumentCandidate("BINANCE", "BNB", "币安币", "CRYPTO", "USDT", "个", "StaticMarketDataProvider"));

    @Override
    public ProviderCapabilities capabilities() {
        return MarketDataProvider.capabilitiesOf(true, true, true, true);
    }

    @Override
    public List<InstrumentCandidate> searchInstruments(String assetType, String keyword, int limit) {
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        List<InstrumentCandidate> result = new ArrayList<>();
        for (InstrumentCandidate item : candidates) {
            boolean typeMatches = assetType == null || assetType.isBlank()
                    || item.assetType().equalsIgnoreCase(assetType);
            boolean keywordMatches = item.symbol().toLowerCase(Locale.ROOT).contains(normalizedKeyword)
                    || item.name().contains(keyword);
            if (typeMatches && keywordMatches) {
                result.add(item);
                if (result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    @Override
    public Optional<Quote> fetchQuote(String marketCode, String symbol) {
        return candidates.stream()
                .filter(item -> item.marketCode().equals(marketCode) && item.symbol().equals(symbol))
                .findFirst()
                .map(item -> new Quote(marketCode, symbol, java.math.BigDecimal.ONE, Instant.now(), false));
    }
}



