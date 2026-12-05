package org.chamber.infra.market;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 022：业务服务依赖的行情 SPI；实现只声明自己真实具备的能力。 */
public interface MarketDataProvider {
    ProviderCapabilities capabilities();

    /** 只返回标的身份，禁止携带价格、涨跌幅或成交量。 */
    List<InstrumentCandidate> searchInstruments(String assetType, String keyword, int limit);

    /** 可选探测：实现可返回 empty 表示当前无价，异常不应由调用方当作阻断条件。 */
    default Optional<Quote> fetchQuote(String marketCode, String symbol) {
        return Optional.empty();
    }

    default List<KlineBar> fetchKline(String marketCode, String symbol, String intervalCode, Instant from, Instant to) {
        return List.of();
    }

    default Optional<OrderBook> fetchOrderBook(String marketCode, String symbol, int depth) {
        return Optional.empty();
    }

    record ProviderCapabilities(boolean quote, boolean search, boolean kline, boolean orderBook) {
        public boolean supports(String capability) {
            return switch (capability.toUpperCase()) {
                case "QUOTE" -> quote;
                case "SEARCH" -> search;
                case "KLINE" -> kline;
                case "ORDER_BOOK" -> orderBook;
                default -> false;
            };
        }
    }

    record InstrumentCandidate(String marketCode, String symbol, String name, String assetType,
                               String currency, String unit, String provider) {
    }

    record Quote(String marketCode, String symbol, BigDecimal price, Instant capturedAt, boolean stale) {
    }

    record KlineBar(String intervalCode, Instant bucketStart, BigDecimal open, BigDecimal high,
                    BigDecimal low, BigDecimal close, BigDecimal volume, BigDecimal turnover, boolean closed) {
    }

    record OrderBookLevel(BigDecimal price, BigDecimal quantity) {
    }

    /** 五档瞬时委托簿；asks/bids 按价格升序返回，展示层再转换为固定 level。 */
    record OrderBook(BigDecimal last, List<OrderBookLevel> asks, List<OrderBookLevel> bids) {
        public boolean isEmpty() { return asks.isEmpty() && bids.isEmpty(); }
    }

    static ProviderCapabilities capabilitiesOf(boolean quote, boolean search, boolean kline, boolean orderBook) {
        return new ProviderCapabilities(quote, search, kline, orderBook);
    }

    /** 能力标签便于健康表存储和测试断言。 */
    static Set<String> capabilityNames(ProviderCapabilities capabilities) {
        var names = new java.util.HashSet<String>();
        if (capabilities.quote()) names.add("QUOTE");
        if (capabilities.search()) names.add("SEARCH");
        if (capabilities.kline()) names.add("KLINE");
        if (capabilities.orderBook()) names.add("ORDER_BOOK");
        return Set.copyOf(names);
    }
}



