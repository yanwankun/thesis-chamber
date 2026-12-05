package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.chamber.app.asset.AssetService;
import org.chamber.app.asset.dto.AssetCreateRequest;
import org.chamber.app.dashboard.CurveQueryService;
import org.chamber.app.dashboard.DashboardService;
import org.chamber.app.dashboard.ReturnsQueryService;
import org.chamber.app.market.KlineQueryService;
import org.chamber.app.market.KlineStorageService;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.app.market.OrderBookQueryService;
import org.chamber.app.market.PriceService;
import org.chamber.app.web.BizException;
import org.chamber.app.web.BizCode;
import org.chamber.domain.shared.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.chamber.infra.market.StaticMarketDataProvider;
import org.chamber.infra.market.provider.CnStockHttpProvider;

/** 069～092 的固定样本验收：落库/查询、盘口三态、看板、收益和曲线。 */
@ActiveProfiles("test")
@SpringBootTest
class MarketDashboardReturnsIntegrationTest {
    private static final long USER_ID = 991_201L;
    private static final long OTHER_USER_ID = 991_202L;

    @Autowired AssetService assetService;
    @Autowired KlineStorageService klineStorageService;
    @Autowired KlineQueryService klineQueryService;
    @Autowired OrderBookQueryService orderBookQueryService;
    @Autowired DashboardService dashboardService;
    @Autowired ReturnsQueryService returnsQueryService;
    @Autowired CurveQueryService curveQueryService;
    @Autowired PriceService priceService;
    @Autowired JdbcTemplate jdbc;

    private Long assetId;
    private Long accountId;

    @BeforeEach
    void setUp() {
        clean();
        TenantContext.set(USER_ID);
        assetId = assetService.create(new AssetCreateRequest("SSE", "600519.SH", "贵州茅台", "CNY")).id();
        jdbc.update("UPDATE ast_asset SET quantity = 100, avg_cost = 10, cost_basis = 1000 WHERE id = ?", assetId);
        jdbc.update("""
                INSERT INTO ast_cash_account (user_id, currency, account_name, balance, opening_balance,
                    opened_at, opening_fx_rate, status)
                VALUES (?, 'CNY', '招商银行', 20000, 20000, CURRENT_TIMESTAMP, 1, 'ACTIVE')
                """, USER_ID);
        accountId = jdbc.queryForObject(
                "SELECT id FROM ast_cash_account WHERE user_id = ? ORDER BY id DESC LIMIT 1", Long.class, USER_ID);
    }

    @AfterEach
    void cleanUp() {
        clean();
        TenantContext.clear();
    }

    private void clean() {
        jdbc.update("DELETE FROM val_holding_snapshot WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM val_valuation_snapshot WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_trade WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_cash_flow WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_cash_account WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_asset WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM mkt_kline WHERE market_code = 'SSE' AND symbol = '600519.SH'");
    }

    private void writeHour(LocalDateTime bucket, String open, String close, String amount, boolean closed) {
        klineStorageService.write("SSE", "STOCK", "600519.SH", "CNY",
                new MarketDataProvider.KlineBar("1H", bucket.atZone(java.time.ZoneId.systemDefault()).toInstant(),
                        new BigDecimal(open), new BigDecimal(close).max(new BigDecimal(open)),
                        new BigDecimal(close).min(new BigDecimal(open)), new BigDecimal(close),
                        new BigDecimal("100"), amount == null ? null : new BigDecimal(amount), closed),
                "StaticMarketDataProvider");
    }

    @Test
    void klineUpsertPreservesNullAmountAndDerivesNaturalBuckets() {
        LocalDateTime base = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                .minusHours(baseHourOffset());
        writeHour(base, "10", "11", null, false);
        writeHour(base, "10", "12", null, true);
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM mkt_kline WHERE market_code='SSE' AND symbol='600519.SH'
                  AND interval_code='1H' AND bucket_start=?
                """, Integer.class, base);
        String close = jdbc.queryForObject("""
                SELECT close FROM mkt_kline WHERE market_code='SSE' AND symbol='600519.SH'
                  AND interval_code='1H' AND bucket_start=?
                """, String.class, base);
        assertThat(count).isEqualTo(1);
        assertThat(close).isEqualTo("12.000000");
        assertThat(klineQueryService.query(assetId, "1H", 10, null, base.plusMinutes(59)))
                .containsEntry("currency", "CNY");
        assertThatThrownBy(() -> {
            TenantContext.set(OTHER_USER_ID);
            klineQueryService.query(assetId, "1H", 10, null, null);
        }).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.NOT_FOUND));
    }

    @Test
    void derivesTwoFourHourBarsAcrossMainlandLunchBreak() {
        LocalDateTime day = LocalDateTime.now().minusDays(10).toLocalDate().atStartOfDay();
        for (LocalDateTime bucket : java.util.List.of(
                day.withHour(10), day.withHour(11), day.withHour(14), day.withHour(15))) {
            writeHour(bucket, "10", "11", "1000", true);
        }

        int written = klineStorageService.deriveSessionFourHourIntervals(
                "SSE", "STOCK", "600519.SH", "CNY",
                day, day.plusDays(1), "CnStockHttpProvider");

        assertThat(written).isEqualTo(2);
        var result = klineQueryService.query(assetId, "4H", 10, null, null);
        var bars = (java.util.List<?>) result.get("bars");
        assertThat(bars).hasSize(2);
        assertThat(((java.util.Map<?, ?>) bars.get(0)).get("bucketStart"))
                .isEqualTo(day.withHour(8));
        assertThat(((java.util.Map<?, ?>) bars.get(1)).get("bucketStart"))
                .isEqualTo(day.withHour(12));
    }

    private int baseHourOffset() {
        int hour = LocalDateTime.now().getHour();
        return hour < 5 ? 24 : 5;
    }

    @Test
    void orderBookDistinguishesSupportedAvailableAndSession() {
        var book = orderBookQueryService.query(USER_ID, assetId, 5);
        assertThat(book.get("supported")).isEqualTo(true);
        LocalDateTime now = LocalDateTime.now();
        java.time.LocalTime time = now.toLocalTime();
        boolean weekday = now.getDayOfWeek().getValue() <= 5;
        boolean tradingHours = (!time.isBefore(java.time.LocalTime.of(9, 30))
                && time.isBefore(java.time.LocalTime.of(11, 30)))
                || (!time.isBefore(java.time.LocalTime.of(13, 0))
                && time.isBefore(java.time.LocalTime.of(15, 0)));
        assertThat(book.get("session")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                .containsEntry("open", weekday && tradingHours);
        assertThat(book.get("available")).isEqualTo(false);
    }

    @Test
    void dashboardSummaryGroupsCashAndHoldingByCurrency() {
        LocalDateTime capturedAt = LocalDateTime.now().withNano(0);
        insertValuation(capturedAt, "10.00", "1000.00");
        insertHolding(capturedAt, assetId, "100", "10", "1000");
        var summary = dashboardService.summary();
        assertThat(summary.get("dailyPnl")).isEqualTo("10.00");
        assertThat(summary.get("ledgerVersion")).isEqualTo("0");
        var rows = (java.util.List<?>) summary.get("valuesByCurrency");
        assertThat(rows).anySatisfy(row -> {
            var map = (java.util.Map<?, ?>) row;
            assertThat(map.get("currency")).isEqualTo("CNY");
            assertThat(map.get("cash")).isEqualTo("20000.00");
            assertThat(map.get("holdingValue")).isEqualTo("100000.00");
            assertThat(map.get("coverage")).isEqualTo("COMPLETE");
        });
    }

    @Test
    void dashboardDailyPnlAccumulatesSinceLastEodInsteadOfLatestSlice() {
        LocalDateTime eod = LocalDateTime.now().withNano(0).minusDays(1)
                .withHour(8).withMinute(0).withSecond(0);
        jdbc.update("""
                INSERT INTO val_valuation_snapshot (user_id, captured_at, business_date, cur_eod_date, batch_id,
                    attempt_no, is_current, is_eod, cost_ms, expected_count, valued_count, daily_pnl,
                    fx_rates_cny, net_cash_flow, reconcile_status)
                VALUES (?, ?, ?, ?, 0, 0, 1, 1, 10, 1, 1, 2.00, '{"CNY":{"rate":1}}', 0, 'PASS')
                """, USER_ID, eod, eod.toLocalDate(), eod.toLocalDate().minusDays(1));
        insertValuation(eod.plusHours(1), "3.00", "0");
        insertValuation(eod.plusHours(2), "4.00", "0");
        insertHolding(eod.plusHours(2), assetId, "100", "10", "1000");

        var summary = dashboardService.summary();
        assertThat(summary.get("dailyPnl")).isEqualTo("7.00");
    }

    @Test
    void returnsSummaryDoesNotGenerateBucketsWithoutValuation() {
        var from = LocalDateTime.now().plusDays(1).toLocalDate();
        var to = LocalDateTime.now().plusDays(2).toLocalDate();
        var response = returnsQueryService.summary(from, to, "DAY", null, 1, 20);
        var buckets = (java.util.Map<?, ?>) response.get("buckets");
        assertThat(buckets.get("total")).isEqualTo(0);
        assertThat((java.util.List<?>) buckets.get("items")).isEmpty();
        var kpi = (java.util.Map<?, ?>) response.get("summary");
        assertThat(kpi.get("totalPnl")).isEqualTo("0.00");
    }
    @Test
    void returnsSummaryPaginationKeepsKpiAndAssetSummaryMatches() {
        LocalDateTime day1 = LocalDateTime.now().withNano(0).minusDays(2);
        LocalDateTime day2 = LocalDateTime.now().withNano(0).minusDays(1);
        insertValuation(day1, "100.00", "1000.00");
        insertHolding(day1, assetId, "100", "10", "1000");
        insertValuation(day2, "20.00", "1200.00");
        insertHolding(day2, assetId, "100", "10", "1200");
        var page1 = returnsQueryService.summary(day2.toLocalDate(), day2.toLocalDate(), "DAY", null, 1, 1);
        var page2 = returnsQueryService.summary(day2.toLocalDate(), day2.toLocalDate(), "DAY", null, 2, 1);
        var kpi1 = (java.util.Map<?, ?>) page1.get("summary");
        var kpi2 = (java.util.Map<?, ?>) page2.get("summary");
        assertThat(kpi1.get("totalPnl")).isEqualTo(kpi2.get("totalPnl"));
        var buckets = (java.util.Map<?, ?>) page1.get("buckets");
        assertThat(buckets.get("total")).isEqualTo(1);
        var assetSummary = returnsQueryService.assetSummary(day2.toLocalDate(), day2.toLocalDate(), null, 1, 20, "pnl_desc");
        assertThat(((java.util.Map<?, ?>) assetSummary.get("summary")).get("totalPnl")).isEqualTo("200.00");
    }

    @Test
    void returnsMarksCurrentIntradayBucketProvisionalAndPastEodFinal() {
        LocalDateTime now = LocalDateTime.now().withNano(0).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        LocalDateTime eodDay = now.minusDays(2);
        LocalDateTime intraday = now;
        insertValuation(eodDay, "100.00", "1000.00");
        insertHolding(eodDay, assetId, "100", "10", "1000");
        insertValuation(intraday, "20.00", "1200.00");
        insertHolding(intraday, assetId, "100", "10", "1200");
        jdbc.update("""
                UPDATE val_valuation_snapshot SET is_eod = 1, cur_eod_date = ?
                WHERE user_id = ? AND captured_at = ?
                """, eodDay.toLocalDate(), USER_ID, eodDay);

        var eodResponse = returnsQueryService.summary(eodDay.toLocalDate(), eodDay.toLocalDate(), "DAY", null, 1, 20);
        var eodItems = (java.util.List<?>) ((java.util.Map<?, ?>) eodResponse.get("buckets")).get("items");
        var eodBucket = (java.util.Map<?, ?>) eodItems.get(0);
        assertThat(eodBucket.get("provisional")).isEqualTo(false);

        var intradayResponse = returnsQueryService.summary(intraday.toLocalDate(), intraday.toLocalDate(), "DAY", null, 1, 20);
        var intradayItems = (java.util.List<?>) ((java.util.Map<?, ?>) intradayResponse.get("buckets")).get("items");
        var intradayBucket = (java.util.Map<?, ?>) intradayItems.get(0);
        assertThat(intradayBucket.get("provisional")).isEqualTo(true);

        var attribution = returnsQueryService.attribution(intraday.toLocalDate(), intraday.toLocalDate(), "DAY", null, 20);
        var attributionBuckets = (java.util.List<?>) attribution.get("buckets");
        assertThat(((java.util.Map<?, ?>) attributionBuckets.get(0)).get("provisional")).isEqualTo(true);
    }
    @Test
    void returnsAttributionUsesBusinessDateWhenEodSnapshotCrossesNaturalDay() {
        LocalDate businessDay = LocalDate.now().minusDays(1);
        LocalDateTime previousCapture = businessDay.minusDays(1).atTime(0, 0);
        LocalDateTime businessDayCapture = businessDay.plusDays(1).atTime(0, 0);
        insertValuation(previousCapture, "10.00", "1000.00");
        insertHolding(previousCapture, assetId, "100", "10", "1000");
        insertValuation(businessDayCapture, "20.00", "1200.00");
        insertHolding(businessDayCapture, assetId, "100", "10", "1200");
        jdbc.update("""
                UPDATE val_valuation_snapshot
                SET business_date = ?, is_eod = 1, cur_eod_date = ?
                WHERE user_id = ? AND captured_at = ?
                """, businessDay.minusDays(1), businessDay.minusDays(1), USER_ID, previousCapture);
        jdbc.update("""
                UPDATE val_valuation_snapshot
                SET business_date = ?, is_eod = 1, cur_eod_date = ?
                WHERE user_id = ? AND captured_at = ?
                """, businessDay, businessDay, USER_ID, businessDayCapture);

        var attribution = returnsQueryService.attribution(businessDay, businessDay, "DAY", null, 20);
        var buckets = (java.util.List<?>) attribution.get("buckets");
        assertThat(buckets).hasSize(1);
        var bucket = (java.util.Map<?, ?>) buckets.get(0);
        assertThat(bucket.get("periodPnl")).isEqualTo("200.00");
        assertThat(bucket.get("provisional")).isEqualTo(false);
    }
    @Test
    void cumulativeCurveAccumulatesComparablePointsAndKeepsMissingBucketsNull() {
        LocalDateTime current = LocalDateTime.now().withNano(0).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        jdbc.update("UPDATE ast_asset SET baseline_at = ? WHERE id = ?", current.minusDays(1), assetId);
        insertValuation(current.minusHours(1), "10.00", "1000.00");
        insertValuation(current, "15.00", "1200.00");
        insertHolding(current.minusHours(1), assetId, "100", "10", "1000");
        insertHolding(current, assetId, "100", "12", "1200");
        for (LocalDateTime at : java.util.List.of(current.minusHours(1), current)) insertClosedHourlyKline(at);
        var response = curveQueryService.query("CUM_PNL", null, "7D", "1H", null, null);
        var points = (java.util.List<?>) response.get("points");
        var missing = (java.util.Map<?, ?>) points.get(points.size() - 3);
        var previous = (java.util.Map<?, ?>) points.get(points.size() - 2);
        var latest = (java.util.Map<?, ?>) points.get(points.size() - 1);
        assertThat(missing.get("value")).isNull();
        assertThat(new BigDecimal(String.valueOf(previous.get("value")))).isEqualByComparingTo("10");
        assertThat(new BigDecimal(String.valueOf(previous.get("dailyPnl")))).isEqualByComparingTo("10");
        assertThat(new BigDecimal(String.valueOf(latest.get("value")))).isEqualByComparingTo("25");
        assertThat(new BigDecimal(String.valueOf(latest.get("dailyPnl")))).isEqualByComparingTo("15");
    }

    @Test
    void cumulativeCurveLeavesUnpricedHourForDashedCarry() {
        LocalDateTime current = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        jdbc.update("UPDATE ast_asset SET baseline_at = ? WHERE id = ?", current.minusDays(1), assetId);
        for (int offset = 2; offset >= 0; offset--) {
            LocalDateTime at = current.minusHours(offset);
            insertValuation(at, offset == 2 ? "10.00" : offset == 1 ? "0.00" : "15.00", "1000.00");
            insertHolding(at, assetId, "100", "10", "1000");
        }
        insertClosedHourlyKline(current.minusHours(2));
        insertClosedHourlyKline(current);
        var response = curveQueryService.query("CUM_PNL", null, "7D", "1H", null, null);
        var points = (java.util.List<?>) response.get("points");
        var first = (java.util.Map<?, ?>) points.get(points.size() - 3);
        var gap = (java.util.Map<?, ?>) points.get(points.size() - 2);
        var last = (java.util.Map<?, ?>) points.get(points.size() - 1);
        assertThat(new BigDecimal(String.valueOf(first.get("value")))).isEqualByComparingTo("10");
        assertThat(gap.get("value")).isNull();
        assertThat(new BigDecimal(String.valueOf(last.get("value")))).isEqualByComparingTo("25");
    }

    @Test
    void currencyCurveReadsNumericFxRateWrittenByValuationService() {
        LocalDateTime at = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        jdbc.update("UPDATE ast_asset SET baseline_at = ? WHERE id = ?", at.minusDays(1), assetId);
        insertValuation(at, "10.00", "0.00");
        jdbc.update("UPDATE val_valuation_snapshot SET fx_rates_cny = '{\"CNY\":1,\"HKD\":0.9}' WHERE user_id = ? AND captured_at = ?",
                USER_ID, at);
        insertHolding(at, assetId, "100", "10", "1000");
        jdbc.update("UPDATE val_holding_snapshot SET price_currency = 'HKD' WHERE user_id = ? AND captured_at = ?",
                USER_ID, at);
        insertClosedHourlyKline(at);

        var response = curveQueryService.query("CUM_PNL", "CURRENCY", "7D", "1H", null, null);
        var series = (java.util.List<?>) response.get("series");
        var hkd = series.stream().map(item -> (java.util.Map<?, ?>) item)
                .filter(item -> "HKD".equals(item.get("currency"))).findFirst().orElseThrow();
        var points = (java.util.List<?>) hkd.get("points");
        var latest = (java.util.Map<?, ?>) points.get(points.size() - 1);
        assertThat(new BigDecimal(String.valueOf(latest.get("fxRateToCny")))).isEqualByComparingTo("0.9");
        assertThat(new BigDecimal(String.valueOf(latest.get("valueCny")))).isEqualByComparingTo("9");
    }

    @Test
    void cashOnlyCurrencyCurveShowsFxPnlWithoutCountingDeposit() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        LocalDateTime firstAt = now.minusHours(2);
        jdbc.update("""
                INSERT INTO ast_cash_account (user_id, currency, account_name, balance, opening_balance,
                    opened_at, opening_fx_rate, status)
                VALUES (?, 'USDT', '测试 USDT', 150, 100, ?, 1, 'ACTIVE')
                """, USER_ID, firstAt.minusHours(1));
        Long usdtAccount = jdbc.queryForObject(
                "SELECT id FROM ast_cash_account WHERE user_id = ? AND currency = 'USDT'", Long.class, USER_ID);
        insertValuation(firstAt, "0", "0");
        insertValuation(now.minusHours(1), "0", "0");
        insertValuation(now, "0", "0");
        jdbc.update("UPDATE val_valuation_snapshot SET fx_rates_cny = '{\"CNY\":1,\"USDT\":1}' WHERE user_id = ? AND captured_at = ?",
                USER_ID, firstAt);
        jdbc.update("UPDATE val_valuation_snapshot SET fx_rates_cny = '{\"CNY\":1,\"USDT\":2}' WHERE user_id = ? AND captured_at >= ?",
                USER_ID, now.minusHours(1));
        jdbc.update("""
                INSERT INTO ast_cash_flow (user_id, cash_account_id, type, amount, currency, fx_rate,
                    fx_rate_mode, cash_balance_after, origin_batch_id, batch_entry_no, occurred_at)
                VALUES (?, ?, 'DEPOSIT', 50, 'USDT', 2, 'DAY', 150, 0, 1, ?)
                """, USER_ID, usdtAccount, now.minusMinutes(30));

        var response = curveQueryService.query("CUM_PNL", "CURRENCY", "7D", "1H", null, null);
        var series = (java.util.List<?>) response.get("series");
        var usdt = series.stream().map(item -> (java.util.Map<?, ?>) item)
                .filter(item -> "USDT".equals(item.get("currency"))).findFirst().orElseThrow();
        var points = (java.util.List<?>) usdt.get("points");
        assertThat(new BigDecimal(String.valueOf(((java.util.Map<?, ?>) points.get(points.size() - 2))
                .get("valueCny")))).isEqualByComparingTo("100");
        assertThat(new BigDecimal(String.valueOf(((java.util.Map<?, ?>) points.get(points.size() - 1))
                .get("valueCny")))).isEqualByComparingTo("100");
    }

    @Test
    void assetCurveIgnoresSnapshotBeforeFirstBuy() {
        LocalDateTime current = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        LocalDateTime beforeBuy = current.minusHours(2);
        insertHolding(beforeBuy, assetId, "100", "10", "1000");
        insertHolding(current, assetId, "100", "12", "1200");
        jdbc.update("""
                INSERT INTO ast_trade (user_id, asset_id, cash_account_id, side, qty, price, amount,
                                       avg_cost_after, cost_basis_after, realized_pnl_after, cost_delta,
                                       fx_rate, fx_rate_mode, cash_balance_after, origin_batch_id,
                                       batch_entry_no, traded_at)
                VALUES (?, ?, ?, 'BUY', 100, 10, 1000, 10, 1000, 0, 1000, 1, 'DAY', 19000,
                        0, 1, ?)
                """, USER_ID, assetId, accountId, current.minusHours(1).plusMinutes(5));
        var response = curveQueryService.query("ASSET_MV", null, "7D", "1H", assetId, null);
        var points = (java.util.List<?>) response.get("points");
        assertThat(((java.util.Map<?, ?>) points.get(points.size() - 3)).get("value")).isNull();
        assertThat(new BigDecimal(String.valueOf(((java.util.Map<?, ?>) points.get(points.size() - 1))
                .get("value")))).isEqualByComparingTo("1200");
    }

    private void insertClosedHourlyKline(LocalDateTime at) {
        jdbc.update("""
                INSERT INTO mkt_kline (market_code, asset_type, symbol, interval_code, bucket_start,
                                       open, high, low, close, currency, source, closed)
                VALUES ('SSE', 'STOCK', '600519.SH', '1H', ?, 10, 12, 10, 12, 'CNY', 'TEST', 1)
                """, at);
    }

    @Test
    void priceFallsBackToRecentClosedHourlyBarAfterMarketClose() {
        LocalDateTime now = LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        insertClosedHourlyKline(now.minusHours(2));

        var price = priceService.resolve("SSE", "STOCK", "600519.SH", "CNY", now, false);
        assertThat(price.price()).isEqualByComparingTo("12");
        assertThat(price.capturedAt()).isEqualTo(now.minusHours(2));
        assertThat(price.stale()).isTrue();
        assertThat(priceService.hasStoredPrice("SSE", "600519.SH", "CNY", now)).isTrue();
    }
    @Test
    void cashCurveReplaysBalanceAndBeforeOpenedBucketsStayNull() {
        LocalDateTime end = LocalDateTime.now().withNano(0);
        jdbc.update("UPDATE ast_cash_account SET opened_at = ? WHERE id = ?", end.minusDays(2), accountId);
        jdbc.update("""
                INSERT INTO ast_cash_flow (user_id, cash_account_id, type, amount, currency, fx_rate,
                    fx_rate_mode, cash_balance_after, origin_batch_id, batch_entry_no, occurred_at)
                VALUES (?, ?, 'DEPOSIT', 500, 'CNY', 1, 'DAY', 20500, 0, 1, ?)
                """, USER_ID, accountId, end.minusHours(2));
        var response = curveQueryService.query("CASH", null, "7D", "1H", null, accountId);
        var points = (java.util.List<?>) response.get("points");
        var first = (java.util.Map<?, ?>) points.get(0);
        var last = (java.util.Map<?, ?>) points.get(points.size() - 1);
        assertThat(points).isNotEmpty();
        assertThat(first.get("value")).isNull();
        assertThat(String.valueOf(last.get("value"))).isEqualTo("20500.000000000000000000");
    }

    private void insertValuation(LocalDateTime capturedAt, String pnl, String cashFlow) {
        jdbc.update("""
                INSERT INTO val_valuation_snapshot (user_id, captured_at, business_date, batch_id, attempt_no,
                    is_current, is_eod, cost_ms, expected_count, valued_count, daily_pnl, fx_rates_cny,
                    net_cash_flow, reconcile_status)
                VALUES (?, ?, ?, 0, 0, 1, 0, 10, 1, 1, ?, '{"CNY":{"rate":1}}', ?, 'PASS')
                """, USER_ID, capturedAt, capturedAt.toLocalDate(), new BigDecimal(pnl), new BigDecimal(cashFlow));
    }

    private void insertHolding(LocalDateTime capturedAt, Long asset, String qty, String price, String mv) {
        jdbc.update("""
                INSERT INTO val_holding_snapshot (user_id, captured_at, asset_id, batch_id, attempt_no,
                    is_current, symbol, quantity, avg_cost, cost_basis, price, price_currency, fx_rate,
                    market_value, floating_pnl, stale)
                VALUES (?, ?, ?, 0, 0, 1, '600519.SH', ?, ?, ?, ?, 'CNY', 1, ?, 0, 0)
                """, USER_ID, capturedAt, asset, new BigDecimal(qty), new BigDecimal(price), new BigDecimal(price),
                new BigDecimal(qty).multiply(new BigDecimal(price)), new BigDecimal(mv));
    }
}
