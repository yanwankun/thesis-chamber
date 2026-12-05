package org.chamber.app.market;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.dao.market.MktPriceSnapshot;
import org.chamber.dao.market.MktPriceSnapshotMapper;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;

/**
 * 039：估值/记账共用的报价解析入口。
 * 有效价精确复用；闭市或取价失败允许配置窗口内沿用；完全缺失时只报告，不用未来价伪造。
 */
@Service
public class PriceService {
    private static final Logger log = LoggerFactory.getLogger(PriceService.class);

    public record ResolvedPrice(String marketCode, String symbol, BigDecimal price,
                                LocalDateTime capturedAt, boolean stale, boolean reused) {}

    public record MissingQuote(String marketCode, String symbol, String reason) {}

    private final MktPriceSnapshotMapper snapshotMapper;
    private final MktKlineMapper klineMapper;
    private final MktMarketMapper marketMapper;
    private final MarketDataProviderRouter router;
    private final Duration reuseWindow;

    public PriceService(MktPriceSnapshotMapper snapshotMapper,
                        MktKlineMapper klineMapper,
                        MktMarketMapper marketMapper,
                        MarketDataProviderRouter router,
                        org.springframework.core.env.Environment environment) {
        this.snapshotMapper = snapshotMapper;
        this.klineMapper = klineMapper;
        this.marketMapper = marketMapper;
        this.router = router;
        long hours = environment.getProperty("ledger.price.reuse-hours", Long.class, 24L);
        this.reuseWindow = Duration.ofHours(hours);
    }

    // 查询页允许缺价并继续展示资产；内部异常不能将外层只读事务标记为回滚。
    @Transactional(noRollbackFor = BizException.class)
    public ResolvedPrice resolve(String marketCode, String classCode, String symbol,
                                 String currency, LocalDateTime at, boolean allowFetch) {
        return resolve(marketCode, classCode, symbol, currency, at, allowFetch, false);
    }

    /**
     * 077/078：PAUSED 标的允许使用最后有效价且不受 24h 沿用窗口限制（ignoreReuseWindow=true），
     * 避免暂停采集后总资产瞬间缩水或 48h 后缺价失败。其余调用保持窗口约束。
     */
    @Transactional(noRollbackFor = BizException.class)
    public ResolvedPrice resolve(String marketCode, String classCode, String symbol,
                                 String currency, LocalDateTime at, boolean allowFetch,
                                 boolean ignoreReuseWindow) {
        MktPriceSnapshot exact = selectOne(marketCode, symbol, at);
        if (exact != null) {
            return new ResolvedPrice(marketCode, symbol, exact.getPrice(), exact.getCapturedAt(),
                    exact.getStale() == 1, true);
        }

        MktKline hourly = selectMatchingHourly(marketCode, symbol, currency, at);
        if (hourly != null) {
            return new ResolvedPrice(marketCode, symbol, hourly.getClose(),
                    hourly.getBucketStart(), false, true);
        }

        MktPriceSnapshot latest = selectLatest(marketCode, symbol, at);
        MktKline latestClosed = selectLatestClosedHourly(marketCode, symbol, currency, at);
        if (latestClosed != null
                && (latest == null || latestClosed.getBucketStart().isAfter(latest.getCapturedAt()))
                && (ignoreReuseWindow
                || Duration.between(latestClosed.getBucketStart(), at).compareTo(reuseWindow) <= 0)) {
            return new ResolvedPrice(marketCode, symbol, latestClosed.getClose(),
                    latestClosed.getBucketStart(), true, true);
        }
        if (latest != null && (ignoreReuseWindow
                || Duration.between(latest.getCapturedAt(), at).compareTo(reuseWindow) <= 0)) {
            return new ResolvedPrice(marketCode, symbol, latest.getPrice(), latest.getCapturedAt(),
                    latest.getStale() == 1, true);
        }

        if (allowFetch) {
            MktMarket market = marketMapper.selectById(marketCode);
            String providerName = market == null ? null : market.getProvider();
            MarketDataProvider provider = router.route(providerName);
            Optional<MarketDataProvider.Quote> fetched = provider.fetchQuote(marketCode, symbol);
            if (fetched.isPresent()) {
                return storeFetchedQuote(fetched.get(), marketCode, symbol, currency, providerName, provider.getClass().getSimpleName(), at);
            }
        }

        throw missing(marketCode, classCode, symbol, latest == null
                ? "没有可用报价或对应小时 K 线"
                : "最近报价超出沿用窗口: " + latest.getCapturedAt());
    }

    /**
     * K 线页专用：交易中优先取 Provider 实时价，绕开当前未收盘 1H 桶；
     * Provider 不可用时仍回退普通 resolve，避免页面因一次外呼失败无价。
     */
    public ResolvedPrice resolveLive(String marketCode, String classCode, String symbol,
                                     String currency, LocalDateTime at, boolean allowFetch) {
        if (allowFetch) {
            MktMarket market = marketMapper.selectById(marketCode);
            String providerName = market == null ? null : market.getProvider();
            MarketDataProvider provider = router.route(providerName);
            if (provider.capabilities().quote()) {
                Optional<MarketDataProvider.Quote> fetched = provider.fetchQuote(marketCode, symbol);
                if (fetched.isPresent()
                        && marketCode.equals(fetched.get().marketCode())
                        && symbol.equals(fetched.get().symbol())) {
                    return storeFetchedQuote(fetched.get(), marketCode, symbol, currency, providerName, provider.getClass().getSimpleName(), at);
                }
            }
        }
        // 休市列表/图尾价允许使用超过 24h 的本地收盘价，前端已用 sessionOpen/stale 标记陈旧。
        return resolve(marketCode, classCode, symbol, currency, at, false, !allowFetch);
    }

    private ResolvedPrice storeFetchedQuote(MarketDataProvider.Quote quote, String marketCode,
                                            String symbol, String currency, String providerName, String source,
                                            LocalDateTime at) {
        LocalDateTime capturedAt = LocalDateTime.from(quote.capturedAt().atZone(java.time.ZoneId.systemDefault()));
        if (capturedAt.isAfter(at)) {
            capturedAt = at;
        }
        MktPriceSnapshot row = new MktPriceSnapshot();
        row.setMarketCode(marketCode);
        row.setSymbol(symbol);
        row.setCurrency(currency);
        row.setPrice(quote.price());
        row.setCapturedAt(capturedAt);
        row.setSource(source);
        row.setStale(quote.stale() ? 1 : 0);
        row.setProvider(providerName);
        try {
            snapshotMapper.insert(row);
        } catch (DuplicateKeyException ignored) {
            // 并发取价已有同刻全局快照，读取现值保证同标的同用户共用同一输入。
            MktPriceSnapshot concurrent = selectOne(marketCode, symbol, capturedAt);
            if (concurrent != null) {
                return new ResolvedPrice(marketCode, symbol, concurrent.getPrice(), capturedAt,
                        concurrent.getStale() == 1, true);
            }
        }
        return new ResolvedPrice(marketCode, symbol, quote.price(), capturedAt, quote.stale(), false);
    }
    /** 历史回补预筛：只检查本地已有输入，不触发 Provider 或缺价告警。 */
    public boolean hasStoredPrice(String marketCode, String symbol, String currency, LocalDateTime at) {
        if (selectOne(marketCode, symbol, at) != null
                || selectMatchingHourly(marketCode, symbol, currency, at) != null) return true;
        MktPriceSnapshot latest = selectLatest(marketCode, symbol, at);
        MktKline latestClosed = selectLatestClosedHourly(marketCode, symbol, currency, at);
        return (latest != null && Duration.between(latest.getCapturedAt(), at).compareTo(reuseWindow) <= 0)
                || (latestClosed != null && Duration.between(latestClosed.getBucketStart(), at)
                .compareTo(reuseWindow) <= 0);
    }

    /**
     * 记账专用报价：有对应小时 K 线则使用该小时 K 线；没有时使用成交价物化。
     * 物化后同一交易的后续估值可直接复用，不再要求分钟级快照。
     */
    public ResolvedPrice resolveForTrade(String marketCode, String classCode, String symbol,
                                         String currency, LocalDateTime at, BigDecimal tradePrice) {
        MktPriceSnapshot exact = selectOne(marketCode, symbol, at);
        if (exact != null) {
            return new ResolvedPrice(marketCode, symbol, exact.getPrice(), exact.getCapturedAt(),
                    exact.getStale() == 1, true);
        }
        MktKline hourly = selectMatchingHourly(marketCode, symbol, currency, at);
        ResolvedPrice resolved = hourly != null
                ? new ResolvedPrice(marketCode, symbol, hourly.getClose(), hourly.getBucketStart(), false, true)
                : new ResolvedPrice(marketCode, symbol, tradePrice, at, false, false);
        if (resolved.price() == null || resolved.price().signum() <= 0) {
            throw missing(marketCode, classCode, symbol, "没有对应小时 K 线且成交价非法");
        }
        MktPriceSnapshot row = new MktPriceSnapshot();
        row.setMarketCode(marketCode);
        row.setSymbol(symbol);
        row.setCurrency(currency);
        row.setPrice(resolved.price());
        row.setCapturedAt(at);
        row.setSource("TRADE_RESOLUTION");
        row.setStale(resolved.stale() ? 1 : 0);
        row.setProvider("LEDGER");
        try {
            snapshotMapper.insert(row);
            return new ResolvedPrice(marketCode, symbol, row.getPrice(), at, row.getStale() == 1, false);
        } catch (DuplicateKeyException ignored) {
            MktPriceSnapshot concurrent = selectOne(marketCode, symbol, at);
            return concurrent == null ? resolved
                    : new ResolvedPrice(marketCode, symbol, concurrent.getPrice(), at,
                    concurrent.getStale() == 1, true);
        }
    }

    public BizException missing(String marketCode, String classCode, String symbol, String reason) {
        BizException exception = new BizException(BizCode.MARKET_DATA_INCOMPLETE, reason,
                java.util.Map.of("missing", List.of(new MissingQuote(marketCode, symbol, reason))));
        log.warn("market data incomplete: market={}, class={}, symbol={}, reason={}",
                marketCode, classCode, symbol, reason);
        return exception;
    }

    public static List<String> missingFrom(Throwable error) {
        if (error instanceof BizException bizException
                && bizException.data() instanceof java.util.Map<?, ?> data
                && data.get("missing") instanceof List<?> missing) {
            List<String> result = new ArrayList<>();
            for (Object item : missing) {
                if (item instanceof MissingQuote quote) {
                    result.add(quote.marketCode() + ":" + quote.symbol());
                } else if (item instanceof java.util.Map<?, ?> rawMap) {
                    @SuppressWarnings("unchecked") java.util.Map<Object,Object> map = (java.util.Map<Object,Object>) rawMap;
                    result.add(map.getOrDefault("marketCode", "") + ":" + map.getOrDefault("symbol", ""));
                }
            }
            return result;
        }
        return List.of();
    }

    private MktPriceSnapshot selectOne(String marketCode, String symbol, LocalDateTime at) {
        return snapshotMapper.selectOne(new QueryWrapper<MktPriceSnapshot>()
                .eq("market_code", marketCode)
                .eq("symbol", symbol)
                .eq("captured_at", at)
                .last("LIMIT 1"));
    }

    private MktPriceSnapshot selectLatest(String marketCode, String symbol, LocalDateTime at) {
        return snapshotMapper.selectOne(new QueryWrapper<MktPriceSnapshot>()
                .eq("market_code", marketCode)
                .eq("symbol", symbol)
                .le("captured_at", at)
                .orderByDesc("captured_at")
                .orderByDesc("id")
                .last("LIMIT 1"));
    }

    private MktKline selectMatchingHourly(String marketCode, String symbol,
                                          String currency, LocalDateTime at) {
        LocalDateTime bucketStart = at.truncatedTo(ChronoUnit.HOURS);
        return klineMapper.selectOne(new QueryWrapper<MktKline>()
                .eq("market_code", marketCode)
                .eq("symbol", symbol)
                .eq("interval_code", "1H")
                .eq("currency", currency)
                .eq("bucket_start", bucketStart)
                .last("LIMIT 1"));
    }

    private MktKline selectLatestClosedHourly(String marketCode, String symbol,
                                              String currency, LocalDateTime at) {
        return klineMapper.selectOne(new QueryWrapper<MktKline>()
                .eq("market_code", marketCode)
                .eq("symbol", symbol)
                .eq("interval_code", "1H")
                .eq("currency", currency)
                .eq("closed", 1)
                .le("bucket_start", at.truncatedTo(ChronoUnit.HOURS))
                .orderByDesc("bucket_start")
                .last("LIMIT 1"));
    }
}



