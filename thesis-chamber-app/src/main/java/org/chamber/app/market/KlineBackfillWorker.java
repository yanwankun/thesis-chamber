package org.chamber.app.market;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.app.fx.FxRateSyncService;
import org.chamber.app.valuation.HourlyValuationWorker;
import org.chamber.dao.system.SysSystemConfig;
import org.chamber.dao.system.SysSystemConfigMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;

/**
 * 069/070/079：定时 K线任务与启动补偿。
 * 单 symbol 失败只跳过自身；watermark 只在全轮完成后推进，重启按水位补缺口。
 */
@Component
public class KlineBackfillWorker {
    private static final Logger log = LoggerFactory.getLogger(KlineBackfillWorker.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Instant FULL_HISTORY_FROM = Instant.EPOCH;
    private static final String FULL_HISTORY_CONFIG_PREFIX = "kline_full_history:";
    private static final List<String> INITIAL_INTERVALS = List.of("1D", "1H", "5M", "4H");

    private final AstAssetMapper assetMapper;
    private final MktMarketMapper marketMapper;
    private final MarketDataProviderRouter router;
    private final KlineStorageService storage;
    private final ProviderHealthService healthService;
    private final SysSystemConfigMapper configMapper;
    private final JdbcTemplate jdbc;
    private final HourlyValuationWorker valuationWorker;
    private final FxRateSyncService fxRateSyncService;
    private final boolean enabled;
    private final boolean initialSyncEnabled;
    /** 初始回补扫描互斥标记：上一轮未结束时跳过本轮，避免重复拉全量。 */
    private final AtomicBoolean initialScanRunning = new AtomicBoolean(false);

    public KlineBackfillWorker(AstAssetMapper assetMapper,
                               MktMarketMapper marketMapper,
                               MarketDataProviderRouter router,
                               KlineStorageService storage,
                               ProviderHealthService healthService,
                               SysSystemConfigMapper configMapper,
                               JdbcTemplate jdbc,
                               HourlyValuationWorker valuationWorker,
                               FxRateSyncService fxRateSyncService,
                               @Value("${market.kline.jobs-enabled:false}") boolean enabled,
                               @Value("${market.kline.initial-sync-enabled:true}") boolean initialSyncEnabled) {
        this.assetMapper = assetMapper;
        this.marketMapper = marketMapper;
        this.router = router;
        this.storage = storage;
        this.healthService = healthService;
        this.configMapper = configMapper;
        this.jdbc = jdbc;
        this.valuationWorker = valuationWorker;
        this.fxRateSyncService = fxRateSyncService;
        this.enabled = enabled;
        this.initialSyncEnabled = initialSyncEnabled;
    }

    @Scheduled(cron = "${market.kline.five-minute-cron:0 */5 * * * *}", zone = "Asia/Shanghai")
    public void fiveMinute() {
        // 拉最近两小时，覆盖定时任务延迟以及尚未收盘的 5 分钟桶。
        sync("5M", 2, "fiveMinute");
    }

    @Scheduled(cron = "${market.kline.hourly-cron:0 5 * * * *}", zone = "Asia/Shanghai")
    public void hourly() {
        sync("1H", 2, "hourly");
    }

    @Scheduled(cron = "${market.kline.four-hour-cron:0 8 0,4,8,12,16,20 * * *}", zone = "Asia/Shanghai")
    public void fourHour() {
        sync("4H", 2, "fourHour");
    }

    @Scheduled(cron = "${market.kline.daily-cron:0 10 16 * * *}", zone = "Asia/Shanghai")
    public void daily() {
        sync("1D", 5, "daily");
    }

    /** UTC 日线在北京时间 08:00 收盘；立即刷新上一根 closed 状态并写入新的进行中日线。 */
    @Scheduled(cron = "${market.kline.daily-boundary-cron:0 10 8 * * *}", zone = "Asia/Shanghai")
    public void dailyBoundaryRefresh() {
        sync("1D", 2, "dailyBoundaryRefresh");
    }

    @EventListener(ApplicationReadyEvent.class)
    @Async("klineTaskExecutor")
    public void catchUp() {
        if (!enabled) {
            return;
        }
        try {
            LocalDateTime watermark = readWatermark();
            LocalDateTime upper = LocalDateTime.now(ZONE).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            // 水位整点也要重放一次：进行中估值重启后补发，收盘估值重启后刷新。
            LocalDateTime from = watermark == null
                    ? upper.minusHours(168) : watermark;
            boolean completed = true;
            if (!from.isAfter(upper)) {
                // 启动即修复跨过 UTC 日界后仍停留为 closed=false 的旧日线，并补建最新进行中日线。
                sync("1D", 24, "startupDailyRefresh");
                for (LocalDate date = from.toLocalDate(); !date.isAfter(upper.toLocalDate()); date = date.plusDays(1)) {
                    completed &= fxRateSyncService.sync(date);
                }
                // 补价只要求 1H，4H/1D 由已落库 1H 派生；最大回放 168 小时。
                completed &= sync("1H", 168, "catchUp");
                if (completed) {
                    // 同一整点重复触发会被 captured_at 存在检查挡掉，不重复发布估值。
                    for (LocalDateTime at = from; !at.isAfter(upper); at = at.plusHours(1)) {
                        completed &= valuationWorker.publish(at, false);
                    }
                }
            }
            // 任一汇率/K线/估值回放失败都保持水位，下一次启动继续从当前水位回放。
            if (completed) {
                writeWatermark(upper);
            }
        } catch (Exception e) {
            log.warn("startup catchup failed: {}", e.getMessage());
        }
    }

    /** 启动时回填未完成全量初始化的资产；完成标记避免每次重启都重拉全部历史。 */
    @EventListener(ApplicationReadyEvent.class)
    @Async("klineTaskExecutor")
    public void backfillAssetsWithoutFullHistory() {
        retryAssetsWithoutFullHistory("startup");
    }

    /** 定时补偿：首轮回补被 WAF/网络瞬时故障打断的资产每 30 分钟自动重试，无需重启。 */
    @Scheduled(cron = "${market.kline.initial-retry-cron:0 */30 * * * *}", zone = "Asia/Shanghai")
    @Async("klineTaskExecutor")
    public void scheduledInitialBackfillRetry() {
        retryAssetsWithoutFullHistory("scheduled-retry");
    }

    private void retryAssetsWithoutFullHistory(String trigger) {
        if (!enabled || !initialSyncEnabled) {
            return;
        }
        if (!initialScanRunning.compareAndSet(false, true)) {
            return;
        }
        try {
            // 触发：未做全量初始化；无任何 K 线；1H 断更超 96 小时；或 UTC 7x24 市场近 7 天覆盖不足。
            List<Map<String, Object>> assets = jdbc.queryForList("""
                    SELECT a.id, a.market_code, a.type, a.symbol, a.currency
                      FROM ast_asset a
                     WHERE a.status = 'ACTIVE'
                       AND a.feed_status = 'ACTIVE'
                       AND (
                           NOT EXISTS (
                               SELECT 1 FROM sys_system_config c
                                WHERE c.config_key = CONCAT('kline_full_history:', a.id)
                           )
                           OR NOT EXISTS (
                               SELECT 1 FROM mkt_kline k
                                WHERE k.market_code = a.market_code
                                  AND k.symbol = a.symbol
                           )
                           OR EXISTS (
                               SELECT 1 FROM mkt_kline s
                                WHERE s.market_code = a.market_code
                                  AND s.symbol = a.symbol
                                  AND s.interval_code = '1H'
                                GROUP BY s.market_code, s.symbol
                               HAVING MAX(s.bucket_start) < NOW() - INTERVAL 96 HOUR
                           )
                           OR EXISTS (
                               SELECT 1 FROM mkt_market m
                                WHERE m.market_code = a.market_code AND m.timezone = 'UTC'
                                  AND (
                                      NOT EXISTS (
                                          SELECT 1 FROM mkt_kline d
                                           WHERE d.market_code = a.market_code
                                             AND d.symbol = a.symbol
                                             AND d.interval_code = '1D'
                                      )
                                      OR (
                                          SELECT COUNT(*) FROM mkt_kline h2
                                           WHERE h2.market_code = a.market_code
                                             AND h2.symbol = a.symbol
                                             AND h2.interval_code = '1H'
                                             AND h2.bucket_start >= NOW() - INTERVAL 168 HOUR
                                      ) < 160
                                  )
                           )
                       )
                     ORDER BY a.id
                    """);
            for (Map<String, Object> row : assets) {
                backfillAndMarkCompleted(toRequest(row), trigger);
                paceBetweenSymbols();
            }
            List<Map<String, Object>> hourlyGaps = jdbc.queryForList("""
                    SELECT a.id, a.market_code, a.type, a.symbol, a.currency
                      FROM ast_asset a
                     WHERE a.status = 'ACTIVE'
                       AND a.feed_status = 'ACTIVE'
                       AND NOT EXISTS (
                           SELECT 1 FROM sys_system_config c
                            WHERE c.config_key = CONCAT('kline_full_history:', a.id)
                       )
                       AND EXISTS (
                           SELECT 1 FROM mkt_kline k
                            WHERE k.market_code = a.market_code
                              AND k.symbol = a.symbol
                       )
                       AND NOT EXISTS (
                           SELECT 1 FROM mkt_kline h
                            WHERE h.market_code = a.market_code
                              AND h.symbol = a.symbol
                              AND h.interval_code = '1H'
                       )
                     ORDER BY a.id
                    """);
            for (Map<String, Object> row : hourlyGaps) {
                backfillAndMarkCompleted(toRequest(row), trigger + "-1h-gap");
                paceBetweenSymbols();
            }
            List<Map<String, Object>> fourHourGaps = jdbc.queryForList("""
                    SELECT a.market_code, a.type, a.symbol, a.currency
                      FROM ast_asset a
                     WHERE a.status = 'ACTIVE'
                       AND a.feed_status = 'ACTIVE'
                       AND EXISTS (
                           SELECT 1 FROM mkt_kline h
                            WHERE h.market_code = a.market_code
                              AND h.symbol = a.symbol
                              AND h.interval_code = '1H'
                       )
                       AND NOT EXISTS (
                           SELECT 1 FROM mkt_kline f
                            WHERE f.market_code = a.market_code
                              AND f.symbol = a.symbol
                              AND f.interval_code = '4H'
                       )
                     ORDER BY a.id
                    """);
            Instant to = Instant.now();
            Instant from = FULL_HISTORY_FROM;
            for (Map<String, Object> row : fourHourGaps) {
                String marketCode = String.valueOf(row.get("market_code"));
                if (!isEquityStockMarket(marketCode)) {
                    continue;
                }
                int written = storage.deriveSessionFourHourIntervals(
                        marketCode, String.valueOf(row.get("type")), String.valueOf(row.get("symbol")),
                        String.valueOf(row.get("currency")), LocalDateTime.ofInstant(from, ZONE),
                        LocalDateTime.ofInstant(to, ZONE).plusSeconds(1), "startup-compensation");
                log.info("startup 4H compensation market={} symbol={} bars={}",
                        marketCode, row.get("symbol"), written);
            }
        } catch (Exception e) {
            log.warn("initial kline backfill scan failed trigger={} reason={}", trigger, e.getMessage());
        } finally {
            initialScanRunning.set(false);
        }
    }

    /** 每个标的之间轻微限速，降低连续请求触发行情源 WAF 的概率。 */
    private static void paceBetweenSymbols() {
        try {
            Thread.sleep(300L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("klineTaskExecutor")
    public void onAssetKlineBackfillRequested(AssetKlineBackfillRequested request) {
        if (initialSyncEnabled) {
            backfillAndMarkCompleted(request, "assetCreated");
        }
    }

    /**
     * 首轮从 1970 年开始请求，保留 Provider 实际支持的最早桶至当前的全部数据。
     * 不同标的上市时间不同，因此不强制统一起始日期，也不在服务端补造空桶。
     */
    public boolean backfillFullHistory(AssetKlineBackfillRequested request, String trigger) {
        if (!initialSyncEnabled) {
            return false;
        }
        MktMarket market = marketMapper.selectById(request.marketCode());
        if (market == null || !"ACTIVE".equals(market.getState())
                || market.getEnabled() == null || market.getEnabled() != 1) {
            log.warn("initial kline backfill skipped trigger={} market={} symbol={} reason=market unavailable",
                    trigger, request.marketCode(), request.symbol());
            return false;
        }
        MarketDataProvider provider = router.route(market.getProvider());
        if (!provider.capabilities().kline()) {
            log.info("initial kline backfill skipped trigger={} market={} symbol={} reason=provider has no kline",
                    trigger, request.marketCode(), request.symbol());
            return false;
        }

        Instant to = Instant.now();
        Instant from = FULL_HISTORY_FROM;
        boolean allOk = true;
        int dailyBars = 0;
        int hourlyBars = 0;
        int fiveMinuteBars = 0;
        int nativeFourHourBars = 0;
        int derivedFourHourBars = 0;

        for (String interval : INITIAL_INTERVALS) {
            if ("4H".equals(interval)) {
                try {
                    if (isEquityStockMarket(request.marketCode())) {
                        derivedFourHourBars = storage.deriveSessionFourHourIntervals(
                                request.marketCode(), request.assetType(), request.symbol(), request.currency(),
                                LocalDateTime.ofInstant(from, ZONE), LocalDateTime.ofInstant(to, ZONE).plusSeconds(1),
                                provider.getClass().getSimpleName());
                    } else {
                        derivedFourHourBars = storage.deriveFourHourIntervals(
                                request.marketCode(), request.assetType(), request.symbol(), request.currency(),
                                LocalDateTime.ofInstant(from, ZONE), LocalDateTime.ofInstant(to, ZONE).plusSeconds(1),
                                provider.getClass().getSimpleName());
                    }
                } catch (Exception e) {
                    allOk = false;
                    log.warn("initial 4H derivation failed trigger={} market={} symbol={} reason={}",
                            trigger, request.marketCode(), request.symbol(), e.getMessage());
                }
            }
            int written = syncInitialInterval(request, provider, interval, from, to, trigger);
            if (written < 0) {
                allOk = false;
            } else if ("1D".equals(interval) && written == 0) {
                // 日线是全历史回填的完成依据；空响应不能写入完成标记，否则网络恢复后也不会重试。
                allOk = false;
                log.warn("initial daily K-line backfill returned no bars trigger={} market={} symbol={}",
                        trigger, request.marketCode(), request.symbol());
            } else if ("1D".equals(interval)) {
                dailyBars = written;
            } else if ("1H".equals(interval)) {
                hourlyBars = written;
            } else if ("5M".equals(interval)) {
                fiveMinuteBars = written;
            } else {
                nativeFourHourBars = written;
            }
        }
        log.info("initial kline backfill finished trigger={} market={} symbol={} from={} to={} "
                        + "dailyBars={} hourlyBars={} fiveMinuteBars={} derivedFourHourBars={} nativeFourHourBars={}",
                trigger, request.marketCode(), request.symbol(), from, to,
                dailyBars, hourlyBars, fiveMinuteBars, derivedFourHourBars, nativeFourHourBars);
        return allOk;
    }

    private boolean backfillAndMarkCompleted(AssetKlineBackfillRequested request, String trigger) {
        boolean completed = backfillFullHistory(request, trigger);
        if (completed) {
            String key = FULL_HISTORY_CONFIG_PREFIX + request.assetId();
            SysSystemConfig marker = new SysSystemConfig();
            marker.setConfigKey(key);
            marker.setConfigValue(Instant.now().toString());
            marker.setDescription("K线全量初始化完成（含5M）；日常任务只做增量同步");
            try {
                configMapper.insert(marker);
            } catch (org.springframework.dao.DuplicateKeyException ignored) {
                // 重复事件到来时保留首次完成时间即可。
            }
        }
        return completed;
    }

    private int syncInitialInterval(AssetKlineBackfillRequested request, MarketDataProvider provider,
                                    String interval, Instant from, Instant to, String trigger) {
        long started = System.nanoTime();
        try {
            List<MarketDataProvider.KlineBar> bars = provider.fetchKline(
                    request.marketCode(), request.symbol(), interval, from, to);
            List<MarketDataProvider.KlineBar> accepted = new ArrayList<>();
            for (MarketDataProvider.KlineBar bar : bars) {
                if (bar == null || !interval.equals(bar.intervalCode())
                        || bar.bucketStart().isBefore(from) || bar.bucketStart().isAfter(to)) {
                    continue;
                }
                accepted.add(bar);
            }
            int written = storage.writeBatch(request.marketCode(), request.assetType(), request.symbol(),
                    request.currency(), accepted, provider.getClass().getSimpleName());
            healthService.success(provider.getClass().getSimpleName(),
                    MarketDataProvider.capabilityNames(provider.capabilities()),
                    (int) Duration.ofNanos(System.nanoTime() - started).toMillis());
            return written;
        } catch (Exception failure) {
            healthService.failure(provider.getClass().getSimpleName(),
                    MarketDataProvider.capabilityNames(provider.capabilities()), failure.getMessage());
            log.warn("initial kline interval failed trigger={} market={} symbol={} interval={} reason={}",
                    trigger, request.marketCode(), request.symbol(), interval, failure.getMessage());
            return -1;
        }
    }

    private static AssetKlineBackfillRequested toRequest(Map<String, Object> row) {
        return new AssetKlineBackfillRequested(
                ((Number) row.get("id")).longValue(),
                String.valueOf(row.get("market_code")),
                String.valueOf(row.get("type")),
                String.valueOf(row.get("symbol")),
                String.valueOf(row.get("currency")));
    }

    private static boolean isEquityStockMarket(String marketCode) {
        return "SSE".equals(marketCode) || "SZSE".equals(marketCode)
                || "BSE".equals(marketCode) || "HKEX".equals(marketCode);
    }

    public boolean sync(String intervalCode, int limit, String trigger) {
        if (!enabled) {
            return true;
        }
        List<Map<String, Object>> assets = jdbc.queryForList("""
                SELECT id, market_code, type, symbol, currency, feed_status
                  FROM ast_asset
                 WHERE status = 'ACTIVE' AND feed_status = 'ACTIVE'
                 ORDER BY id
                """);
        Instant to = Instant.now();
        Instant from = to.minusSeconds(Duration.ofHours(limit).toSeconds());
        boolean allOk = true;
        for (Map<String, Object> source : assets) {
            String marketCode = String.valueOf(source.get("market_code"));
            String symbol = String.valueOf(source.get("symbol"));
            MktMarket market = marketMapper.selectById(marketCode);
            if (market == null || market.getState() == null || !"ACTIVE".equals(market.getState())
                    || market.getEnabled() == null || market.getEnabled() != 1) {
                continue;
            }
            MarketDataProvider provider = router.route(market.getProvider());
            if (!provider.capabilities().kline()) {
                continue;
            }
            long started = System.nanoTime();
            try {
                List<MarketDataProvider.KlineBar> bars = provider.fetchKline(
                        marketCode, symbol, intervalCode, from, to);
                storage.writeBatch(marketCode, String.valueOf(source.get("type")), symbol,
                        String.valueOf(source.get("currency")), bars, provider.getClass().getSimpleName());
                if ("1H".equals(intervalCode)) {
                    if (isEquityStockMarket(marketCode)) {
                        storage.deriveSessionFourHourIntervals(marketCode, String.valueOf(source.get("type")),
                                symbol, String.valueOf(source.get("currency")),
                                LocalDateTime.ofInstant(from, ZONE).truncatedTo(java.time.temporal.ChronoUnit.HOURS),
                                LocalDateTime.ofInstant(to, ZONE).plusSeconds(1),
                                provider.getClass().getSimpleName());
                    } else if ("UTC".equalsIgnoreCase(market.getTimezone())) {
                        // UTC 市场（如币安）：本地自然日派生 1D 会切错日界，1D 用原生日线；4H 本地对齐与 UTC 一致可安全派生。
                        storage.deriveFourHourIntervals(marketCode, String.valueOf(source.get("type")), symbol,
                                String.valueOf(source.get("currency")),
                                LocalDateTime.ofInstant(from, ZONE).truncatedTo(java.time.temporal.ChronoUnit.HOURS),
                                LocalDateTime.ofInstant(to, ZONE).plusSeconds(1),
                                provider.getClass().getSimpleName());
                    }
                }
                healthService.success(provider.getClass().getSimpleName(),
                        MarketDataProvider.capabilityNames(provider.capabilities()),
                        (int) Duration.ofNanos(System.nanoTime() - started).toMillis());
            } catch (Exception failure) {
                healthService.failure(provider.getClass().getSimpleName(),
                        MarketDataProvider.capabilityNames(provider.capabilities()), failure.getMessage());
                allOk = false;
                log.warn("kline sync failed trigger={} market={} symbol={} reason={}",
                        trigger, marketCode, symbol, failure.getMessage());
            }
        }
        return allOk;
    }

    private LocalDateTime readWatermark() {
        SysSystemConfig row = configMapper.selectById("kline_watermark");
        if (row == null || row.getConfigValue() == null || row.getConfigValue().isBlank()) {
            return null;
        }
        return LocalDateTime.parse(row.getConfigValue());
    }

    @Transactional
    protected void writeWatermark(LocalDateTime value) {
        SysSystemConfig row = configMapper.selectById("kline_watermark");
        if (row == null) {
            row = new SysSystemConfig();
            row.setConfigKey("kline_watermark");
            row.setConfigValue(value.toString());
            configMapper.insert(row);
        } else {
            row.setConfigValue(value.toString());
            configMapper.updateById(row);
        }
    }
}

