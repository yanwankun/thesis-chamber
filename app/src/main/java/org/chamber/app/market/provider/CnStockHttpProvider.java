package org.chamber.app.market.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.chamber.app.market.MarketDataProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** 073：A股公开行情适配；默认 enabled=false，避免开发/测试进程意外外呼。 */
@Component
public class CnStockHttpProvider implements MarketDataProvider {
    private static final Logger log = LoggerFactory.getLogger(CnStockHttpProvider.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROVIDER_NAME = "CnStockHttpProvider";
    private static final String STOCK_TYPE = "STOCK";
    private static final DateTimeFormatter EAST_MONEY_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final boolean enabled;
    private final boolean searchEnabled;
    private final MarketDataProvider fallback;
    private final String quoteUrl;
    private final String klineUrl;
    private final String hkKlineUrl;
    private final String hkIntradayUrl;
    private final String cnKlineFallbackUrl;
    private final String cnHourlyKlineFallbackUrl;
    private final String searchUrl;
    private final String searchToken;
    private final RestClient restClient;

    public CnStockHttpProvider(
            @Value("${market.providers.cn.enabled:false}") boolean enabled,
            @Value("${market.providers.cn.search-enabled:true}") boolean searchEnabled,
            @Value("${market.providers.cn.quote-url:https://qt.gtimg.cn/q=}") String quoteUrl,
            @Value("${market.providers.cn.kline-url:https://push2his.eastmoney.com/api/qt/stock/kline/get}") String klineUrl,
            @Value("${market.providers.cn.hk-kline-url:https://web.ifzq.gtimg.cn/appstock/app/hkfqkline/get?param=}") String hkKlineUrl,
            @Value("${market.providers.cn.hk-intraday-url:https://web.ifzq.gtimg.cn/appstock/app/day/query?code=}") String hkIntradayUrl,
            @Value("${market.providers.cn.kline-fallback-url:https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=}")
            String cnKlineFallbackUrl,
            @Value("${market.providers.cn.hourly-kline-fallback-url:https://ifzq.gtimg.cn/appstock/app/kline/mkline?param=}")
            String cnHourlyKlineFallbackUrl,
            @Value("${market.providers.cn.search-url:https://searchapi.eastmoney.com/api/suggest/get}") String searchUrl,
            @Value("${market.providers.cn.search-token:D43BF722C8E33BDC906FB84D85E326E8}") String searchToken,
            MarketDataProvider fallback) {
        this.enabled = enabled;
        this.searchEnabled = searchEnabled;
        this.fallback = fallback;
        this.quoteUrl = quoteUrl;
        this.klineUrl = klineUrl;
        this.hkKlineUrl = hkKlineUrl;
        this.hkIntradayUrl = hkIntradayUrl;
        this.cnKlineFallbackUrl = cnKlineFallbackUrl;
        this.cnHourlyKlineFallbackUrl = cnHourlyKlineFallbackUrl;
        this.searchUrl = searchUrl;
        this.searchToken = searchToken;
        this.restClient = RestClient.create();
    }

    @Override
    public ProviderCapabilities capabilities() {
        return MarketDataProvider.capabilitiesOf(true, searchEnabled, true, true);
    }

    @Override
    public List<InstrumentCandidate> searchInstruments(String assetType, String keyword, int limit) {
        if (!searchEnabled) {
            return fallback.searchInstruments(assetType, keyword, limit);
        }
        int safeLimit = Math.min(Math.max(limit, 1), 20);
        if (keyword == null || keyword.isBlank()
                || (assetType != null && !assetType.isBlank()
                && !STOCK_TYPE.equalsIgnoreCase(assetType))) {
            return List.of();
        }
        int requestCount = Math.min(Math.max(safeLimit * 3, 10), 50);
        String body = restClient.get()
                .uri(searchUrl + "?input={input}&type=14&token={token}&count={count}",
                        keyword.trim(), searchToken, requestCount)
                .retrieve()
                .body(String.class);
        return parseSearch(assetType, safeLimit, body);
    }

    @Override
    public Optional<Quote> fetchQuote(String marketCode, String symbol) {
        if (!enabled) {
            return fallback.fetchQuote(marketCode, symbol);
        }
        String body = restClient.get().uri(quoteUrl + toTencentSymbol(symbol)).retrieve().body(String.class);
        return parseQuote(marketCode, symbol, body);
    }

    @Override
    public List<KlineBar> fetchKline(String marketCode, String symbol, String intervalCode,
                                     Instant from, Instant to) {
        if (!enabled || !supportsKlineInterval(intervalCode)) {
            return fallback.fetchKline(marketCode, symbol, intervalCode, from, to);
        }
        if (symbol.endsWith(".HK")) {
            if ("1D".equals(intervalCode)) {
                String body = restClient.get()
                        .uri(hkKlineUrl + toTencentSymbol(symbol) + ",day,,,400,qfq")
                        .retrieve().body(String.class);
                return parseTencentDailyKline(intervalCode, body);
            }
            String body = restClient.get()
                    .uri(hkIntradayUrl + toTencentSymbol(symbol))
                    .retrieve().body(String.class);
            return parseTencentHkHourlyKline(intervalCode, body);
        }
        String secid = toEastMoneySecid(symbol);
        int klt = "1D".equals(intervalCode) ? 101 : 60;
        String begin = LocalDate.ofInstant(from, MARKET_ZONE).format(EAST_MONEY_DATE);
        String end = LocalDate.ofInstant(to, MARKET_ZONE).format(EAST_MONEY_DATE);
        String limit = "1D".equals(intervalCode) ? "1000" : "10000";
        try {
            String body = restClient.get()
                    .uri(klineUrl + "?secid={secid}&fields1=f1,f2,f3,f4,f5,f6"
                                    + "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61"
                                    + "&klt={klt}&fqt=1&beg={beg}&end={end}&lmt={limit}",
                            secid, klt, begin, end, limit)
                    .retrieve().body(String.class);
            List<KlineBar> bars = parseKline(intervalCode, body);
            if (!bars.isEmpty()) {
                return bars;
            }
            log.warn("EastMoney K-line returned no bars, using Tencent fallback: market={}, symbol={}, interval={}",
                    marketCode, symbol, intervalCode);
        } catch (RuntimeException failure) {
            log.warn("EastMoney K-line request failed, using Tencent fallback: market={}, symbol={}, interval={}, reason={}",
                    marketCode, symbol, intervalCode, failure.getMessage());
        }
        return fetchTencentMainlandKline(symbol, intervalCode);
    }

    @Override
    public Optional<OrderBook> fetchOrderBook(String marketCode, String symbol, int depth) {
        if (!enabled) {
            return Optional.empty();
        }
        // 公开网关没有稳定五档字段时按 MVP 契约降级：supported=true/available=false。
        return Optional.empty();
    }

    /** Tencent 行情以 ~ 分隔；3=现价，30=时间。解析失败返回 empty，不让坏样本进入估值。 */
    Optional<Quote> parseQuote(String marketCode, String symbol, String body) {
        if (body == null || body.isBlank()) {
            return Optional.empty();
        }
        try {
            String[] fields = body.split("~");
            BigDecimal price = new BigDecimal(fields[3]);
            LocalDateTime capturedAt = fields.length > 30
                    ? LocalDateTime.parse(fields[30].replace(" ", "T"))
                    : LocalDateTime.now(MARKET_ZONE);
            return Optional.of(new Quote(marketCode, symbol, price,
                    capturedAt.atZone(MARKET_ZONE).toInstant(), false));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /** 腾讯港股历史数组：[date, open, close, high, low, volume, ...]。 */
    List<KlineBar> parseTencentDailyKline(String intervalCode, String body) {
        try {
            JsonNode data = MAPPER.readTree(body).path("data");
            if (!data.isObject() || data.isEmpty()) {
                return List.of();
            }
            JsonNode instrument = data.elements().next();
            JsonNode rows = instrument.path("qfqday");
            if (!rows.isArray()) {
                rows = instrument.path("day");
            }
            if (!rows.isArray()) {
                return List.of();
            }
            List<KlineBar> bars = new ArrayList<>();
            for (JsonNode row : rows) {
                if (!row.isArray() || row.size() < 6) {
                    continue;
                }
                LocalDate date = LocalDate.parse(row.get(0).asText());
                LocalDateTime bucketStart = date.atStartOfDay();
                bars.add(new KlineBar(intervalCode,
                        bucketStart.atZone(MARKET_ZONE).toInstant(),
                        new BigDecimal(row.get(1).asText()),
                        new BigDecimal(row.get(3).asText()),
                        new BigDecimal(row.get(4).asText()),
                        new BigDecimal(row.get(2).asText()),
                        numberOrNull(row.get(5).asText()),
                        null,
                        date.isBefore(LocalDate.now(MARKET_ZONE))));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 腾讯港股历史分时：按真实分钟价格与累计成交量聚合为 1H，不使用日线伪造。 */
    List<KlineBar> parseTencentHkHourlyKline(String intervalCode, String body) {
        try {
            JsonNode data = MAPPER.readTree(body).path("data");
            if (!data.isObject() || data.isEmpty()) {
                return List.of();
            }
            JsonNode instrument = data.elements().next();
            JsonNode days = instrument.path("data");
            List<KlineBar> bars = new ArrayList<>();
            if (days.isArray() && days.size() > 0 && days.get(0).isObject()) {
                for (JsonNode day : days) {
                    appendHkHourlyBars(bars, intervalCode, day.path("date").asText(), day.path("data"));
                }
            } else if (days.isObject()) {
                appendHkHourlyBars(bars, intervalCode, days.path("date").asText(), days.path("data"));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 腾讯 A 股 60 分钟数组：[yyyyMMddHHmm, open, close, high, low, volume, ...]。 */
    List<KlineBar> parseTencentHourlyKline(String intervalCode, String body) {
        try {
            JsonNode data = MAPPER.readTree(body).path("data");
            if (!data.isObject() || data.isEmpty()) {
                return List.of();
            }
            JsonNode instrument = data.elements().next();
            JsonNode rows = instrument.path("m60");
            if (!rows.isArray()) {
                return List.of();
            }
            List<KlineBar> bars = new ArrayList<>();
            for (JsonNode row : rows) {
                if (!row.isArray() || row.size() < 6) {
                    continue;
                }
                LocalDateTime bucketStart = LocalDateTime.parse(
                        row.get(0).asText(), DateTimeFormatter.ofPattern("yyyyMMddHHmm"))
                        .truncatedTo(java.time.temporal.ChronoUnit.HOURS);
                bars.add(new KlineBar(intervalCode,
                        bucketStart.atZone(MARKET_ZONE).toInstant(),
                        new BigDecimal(row.get(1).asText()),
                        new BigDecimal(row.get(3).asText()),
                        new BigDecimal(row.get(4).asText()),
                        new BigDecimal(row.get(2).asText()),
                        numberOrNull(row.get(5).asText()),
                        row.size() > 7 ? numberOrNull(row.get(7).asText()) : null,
                        !bucketStart.plusHours(1).isAfter(LocalDateTime.now(MARKET_ZONE))));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 东财源数组为 [date, open, close, high, low, volume, amount, ...]。 */
    List<KlineBar> parseKline(String intervalCode, String body) {
        try {
            JsonNode rows = MAPPER.readTree(body).path("data").path("klines");
            if (!rows.isArray()) {
                return List.of();
            }
            List<KlineBar> bars = new ArrayList<>();
            for (JsonNode source : rows) {
                String[] fields = source.asText("").split(",");
                if (fields.length < 6) {
                    continue;
                }
                LocalDateTime bucketStart = "1D".equals(intervalCode)
                        ? LocalDate.parse(fields[0]).atStartOfDay()
                        : LocalDateTime.parse(fields[0].replace(" ", "T"))
                                .truncatedTo(java.time.temporal.ChronoUnit.HOURS);
                bars.add(new KlineBar(intervalCode, bucketStart.atZone(MARKET_ZONE).toInstant(),
                        new BigDecimal(fields[1]), new BigDecimal(fields[3]), new BigDecimal(fields[4]),
                        new BigDecimal(fields[2]), numberOrNull(fields[5]),
                        numberOrNull(fields.length > 6 ? fields[6] : null),
                        bucketStart.toLocalDate().isBefore(LocalDate.now(MARKET_ZONE))));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<KlineBar> fetchTencentMainlandKline(String symbol, String intervalCode) {
        String tencentSymbol = toTencentSymbol(symbol);
        boolean daily = "1D".equals(intervalCode);
        String body = daily
                ? restClient.get().uri(cnKlineFallbackUrl + tencentSymbol + ",day,,,400,qfq")
                        .retrieve().body(String.class)
                : restClient.get().uri(cnHourlyKlineFallbackUrl + tencentSymbol + ",m60,,320")
                        .retrieve().body(String.class);
        return daily ? parseTencentDailyKline(intervalCode, body)
                : parseTencentHourlyKline(intervalCode, body);
    }

    private static void appendHkHourlyBars(List<KlineBar> bars, String intervalCode,
                                           String dateText, JsonNode rows) {
        if (dateText.isBlank() || !rows.isArray()) {
            return;
        }
        LocalDate date;
        try {
            date = LocalDate.parse(dateText, DateTimeFormatter.BASIC_ISO_DATE);
        } catch (Exception ignored) {
            return;
        }
        Map<LocalDateTime, List<HkMinute>> buckets = new LinkedHashMap<>();
        BigDecimal previousVolume = BigDecimal.ZERO;
        BigDecimal previousAmount = BigDecimal.ZERO;
        for (JsonNode source : rows) {
            String[] fields = source.asText("").trim().split("\\s+");
            if (fields.length < 4 || fields[0].length() != 4) {
                continue;
            }
            try {
                int hour = Integer.parseInt(fields[0].substring(0, 2));
                int minute = Integer.parseInt(fields[0].substring(2, 4));
                LocalDateTime timestamp = date.atTime(hour, minute);
                BigDecimal cumulativeVolume = new BigDecimal(fields[2]);
                BigDecimal cumulativeAmount = new BigDecimal(fields[3]);
                BigDecimal volume = cumulativeVolume.subtract(previousVolume).max(BigDecimal.ZERO);
                BigDecimal amount = cumulativeAmount.subtract(previousAmount).max(BigDecimal.ZERO);
                previousVolume = cumulativeVolume;
                previousAmount = cumulativeAmount;
                LocalDateTime bucketStart = hkHourWindow(timestamp);
                buckets.computeIfAbsent(bucketStart, ignored -> new ArrayList<>())
                        .add(new HkMinute(timestamp, new BigDecimal(fields[1]), volume, amount));
            } catch (RuntimeException ignored) {
                // A malformed minute row is skipped without discarding the rest of the day.
            }
        }
        LocalDateTime now = LocalDateTime.now(MARKET_ZONE);
        for (Map.Entry<LocalDateTime, List<HkMinute>> entry : buckets.entrySet()) {
            List<HkMinute> minutes = entry.getValue();
            HkMinute first = minutes.get(0);
            HkMinute last = minutes.get(minutes.size() - 1);
            BigDecimal high = minutes.stream().map(HkMinute::price).max(BigDecimal::compareTo).orElseThrow();
            BigDecimal low = minutes.stream().map(HkMinute::price).min(BigDecimal::compareTo).orElseThrow();
            BigDecimal volume = minutes.stream().map(HkMinute::volume)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal amount = minutes.stream().map(HkMinute::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            LocalDateTime bucketStart = entry.getKey().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            bars.add(new KlineBar(intervalCode, bucketStart.atZone(MARKET_ZONE).toInstant(),
                    first.price(), high, low, last.price(), volume, amount,
                    !last.timestamp().isAfter(now)));
        }
    }

    private static LocalDateTime hkHourWindow(LocalDateTime timestamp) {
        java.time.LocalTime time = timestamp.toLocalTime();
        java.time.LocalTime start;
        if (!time.isAfter(java.time.LocalTime.of(10, 30))) {
            start = java.time.LocalTime.of(9, 30);
        } else if (!time.isAfter(java.time.LocalTime.of(11, 30))) {
            start = java.time.LocalTime.of(10, 30);
        } else if (!time.isAfter(java.time.LocalTime.NOON)) {
            start = java.time.LocalTime.of(11, 30);
        } else if (!time.isAfter(java.time.LocalTime.of(14, 0))) {
            start = java.time.LocalTime.of(13, 0);
        } else if (!time.isAfter(java.time.LocalTime.of(15, 0))) {
            start = java.time.LocalTime.of(14, 0);
        } else {
            start = java.time.LocalTime.of(15, 0);
        }
        return timestamp.toLocalDate().atTime(start);
    }

    private record HkMinute(LocalDateTime timestamp, BigDecimal price,
                            BigDecimal volume, BigDecimal amount) {
    }

    private static String toTencentSymbol(String symbol) {
        if (symbol.endsWith(".SH")) {
            return "sh" + symbol.substring(0, symbol.length() - 3);
        }
        if (symbol.endsWith(".SZ")) {
            return "sz" + symbol.substring(0, symbol.length() - 3);
        }
        if (symbol.endsWith(".BJ")) {
            return "bj" + symbol.substring(0, symbol.length() - 3);
        }
        if (symbol.endsWith(".HK")) {
            return "hk" + symbol.substring(0, symbol.length() - 3);
        }
        return symbol.toLowerCase();
    }

    private static String toEastMoneySecid(String symbol) {
        if (symbol.endsWith(".SH")) {
            return "1." + symbol.substring(0, symbol.length() - 3);
        }
        if (symbol.endsWith(".SZ") || symbol.endsWith(".BJ")) {
            return "0." + symbol.substring(0, symbol.length() - 3);
        }
        if (symbol.endsWith(".HK")) {
            return "116." + symbol.substring(0, symbol.length() - 3);
        }
        throw new IllegalArgumentException("Unsupported CN symbol: " + symbol);
    }

    /** 东方财富 suggest 同时返回股票、债券和板块，只保留当前市场准入支持的标的身份。 */
    List<InstrumentCandidate> parseSearch(String assetType, int limit, String body) {
        if (body == null || body.isBlank()
                || (assetType != null && !assetType.isBlank()
                && !STOCK_TYPE.equalsIgnoreCase(assetType))) {
            return List.of();
        }
        try {
            JsonNode rows = MAPPER.readTree(body).path("QuotationCodeTable").path("Data");
            if (!rows.isArray()) {
                return List.of();
            }
            List<InstrumentCandidate> candidates = new ArrayList<>();
            for (JsonNode row : rows) {
                InstrumentCandidate candidate = toInstrumentCandidate(row);
                if (candidate != null) {
                    candidates.add(candidate);
                    if (candidates.size() >= limit) {
                        break;
                    }
                }
            }
            return candidates;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static InstrumentCandidate toInstrumentCandidate(JsonNode row) {
        String code = text(row, "Code");
        String name = text(row, "Name");
        String classify = text(row, "Classify");
        String securityTypeName = text(row, "SecurityTypeName");
        if (code.isBlank() || name.isBlank()) {
            return null;
        }
        if ("AStock".equalsIgnoreCase(classify) || "NEEQ".equalsIgnoreCase(classify)) {
            String market = switch (securityTypeName) {
                case "沪A" -> "SSE";
                case "深A" -> "SZSE";
                case "京A" -> "BSE";
                default -> null;
            };
            if (market == null) {
                return null;
            }
            String suffix = switch (market) {
                case "SSE" -> ".SH";
                case "SZSE" -> ".SZ";
                case "BSE" -> ".BJ";
                default -> throw new IllegalStateException("Unexpected market: " + market);
            };
            return new InstrumentCandidate(market, code + suffix, name, STOCK_TYPE,
                    "CNY", "股", PROVIDER_NAME);
        }
        if ("HK".equalsIgnoreCase(classify)) {
            String symbol = code.chars().allMatch(Character::isDigit) && code.length() < 5
                    ? "0".repeat(5 - code.length()) + code : code;
            return new InstrumentCandidate("HKEX", symbol + ".HK", name, STOCK_TYPE,
                    "HKD", "股", PROVIDER_NAME);
        }
        return null;
    }

    private static String text(JsonNode row, String field) {
        return row.path(field).asText("").trim();
    }

    private static boolean supportsKlineInterval(String intervalCode) {
        return "1H".equals(intervalCode) || "1D".equals(intervalCode);
    }

    private static BigDecimal numberOrNull(String value) {
        try {
            return value == null || value.isBlank() ? null : new BigDecimal(value);
        } catch (Exception e) {
            return null;
        }
    }
}




