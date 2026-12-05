package org.chamber.app.market;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.infra.market.MarketDataProvider;

/**
 * 069/070：K线唯一写入入口。
 * - 重复抓取按 uk_symbol_bucket 覆盖同桶，amount 允许保留 NULL；
 * - OHLC 不合法整根丢弃，禁止用空响应覆盖有效历史。
 */
@Service
public class KlineStorageService {
    private static final Logger log = LoggerFactory.getLogger(KlineStorageService.class);
    public static final Set<String> STORED_INTERVALS = Set.of("5M", "1H", "4H", "1D");

    private final MktKlineMapper mapper;
    private final ProviderHealthService healthService;

    public KlineStorageService(MktKlineMapper mapper, ProviderHealthService healthService) {
        this.mapper = mapper;
        this.healthService = healthService;
    }

    @Transactional
    public MktKline write(String marketCode, String assetType, String symbol, String currency,
                          MarketDataProvider.KlineBar bar, String providerName) {
        MktKline row = toRow(marketCode, assetType, symbol, currency, bar, providerName);
        validate(row);
        MktKline existing = selectOne(row.getMarketCode(), row.getSymbol(),
                row.getIntervalCode(), row.getBucketStart());
        if (existing == null) {
            try {
                mapper.insert(row);
                healthService.success(providerName, Set.of("KLINE"), 0);
                return row;
            } catch (DuplicateKeyException e) {
                existing = selectOne(row.getMarketCode(), row.getSymbol(),
                        row.getIntervalCode(), row.getBucketStart());
                if (existing == null) {
                    throw e;
                }
            }
        }
        copyMutable(row, existing);
        mapper.updateById(existing);
        return existing;
    }

    /**
     * 批量落库：一次范围预取已有桶、整个批次单事务提交，消除逐根 SELECT 与逐根 commit。
     * OHLC 校验仍逐根执行；批量路径不再逐根刷新 provider 健康表（调用方已记录整体结果）。
     */
    @Transactional
    public int writeBatch(String marketCode, String assetType, String symbol, String currency,
                          List<MarketDataProvider.KlineBar> bars, String providerName) {
        if (bars == null || bars.isEmpty()) {
            return 0;
        }
        Map<String, List<MktKline>> byInterval = new LinkedHashMap<>();
        for (MarketDataProvider.KlineBar bar : bars) {
            if (bar == null) {
                continue;
            }
            MktKline row = toRow(marketCode, assetType, symbol, currency, bar, providerName);
            validate(row);
            byInterval.computeIfAbsent(row.getIntervalCode(), key -> new ArrayList<>()).add(row);
        }
        int written = 0;
        for (List<MktKline> rows : byInterval.values()) {
            LocalDateTime min = rows.get(0).getBucketStart();
            LocalDateTime max = min;
            for (MktKline row : rows) {
                if (row.getBucketStart().isBefore(min)) {
                    min = row.getBucketStart();
                }
                if (row.getBucketStart().isAfter(max)) {
                    max = row.getBucketStart();
                }
            }
            Map<LocalDateTime, MktKline> existingByBucket = mapper.selectList(new QueryWrapper<MktKline>()
                            .eq("market_code", marketCode).eq("symbol", symbol)
                            .eq("interval_code", rows.get(0).getIntervalCode())
                            .ge("bucket_start", min).le("bucket_start", max))
                    .stream()
                    .collect(java.util.stream.Collectors.toMap(
                            MktKline::getBucketStart, row -> row, (left, right) -> left));
            for (MktKline row : rows) {
                MktKline existing = existingByBucket.get(row.getBucketStart());
                if (existing == null) {
                    try {
                        mapper.insert(row);
                    } catch (DuplicateKeyException e) {
                        existing = selectOne(marketCode, symbol, row.getIntervalCode(), row.getBucketStart());
                        if (existing == null) {
                            throw e;
                        }
                        copyMutable(row, existing);
                        mapper.updateById(existing);
                    }
                } else {
                    copyMutable(row, existing);
                    mapper.updateById(existing);
                }
                written++;
            }
        }
        return written;
    }

    /** 从已落库 1H 派生 4H/1D；只按完全有值的源桶聚合，不做线性补值。 */
    @Transactional
    public int deriveHigherIntervals(String marketCode, String assetType, String symbol, String currency,
                                     LocalDateTime fromInclusive, LocalDateTime toExclusive,
                                     String providerName) {
        List<MktKline> hourly = mapper.selectList(new QueryWrapper<MktKline>()
                .eq("market_code", marketCode).eq("symbol", symbol).eq("interval_code", "1H")
                .ge("bucket_start", fromInclusive).lt("bucket_start", toExclusive)
                .orderByAsc("bucket_start").orderByAsc("id"));
        int written = deriveFourHourIntervals(marketCode, assetType, symbol, currency, hourly, providerName);
        written += deriveByDay(marketCode, assetType, symbol, currency, hourly, providerName);
        return written;
    }

    /** 首轮回补可先由有限小时的 1H 数据派生 4H，再由 Provider 原生 4H 覆盖。 */
    @Transactional
    public int deriveFourHourIntervals(String marketCode, String assetType, String symbol, String currency,
                                       LocalDateTime fromInclusive, LocalDateTime toExclusive,
                                       String providerName) {
        List<MktKline> hourly = mapper.selectList(new QueryWrapper<MktKline>()
                .eq("market_code", marketCode).eq("symbol", symbol).eq("interval_code", "1H")
                .ge("bucket_start", fromInclusive).lt("bucket_start", toExclusive)
                .orderByAsc("bucket_start").orderByAsc("id"));
        return deriveFourHourIntervals(marketCode, assetType, symbol, currency, hourly, providerName);
    }

    /** 股票按交易所时钟的 4 小时桶聚合，午休不跨桶；每个交易日通常产生上午、下午两根。 */
    @Transactional
    public int deriveSessionFourHourIntervals(String marketCode, String assetType, String symbol, String currency,
                                              LocalDateTime fromInclusive, LocalDateTime toExclusive,
                                              String providerName) {
        List<MktKline> hourly = mapper.selectList(new QueryWrapper<MktKline>()
                .eq("market_code", marketCode).eq("symbol", symbol).eq("interval_code", "1H")
                .ge("bucket_start", fromInclusive).lt("bucket_start", toExclusive)
                .orderByAsc("bucket_start").orderByAsc("id"));
        var byWindow = hourly.stream().collect(java.util.stream.Collectors.groupingBy(
                row -> row.getBucketStart()
                        .withHour((row.getBucketStart().getHour() / 4) * 4)
                        .withMinute(0).withSecond(0).withNano(0),
                java.util.LinkedHashMap::new,
                java.util.stream.Collectors.toList()));
        List<MarketDataProvider.KlineBar> derivedBars = new ArrayList<>();
        int written = 0;
        for (var entry : byWindow.entrySet()) {
            var rows = entry.getValue();
            if (rows.size() < 2) {
                continue;
            }
            MktKline first = rows.get(0);
            MktKline last = rows.get(rows.size() - 1);
            BigDecimal volume = rows.stream().map(MktKline::getVolume)
                    .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal amount = rows.stream().allMatch(row -> row.getAmount() != null)
                    ? rows.stream().map(MktKline::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add) : null;
            boolean closed = rows.stream().allMatch(row -> row.getClosed() != null && row.getClosed() == 1);
            MarketDataProvider.KlineBar bar = new MarketDataProvider.KlineBar(
                    "4H", entry.getKey().atZone(java.time.ZoneId.systemDefault()).toInstant(),
                    first.getOpen(),
                    rows.stream().map(MktKline::getHigh).reduce(BigDecimal::max).orElseThrow(),
                    rows.stream().map(MktKline::getLow).reduce(BigDecimal::min).orElseThrow(),
                    last.getClose(), volume, amount, closed);
            derivedBars.add(bar);
            written++;
        }
        return writeBatch(marketCode, assetType, symbol, currency, derivedBars, providerName);
    }

    private int deriveFourHourIntervals(String marketCode, String assetType, String symbol, String currency,
                                        List<MktKline> hourly, String providerName) {
        return derive(marketCode, assetType, symbol, currency, hourly, 4, "4H", providerName);
    }

    private int derive(String marketCode, String assetType, String symbol, String currency, List<MktKline> hourly,
                       int bucketsPerGroup, String targetInterval, String providerName) {
        List<MarketDataProvider.KlineBar> derivedBars = new ArrayList<>();
        for (int start = 0; start < hourly.size(); start += bucketsPerGroup) {
            var group = hourly.subList(start, Math.min(start + bucketsPerGroup, hourly.size()));
            var normalized = normalize(group, targetInterval);
            if (normalized.isEmpty() || !aligned(normalized.get(0).getBucketStart(), targetInterval)) {
                continue;
            }
            derivedBars.add(storageBar(normalized, targetInterval));
        }
        return writeBatch(marketCode, assetType, symbol, currency, derivedBars, providerName);
    }

    private int deriveByDay(String marketCode, String assetType, String symbol, String currency,
                            List<MktKline> hourly, String providerName) {
        var byDay = hourly.stream().collect(java.util.stream.Collectors.groupingBy(
                row -> row.getBucketStart().toLocalDate(),
                java.util.LinkedHashMap::new,
                java.util.stream.Collectors.toList()));
        List<MarketDataProvider.KlineBar> derivedBars = new ArrayList<>();
        for (var rows : byDay.values()) {
            var normalized = normalize(rows, "1D");
            if (normalized.isEmpty()) {
                continue;
            }
            derivedBars.add(storageBar(normalized, "1D"));
        }
        return writeBatch(marketCode, assetType, symbol, currency, derivedBars, providerName);
    }

    /** 确保组内桶连续；缺口时只聚合首个连续段，缺口后的半段不虚构。 */
    private List<MktKline> normalize(List<MktKline> group, String targetInterval) {
        if (group.isEmpty()) {
            return group;
        }
        var result = new java.util.ArrayList<MktKline>();
        result.add(group.get(0));
        for (int i = 1; i < group.size(); i++) {
            if (Duration.between(result.get(result.size() - 1).getBucketStart(),
                    group.get(i).getBucketStart()).compareTo(Duration.ofHours(1)) != 0) {
                break;
            }
            result.add(group.get(i));
        }
        int expected = "1D".equals(targetInterval) ? Math.min(24, result.size()) : Math.min(4, result.size());
        return result.size() >= expected ? result : List.of();
    }

    private boolean aligned(LocalDateTime bucketStart, String interval) {
        if ("1D".equals(interval)) {
            return bucketStart.toLocalTime().equals(java.time.LocalTime.MIDNIGHT);
        }
        return bucketStart.getHour() % 4 == 0 && bucketStart.getMinute() == 0 && bucketStart.getSecond() == 0;
    }

    private void write(MarketDataProvider.KlineBar bar, String marketCode, String assetType, String symbol,
                       String currency, String providerName) {
        MktKline row = toRow(marketCode, assetType, symbol, currency, bar, providerName);
        validate(row);
        MktKline existing = selectOne(marketCode, symbol, row.getIntervalCode(), row.getBucketStart());
        if (existing == null) {
            mapper.insert(row);
        } else {
            copyMutable(row, existing);
            mapper.updateById(existing);
        }
    }

    private MarketDataProvider.KlineBar storageBar(List<MktKline> rows, String targetInterval) {
        MktKline first = rows.get(0);
        MktKline last = rows.get(rows.size() - 1);
        BigDecimal high = rows.stream().map(MktKline::getHigh).reduce(BigDecimal::max).orElseThrow();
        BigDecimal low = rows.stream().map(MktKline::getLow).reduce(BigDecimal::min).orElseThrow();
        BigDecimal volume = rows.stream().map(MktKline::getVolume)
                .filter(value -> value != null).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal amount = null;
        if (rows.stream().allMatch(row -> row.getAmount() != null)) {
            amount = rows.stream().map(MktKline::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return new MarketDataProvider.KlineBar(targetInterval,
                first.getBucketStart().atZone(java.time.ZoneId.systemDefault()).toInstant(), first.getOpen(),
                high, low, last.getClose(), volume, amount, last.getClosed() != null && last.getClosed() == 1);
    }

    public static void validate(MktKline row) {
        if (!STORED_INTERVALS.contains(row.getIntervalCode())) {
            throw new IllegalArgumentException("K线 interval 只支持 5M|1H|4H|1D");
        }
        if (row.getBucketStart().isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("K线桶不可晚于当前时间");
        }
        if (row.getOpen().signum() < 0
                || row.getHigh().signum() < 0
                || row.getLow().signum() < 0
                || row.getClose().signum() < 0) {
            throw new IllegalArgumentException("K线 OHLC 不能为负");
        }
        if (row.getHigh().compareTo(max(row.getOpen(), row.getClose())) < 0
                || row.getLow().compareTo(min(row.getOpen(), row.getClose())) > 0) {
            throw new IllegalArgumentException("K线 OHLC 不合法");
        }
        if (row.getBucketStart().getSecond() != 0 || row.getBucketStart().getNano() != 0) {
            throw new IllegalArgumentException("K线桶边界必须整秒且不含纳秒");
        }
        if ("5M".equals(row.getIntervalCode())) {
            if (row.getBucketStart().getMinute() % 5 != 0) {
                throw new IllegalArgumentException("5M 桶必须从 5 分钟边界起算");
            }
        } else if (row.getBucketStart().getMinute() != 0) {
            throw new IllegalArgumentException("1H/4H/1D K线桶边界必须整点");
        }
        if ("4H".equals(row.getIntervalCode()) && row.getBucketStart().getHour() % 4 != 0) {
            throw new IllegalArgumentException("4H 桶必须从 00/04/08/12/16/20 起算");
        }
        if ("1D".equals(row.getIntervalCode()) && !isAcceptedDailyBucketStart(row.getBucketStart())) {
            throw new IllegalArgumentException("1D bucket must start at local midnight or UTC midnight");
        }
    }

    /** 1D bucket may start at local midnight (A-share/SGE) or at the local mapping of UTC midnight (Binance daily). */
    private static boolean isAcceptedDailyBucketStart(LocalDateTime bucketStart) {
        java.time.LocalTime time = bucketStart.toLocalTime();
        if (time.equals(java.time.LocalTime.MIDNIGHT)) {
            return true;
        }
        // China is UTC+8 with no DST, so UTC midnight maps to a fixed local time; derive it from EPOCH instead of hardcoding.
        java.time.LocalTime utcMidnightLocal = LocalDateTime.ofInstant(
                Instant.EPOCH, ZoneId.systemDefault()).toLocalTime();
        return time.equals(utcMidnightLocal);
    }

    private MktKline toRow(String marketCode, String assetType, String symbol, String currency,
                           MarketDataProvider.KlineBar bar, String providerName) {
        MktKline row = new MktKline();
        row.setMarketCode(marketCode);
        row.setAssetType(assetType);
        row.setSymbol(symbol);
        row.setIntervalCode(bar.intervalCode());
        row.setBucketStart(LocalDateTime.ofInstant(bar.bucketStart(), java.time.ZoneId.systemDefault()));
        row.setOpen(bar.open());
        row.setHigh(bar.high());
        row.setLow(bar.low());
        row.setClose(bar.close());
        row.setVolume(bar.volume());
        row.setAmount(bar.turnover());
        row.setCurrency(currency);
        row.setSource(providerName);
        row.setClosed(bar.closed() ? 1 : 0);
        return row;
    }

    private void copyMutable(MktKline source, MktKline target) {
        target.setAssetType(source.getAssetType());
        target.setOpen(source.getOpen());
        target.setHigh(source.getHigh());
        target.setLow(source.getLow());
        target.setClose(source.getClose());
        target.setVolume(source.getVolume());
        target.setAmount(source.getAmount());
        target.setCurrency(source.getCurrency());
        target.setSource(source.getSource());
        target.setClosed(source.getClosed());
    }

    private MktKline selectOne(String marketCode, String symbol, String interval, LocalDateTime bucketStart) {
        return mapper.selectOne(new QueryWrapper<MktKline>()
                .eq("market_code", marketCode).eq("symbol", symbol)
                .eq("interval_code", interval).eq("bucket_start", bucketStart)
                .last("LIMIT 1"));
    }

    private static BigDecimal max(BigDecimal left, BigDecimal right) {
        return left.max(right);
    }

    private static BigDecimal min(BigDecimal left, BigDecimal right) {
        return left.min(right);
    }
}


