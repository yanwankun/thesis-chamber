package org.chamber.infra.market.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.chamber.infra.market.MarketDataProvider;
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
    private static final String INDEX_TYPE = "INDEX";
    private static final Set<String> SEARCHABLE_TYPES = Set.of(STOCK_TYPE, INDEX_TYPE);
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
    private final String cnFullHistoryKlineUrl;
    private final String cnHourlyKlineFallbackUrl;
    private final String searchUrl;
    private final String searchToken;
    private final RestClient restClient;

    public CnStockHttpProvider(
            @Value("${market.providers.cn.enabled:false}") boolean enabled,
            @Value("${market.providers.cn.search-enabled:true}") boolean searchEnabled,
            @Value("${market.providers.cn.quote-url:https://qt.gtimg.cn/q=}") String quoteUrl,
            @Value("${market.providers.cn.kline-url:https://push2his.eastmoney.com/api/qt/stock/kline/get}") String klineUrl,
            @Value("${market.providers.cn.hk-kline-url:https://ifzq.gtimg.cn/appstock/app/kline/kline?param=}") String hkKlineUrl,
            @Value("${market.providers.cn.hk-intraday-url:https://web.ifzq.gtimg.cn/appstock/app/day/query?code=}") String hkIntradayUrl,
            @Value("${market.providers.cn.kline-fallback-url:https://ifzq.gtimg.cn/appstock/app/kline/kline?param=}")
            String cnKlineFallbackUrl,
            @Value("${market.providers.cn.full-history-kline-url:https://ifzq.gtimg.cn/appstock/app/fqkline/get?param=}")
            String cnFullHistoryKlineUrl,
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
        this.cnFullHistoryKlineUrl = cnFullHistoryKlineUrl;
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
        if (keyword == null || keyword.isBlank() || !isSearchableType(assetType)) {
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
        Instant effectiveFrom = from == null ? Instant.EPOCH : from;
        Instant effectiveTo = to == null ? Instant.now() : to;
        boolean fullHistory = java.time.Duration.between(effectiveFrom, effectiveTo).toDays() > 366;
        if (symbol.endsWith(".HK") && !"1D".equals(intervalCode)) {
            // 腾讯港股分钟源只提供其自身保留的近期分时；5M 与 1H 都从真实分钟数据聚合。
            String body = restClient.get()
                    .uri(hkIntradayUrl + toTencentSymbol(symbol))
                    .retrieve().body(String.class);
            return parseTencentHkHourlyKline(intervalCode, body);
        }
        List<KlineBar> eastMoneyBars = fetchEastMoneyKline(symbol, intervalCode, effectiveFrom, effectiveTo, fullHistory);
        if (!eastMoneyBars.isEmpty()) {
            return eastMoneyBars;
        }
        if (fullHistory && "1D".equals(intervalCode)) {
            // 腾讯普通日线仅约 320 根；全历史必须走 fqkline 的分页接口，且只使用不复权 day 字段。
            return fetchTencentFullDailyKline(marketCode, symbol, effectiveFrom, effectiveTo);
        }
        return fetchTencentFallbackKline(symbol, intervalCode);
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

    /** 腾讯不复权日线数组：[date, open, close, high, low, volume, ...]。 */
    List<KlineBar> parseTencentDailyKline(String intervalCode, String body) {
        try {
            JsonNode data = MAPPER.readTree(body).path("data");
            if (!data.isObject() || data.isEmpty()) {
                return List.of();
            }
            JsonNode instrument = data.elements().next();
            JsonNode rows = instrument.path("day");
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

    /** 腾讯港股历史分时：按真实分钟价格与累计成交量聚合为 5M/1H，不使用日线伪造。 */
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
                    appendHkIntradayBars(bars, intervalCode, day.path("date").asText(), day.path("data"));
                }
            } else if (days.isObject()) {
                appendHkIntradayBars(bars, intervalCode, days.path("date").asText(), days.path("data"));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** 腾讯 A 股分钟数组：[yyyyMMddHHmm, open, close, high, low, volume, ...]。 */
    List<KlineBar> parseTencentHourlyKline(String intervalCode, String body) {
        try {
            JsonNode data = MAPPER.readTree(body).path("data");
            if (!data.isObject() || data.isEmpty()) {
                return List.of();
            }
            JsonNode instrument = data.elements().next();
            JsonNode rows = instrument.path("5M".equals(intervalCode) ? "m5" : "m60");
            if (!rows.isArray()) {
                return List.of();
            }
            List<KlineBar> bars = new ArrayList<>();
            for (JsonNode row : rows) {
                if (!row.isArray() || row.size() < 6) {
                    continue;
                }
                LocalDateTime timestamp = LocalDateTime.parse(
                        row.get(0).asText(), DateTimeFormatter.ofPattern("yyyyMMddHHmm"));
                LocalDateTime bucketStart = bucketStart(timestamp, intervalCode);
                bars.add(new KlineBar(intervalCode,
                        bucketStart.atZone(MARKET_ZONE).toInstant(),
                        new BigDecimal(row.get(1).asText()),
                        new BigDecimal(row.get(3).asText()),
                        new BigDecimal(row.get(4).asText()),
                        new BigDecimal(row.get(2).asText()),
                        numberOrNull(row.get(5).asText()),
                        row.size() > 7 ? numberOrNull(row.get(7).asText()) : null,
                        !bucketStart.plus("5M".equals(intervalCode) ? java.time.Duration.ofMinutes(5) : java.time.Duration.ofHours(1))
                                .isAfter(LocalDateTime.now(MARKET_ZONE))));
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
                        : bucketStart(LocalDateTime.parse(fields[0].replace(" ", "T")), intervalCode);
                bars.add(new KlineBar(intervalCode, bucketStart.atZone(MARKET_ZONE).toInstant(),
                        new BigDecimal(fields[1]), new BigDecimal(fields[3]), new BigDecimal(fields[4]),
                        new BigDecimal(fields[2]), numberOrNull(fields[5]),
                        numberOrNull(fields.length > 6 ? fields[6] : null),
                        "1D".equals(intervalCode)
                                ? bucketStart.toLocalDate().isBefore(LocalDate.now(MARKET_ZONE))
                                : !bucketStart.plus("5M".equals(intervalCode)
                                        ? java.time.Duration.ofMinutes(5) : java.time.Duration.ofHours(1))
                                        .isAfter(LocalDateTime.now(MARKET_ZONE))));
            }
            return bars;
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<KlineBar> fetchEastMoneyKline(String symbol, String intervalCode,
                                               Instant from, Instant to, boolean fullHistory) {
        String secid = toEastMoneySecid(symbol);
        int klt = switch (intervalCode) {
            case "1D" -> 101;
            case "5M" -> 5;
            default -> 60;
        };
        String begin = LocalDate.ofInstant(from, MARKET_ZONE).format(EAST_MONEY_DATE);
        String end = LocalDate.ofInstant(to, MARKET_ZONE).format(EAST_MONEY_DATE);
        String limit = fullHistory ? "1000000" : ("1D".equals(intervalCode) ? "1000" : "10000");
        try {
            String body = restClient.get()
                    .uri(klineUrl + "?secid={secid}&fields1=f1,f2,f3,f4,f5,f6"
                                    + "&fields2=f51,f52,f53,f54,f55,f56,f57,f58,f59,f60,f61"
                                    + "&klt={klt}&fqt=0&beg={beg}&end={end}&lmt={limit}",
                            secid, klt, begin, end, limit)
                    .retrieve().body(String.class);
            return parseKline(intervalCode, body);
        } catch (RuntimeException failure) {
            log.warn("EastMoney K-line request failed: symbol={}, interval={}, reason={}",
                    symbol, intervalCode, failure.getMessage());
            return List.of();
        }
    }

    /** 腾讯 fqkline 接口按结束日期分页；只合并 day（不复权），qfqday 不进入 K 线存储。 */
    private List<KlineBar> fetchTencentFullDailyKline(String marketCode, String symbol,
                                                     Instant from, Instant to) {
        String tencentSymbol = toTencentSymbol(symbol);
        LocalDate startDate = LocalDate.ofInstant(from, MARKET_ZONE);
        LocalDate endDate = LocalDate.ofInstant(to, MARKET_ZONE);
        Map<Instant, KlineBar> merged = new LinkedHashMap<>();
        int pages = 0;
        try {
            while (!endDate.isBefore(startDate) && pages < 40) {
                String body = fetchFullDailyPage(tencentSymbol, startDate, endDate, marketCode, symbol);
                List<KlineBar> page = parseTencentDailyKline("1D", body);
                if (page.isEmpty()) {
                    break;
                }
                for (KlineBar bar : page) {
                    if (!bar.bucketStart().isBefore(from) && !bar.bucketStart().isAfter(to)) {
                        merged.putIfAbsent(bar.bucketStart(), bar);
                    }
                }
                LocalDate earliest = LocalDate.ofInstant(page.get(0).bucketStart(), MARKET_ZONE);
                if (!earliest.isAfter(startDate)) {
                    break;
                }
                LocalDate nextEnd = earliest.minusDays(1);
                if (!nextEnd.isBefore(endDate)) {
                    break;
                }
                endDate = nextEnd;
                pages++;
            }
            List<KlineBar> bars = merged.values().stream()
                    .sorted(Comparator.comparing(KlineBar::bucketStart))
                    .toList();
            if (bars.isEmpty()) {
                log.warn("Tencent full-history daily K-line unavailable: market={}, symbol={}, from={}, to={}",
                        marketCode, symbol, from, to);
            }
            return bars;
        } catch (RuntimeException failure) {
            log.warn("Tencent full-history daily K-line request failed: market={}, symbol={}, reason={}",
                    marketCode, symbol, failure.getMessage());
            return List.of();
        }
    }
    /**
     * fqkline 触发腾讯 WAF（501 拦截页）时指数退避重试；连续快速回补极易触发，冷却数秒后即可恢复。
     */
    private String fetchFullDailyPage(String tencentSymbol, LocalDate startDate, LocalDate endDate,
                                      String marketCode, String symbol) {
        long backoffMs = 3_000L;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return restClient.get()
                        .uri(cnFullHistoryKlineUrl + tencentSymbol + ",day,"
                                + startDate + "," + endDate + ",640,")
                        .retrieve().body(String.class);
            } catch (RuntimeException failure) {
                if (attempt == 2) {
                    throw failure;
                }
                log.warn("Tencent full-history daily K-line throttled, retrying: market={}, symbol={}, attempt={}, reason={}",
                        marketCode, symbol, attempt + 1, failure.getMessage());
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw failure;
                }
                backoffMs = Math.min(backoffMs * 2, 15_000L);
            }
        }
        throw new IllegalStateException("unreachable");
    }

    private List<KlineBar> fetchTencentFallbackKline(String symbol, String intervalCode) {
        String tencentSymbol = toTencentSymbol(symbol);
        String dailyUrl = symbol.endsWith(".HK") ? hkKlineUrl : cnKlineFallbackUrl;
        String body = "1D".equals(intervalCode)
                ? restClient.get().uri(dailyUrl + tencentSymbol + ",day,,,320")
                        .retrieve().body(String.class)
                : restClient.get().uri(cnHourlyKlineFallbackUrl + tencentSymbol + ","
                        + ("5M".equals(intervalCode) ? "m5" : "m60") + ",,320")
                        .retrieve().body(String.class);
        return "1D".equals(intervalCode)
                ? parseTencentDailyKline(intervalCode, body)
                : parseTencentHourlyKline(intervalCode, body);
    }

    private static LocalDateTime bucketStart(LocalDateTime timestamp, String intervalCode) {
        if ("5M".equals(intervalCode)) {
            return timestamp.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
                    .minusMinutes(timestamp.getMinute() % 5);
        }
        return timestamp.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
    }

    private static void appendHkIntradayBars(List<KlineBar> bars, String intervalCode,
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
                LocalDateTime bucketStart = "5M".equals(intervalCode)
                        ? bucketStart(timestamp, intervalCode) : hkHourWindow(timestamp);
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
            LocalDateTime bucketStart = "5M".equals(intervalCode) ? entry.getKey()
                    : entry.getKey().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            boolean closed = "5M".equals(intervalCode)
                    ? !bucketStart.plusMinutes(5).isAfter(now)
                    : !last.timestamp().isAfter(now);
            bars.add(new KlineBar(intervalCode, bucketStart.atZone(MARKET_ZONE).toInstant(),
                    first.price(), high, low, last.price(), volume, amount, closed));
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
        if (body == null || body.isBlank() || !isSearchableType(assetType)) {
            return List.of();
        }
        String requestedType = assetType == null || assetType.isBlank()
                ? null : assetType.trim().toUpperCase(Locale.ROOT);
        try {
            JsonNode rows = MAPPER.readTree(body).path("QuotationCodeTable").path("Data");
            if (!rows.isArray()) {
                return List.of();
            }
            List<InstrumentCandidate> candidates = new ArrayList<>();
            for (JsonNode row : rows) {
                InstrumentCandidate candidate = toInstrumentCandidate(row);
                if (candidate == null
                        || (requestedType != null && !requestedType.equals(candidate.assetType()))) {
                    continue;
                }
                candidates.add(candidate);
                if (candidates.size() >= limit) {
                    break;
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
        if ("Index".equalsIgnoreCase(classify) || "34".equals(text(row, "JYS"))) {
            return toIndexCandidate(code, name, row);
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

    /** 东财沪市指数 JYS=1；深市指数 JYS=5 且 MarketType=2；北交所指数 JYS=34。 */
    private static InstrumentCandidate toIndexCandidate(String code, String name, JsonNode row) {
        if (!code.matches("[0-9]{6}")) {
            return null;
        }
        if ("1".equals(text(row, "JYS"))) {
            return new InstrumentCandidate("SSE_INDEX", code + ".SH", name, INDEX_TYPE,
                    "CNY", "点", PROVIDER_NAME);
        }
        if ("5".equals(text(row, "JYS")) && "2".equals(text(row, "MarketType"))) {
            return new InstrumentCandidate("SZSE_INDEX", code + ".SZ", name, INDEX_TYPE,
                    "CNY", "点", PROVIDER_NAME);
        }
        if ("34".equals(text(row, "JYS"))) {
            return new InstrumentCandidate("BSE_INDEX", code + ".BJ", name, INDEX_TYPE,
                    "CNY", "点", PROVIDER_NAME);
        }
        return null;
    }

    private static boolean isSearchableType(String assetType) {
        return assetType == null || assetType.isBlank()
                || SEARCHABLE_TYPES.contains(assetType.trim().toUpperCase(Locale.ROOT));
    }

    private static String text(JsonNode row, String field) {
        return row.path(field).asText("").trim();
    }

    private static boolean supportsKlineInterval(String intervalCode) {
        return "5M".equals(intervalCode) || "1H".equals(intervalCode) || "1D".equals(intervalCode);
    }

    private static BigDecimal numberOrNull(String value) {
        try {
            return value == null || value.isBlank() ? null : new BigDecimal(value);
        } catch (Exception e) {
            return null;
        }
    }
}




