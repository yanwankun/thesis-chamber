package org.chamber.infra.market.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.chamber.infra.market.MarketDataProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.chamber.infra.market.InstrumentSearchRateLimiter;

/** 074：加密行情适配；(marketCode,symbol) 路由，K线桶按 UTC。 */
@Component
public class CryptoHttpProvider implements MarketDataProvider {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROVIDER_NAME = "CryptoHttpProvider";
    private static final String MARKET_CODE = "BINANCE";
    /** 报价路由固定拼接 USDT（见 fetchQuote/fetchKline），候选只保留 USDT 现货交易对。 */
    private static final String QUOTE_ASSET = "USDT";
    /** exchangeInfo 全量数千条，TTL 缓存避免搜索框每次输入都外呼。 */
    private static final Duration EXCHANGE_INFO_TTL = Duration.ofMinutes(10);
    /** 盘口短时缓存：切标的/轮询高频调用命中缓存，避免每次外呼币安（国内经代理抖动可达秒级）。 */
    private static final Duration ORDER_BOOK_TTL = Duration.ofSeconds(3);

    private final boolean enabled;
    private final MarketDataProvider fallback;
    private final RestClient restClient;

    private final Object exchangeInfoLock = new Object();
    private volatile CachedExchangeInfo exchangeInfoCache =
            new CachedExchangeInfo(List.of(), Instant.EPOCH);
    private final Map<String, CachedOrderBook> orderBookCache = new ConcurrentHashMap<>();

    private record CachedExchangeInfo(List<InstrumentCandidate> spotSymbols, Instant loadedAt) {
        boolean fresh() {
            return Duration.between(loadedAt, Instant.now()).compareTo(EXCHANGE_INFO_TTL) < 0;
        }
    }

    private record CachedOrderBook(OrderBook book, Instant loadedAt) {
        boolean fresh() {
            return Duration.between(loadedAt, Instant.now()).compareTo(ORDER_BOOK_TTL) < 0;
        }
    }

    public CryptoHttpProvider(
            @Value("${market.providers.crypto.enabled:false}") boolean enabled,
            @Value("${market.providers.crypto.base-url:https://api.binance.com}") String baseUrl,
            @Value("${market.providers.crypto.proxy-host:}") String proxyHost,
            @Value("${market.providers.crypto.proxy-port:7890}") int proxyPort,
            @Value("${market.providers.crypto.connect-timeout-ms:800}") int connectTimeoutMs,
            @Value("${market.providers.crypto.read-timeout-ms:1200}") int readTimeoutMs,
            MarketDataProvider fallback) {
        this.enabled = enabled;
        this.fallback = fallback;
        this.restClient = buildRestClient(baseUrl, proxyHost, proxyPort, connectTimeoutMs, readTimeoutMs);
    }

    /** 境内直连币安通常被重置；配置了 proxy-host 时所有请求走该 HTTP 代理。 */
    private static RestClient buildRestClient(String baseUrl, String proxyHost, int proxyPort,
                                              int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        if (proxyHost != null && !proxyHost.isBlank()) {
            factory.setProxy(new Proxy(Proxy.Type.HTTP,
                    new InetSocketAddress(proxyHost, proxyPort)));
        }
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public ProviderCapabilities capabilities() {
        return MarketDataProvider.capabilitiesOf(true, true, true, true);
    }

    /** exchangeInfo 无名称字段，候选名复用 baseAsset；BTC/BNB 等由本地目录先命中并提供中文名。 */
    @Override
    public List<InstrumentCandidate> searchInstruments(String assetType, String keyword, int limit) {
        if (!enabled) {
            return List.of();
        }
        if (assetType != null && !assetType.isBlank()
                && !"CRYPTO".equalsIgnoreCase(assetType.trim())) {
            return List.of();
        }
        String normalizedKeyword = keyword == null ? "" : keyword.trim().toUpperCase(Locale.ROOT);
        if (normalizedKeyword.isEmpty()) {
            return List.of();
        }
        List<InstrumentCandidate> spotSymbols = loadSpotSymbols();
        List<InstrumentCandidate> prefixMatches = new ArrayList<>();
        List<InstrumentCandidate> containsMatches = new ArrayList<>();
        for (InstrumentCandidate candidate : spotSymbols) {
            if (candidate.symbol().startsWith(normalizedKeyword)) {
                prefixMatches.add(candidate);
            } else if (candidate.name().contains(normalizedKeyword)) {
                containsMatches.add(candidate);
            }
        }
        List<InstrumentCandidate> ranked = new ArrayList<>(prefixMatches);
        ranked.addAll(containsMatches);
        return ranked.stream().limit(Math.max(limit, 1)).toList();
    }

    /** 失败不缓存（立即返回空），下一次搜索自动重试；频率由 InstrumentSearchRateLimiter 兜底。 */
    private List<InstrumentCandidate> loadSpotSymbols() {
        CachedExchangeInfo cached = exchangeInfoCache;
        if (cached.fresh()) {
            return cached.spotSymbols();
        }
        synchronized (exchangeInfoLock) {
            cached = exchangeInfoCache;
            if (cached.fresh()) {
                return cached.spotSymbols();
            }
            try {
                String body = restClient.get().uri("/api/v3/exchangeInfo")
                        .retrieve().body(String.class);
                List<InstrumentCandidate> parsed = parseSearch(null, Integer.MAX_VALUE, body);
                if (!parsed.isEmpty()) {
                    exchangeInfoCache = new CachedExchangeInfo(List.copyOf(parsed), Instant.now());
                }
                return parsed;
            } catch (Exception e) {
                return List.of();
            }
        }
    }

    @Override
    public Optional<Quote> fetchQuote(String marketCode, String symbol) {
        if (!enabled) {
            return fallback.fetchQuote(marketCode, symbol);
        }
        try {
            String body = restClient.get().uri("/api/v3/ticker/price?symbol=" + symbol + "USDT")
                    .retrieve().body(String.class);
            JsonNode root = MAPPER.readTree(body);
            return Optional.of(new Quote(marketCode, symbol, new BigDecimal(root.path("price").asText()),
                    Instant.now(), false));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    @Override
    public List<KlineBar> fetchKline(String marketCode, String symbol, String intervalCode,
                                     Instant from, Instant to) {
        if (!enabled) {
            return fallback.fetchKline(marketCode, symbol, intervalCode, from, to);
        }
        return fetchKline(symbol, intervalCode, from, to,
                uri -> restClient.get().uri(uri).retrieve().body(String.class));
    }

    /** 单页上限 1000；365 天 1H 约 9 页，游标按桶步进翻页直到覆盖窗口。 */
    List<KlineBar> fetchKline(String symbol, String intervalCode, Instant from, Instant to,
                              Function<String, String> httpGet) {
        String interval = switch (intervalCode) {
            case "5M" -> "5m";
            case "1H" -> "1h";
            case "4H" -> "4h";
            case "1D" -> "1d";
            default -> null;
        };
        if (interval == null) {
            return List.of();
        }
        Duration step = switch (intervalCode) {
            case "5M" -> Duration.ofMinutes(5);
            case "1H" -> Duration.ofHours(1);
            case "4H" -> Duration.ofHours(4);
            default -> Duration.ofDays(1);
        };
        try {
            if (from == null) {
                return parseKline(intervalCode, httpGet.apply(baseQuery(symbol, interval, null)));
            }
            // 币安按 openTime>=startTime 过滤；起点向前对齐桶边界，保证“当日未收盘桶”可回填。
            long stepMillis = step.toMillis();
            Instant cursor = Instant.ofEpochMilli(from.toEpochMilli()
                    - (from.toEpochMilli() % stepMillis));
            List<KlineBar> all = new ArrayList<>();
            // 1970 至今的 5M 也不足 6000 页；保留上限防止异常游标造成死循环。
            for (int page = 0; page < 10_000; page++) {
                List<KlineBar> bars = parseKline(intervalCode, httpGet.apply(
                        baseQuery(symbol, interval, cursor) + "&limit=1000"
                                + (to == null ? "" : "&endTime=" + to.toEpochMilli())));
                if (bars.isEmpty()) {
                    break;
                }
                all.addAll(bars);
                Instant next = bars.get(bars.size() - 1).bucketStart().plus(step);
                if (bars.size() < 1000 || !next.isAfter(cursor) || (to != null && next.isAfter(to))) {
                    break;
                }
                cursor = next;
            }
            return all;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String baseQuery(String symbol, String interval, Instant startTime) {
        String query = "/api/v3/klines?symbol=" + symbol + "USDT&interval=" + interval;
        if (startTime != null) {
            query += "&startTime=" + startTime.toEpochMilli();
        }
        return query;
    }

    @Override
    public Optional<OrderBook> fetchOrderBook(String marketCode, String symbol, int depth) {
        if (!enabled) {
            return Optional.empty();
        }
        int supportedDepth = snapBinanceDepth(depth);
        String cacheKey = symbol + ":" + supportedDepth;
        CachedOrderBook cached = orderBookCache.get(cacheKey);
        if (cached != null && cached.fresh()) {
            return Optional.of(cached.book());
        }
        try {
            String body = restClient.get()
                    .uri("/api/v3/depth?symbol=" + symbol + "USDT&limit=" + supportedDepth)
                    .retrieve().body(String.class);
            JsonNode root = MAPPER.readTree(body);
            // depth 接口不含最新成交价，单独取 ticker/price，避免 last 恒为 0。
            String priceBody = restClient.get()
                    .uri("/api/v3/ticker/price?symbol=" + symbol + "USDT")
                    .retrieve().body(String.class);
            BigDecimal last = new BigDecimal(MAPPER.readTree(priceBody).path("price").asText("0"));
            OrderBook book = new OrderBook(last,
                    levels(root.path("asks")), levels(root.path("bids")));
            orderBookCache.put(cacheKey, new CachedOrderBook(book, Instant.now()));
            return Optional.of(book);
        } catch (Exception e) {
            // 外呼失败时若有过期缓存，降级返回旧值（盘口短时陈旧优于不可用），仍不阻塞调用方。
            if (cached != null) {
                return Optional.of(cached.book());
            }
            return Optional.empty();
        }
    }

    /** Binance depth 合法档位含 5/10/20；越界值可能被拒，这里就近吸附。 */
    private static int snapBinanceDepth(int depth) {
        if (depth <= 5) {
            return 5;
        }
        return depth <= 10 ? 10 : 20;
    }

    /** Binance 数组：[openTime, open, high, low, close, volume, closeTime, amount]。 */
    List<KlineBar> parseKline(String intervalCode, String body) {
        try {
            JsonNode rows = MAPPER.readTree(body);
            if (!rows.isArray()) {
                return List.of();
            }
            List<KlineBar> bars = new ArrayList<>();
            for (JsonNode row : rows) {
                long bucketMillis = row.get(0).asLong();
                LocalDateTime bucketStart = LocalDateTime.ofInstant(
                        Instant.ofEpochMilli(bucketMillis), ZoneOffset.UTC);
                BigDecimal amount = row.size() > 7 && !row.get(7).isNull()
                        ? new BigDecimal(row.get(7).asText()) : null;
                long closeTime = row.size() > 6 && !row.get(6).isNull() ? row.get(6).asLong() : 0L;
                boolean closed = closeTime > 0 && closeTime <= System.currentTimeMillis();
                bars.add(new KlineBar(intervalCode, bucketStart.atZone(ZoneOffset.UTC).toInstant(),
                        new BigDecimal(row.get(1).asText()), new BigDecimal(row.get(2).asText()),
                        new BigDecimal(row.get(3).asText()), new BigDecimal(row.get(4).asText()),
                        new BigDecimal(row.get(5).asText()), amount, closed));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** exchangeInfo symbols[]：只保留 TRADING 且允许现货的 USDT 交易对，按 baseAsset 去重。 */
    List<InstrumentCandidate> parseSearch(String assetType, int limit, String body) {
        if (body == null || body.isBlank()
                || (assetType != null && !assetType.isBlank()
                && !"CRYPTO".equalsIgnoreCase(assetType))) {
            return List.of();
        }
        try {
            JsonNode rows = MAPPER.readTree(body).path("symbols");
            if (!rows.isArray()) {
                return List.of();
            }
            Map<String, InstrumentCandidate> unique = new LinkedHashMap<>();
            for (JsonNode row : rows) {
                String baseAsset = text(row, "baseAsset");
                String quoteAsset = text(row, "quoteAsset");
                boolean spotAllowed = row.path("isSpotTradingAllowed").asBoolean(false);
                if (!"TRADING".equals(text(row, "status")) || !spotAllowed
                        || !QUOTE_ASSET.equals(quoteAsset) || baseAsset.isEmpty()
                        || unique.containsKey(baseAsset)) {
                    continue;
                }
                unique.put(baseAsset, new InstrumentCandidate(MARKET_CODE, baseAsset, baseAsset,
                        "CRYPTO", QUOTE_ASSET, "个", PROVIDER_NAME));
            }
            return unique.values().stream().limit(Math.max(limit, 0)).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String text(JsonNode row, String field) {
        return row.path(field).asText("").trim();
    }
    private List<OrderBookLevel> levels(JsonNode rows) {
        if (!rows.isArray()) {
            return List.of();
        }
        List<OrderBookLevel> result = new ArrayList<>();
        for (JsonNode row : rows) {
            if (row.size() >= 2) {
                result.add(new OrderBookLevel(new BigDecimal(row.get(0).asText()),
                        new BigDecimal(row.get(1).asText())));
            }
        }
        return result;
    }
}
