package org.chamber.app;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.chamber.app.asset.AstAssetMapper;
import org.chamber.app.asset.AssetQueryService;
import org.chamber.app.asset.CashAccountService;
import org.chamber.app.ledger.AstCashFlowMapper;
import org.chamber.app.ledger.AstCashFlow;
import org.chamber.app.ledger.AstTrade;
import org.chamber.app.ledger.AstTradeMapper;
import org.chamber.app.ledger.CalibrationService;
import org.chamber.app.ledger.LedgerCommandService;
import org.chamber.app.ledger.LedgerEntryQueryService;
import org.chamber.app.ledger.LedgerPublishService;
import org.chamber.app.market.MktPriceSnapshot;
import org.chamber.app.market.MktPriceSnapshotMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.portfolio.shared.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 051～068：账本读写接口验收。
 * 固定样本：主账户期初 5000（2026-11-20 09:00）、备用账户期初 0、SSE 贵州茅台、CNY 计价。
 */
@SpringBootTest
@ActiveProfiles("test")
class LedgerReadWriteIntegrationTest {
    private static final long USER_ID = 987_655_001L;
    private static final long OTHER_USER_ID = 987_655_002L;
    private static final long ACCOUNT_ID = 987_655_101L;
    private static final long OTHER_ACCOUNT_ID = 987_655_102L;
    private static final long ASSET_ID = 987_655_201L;
    private static final long HK_ASSET_ID = 987_655_202L;
    private static final long CRYPTO_ASSET_ID = 987_655_203L;
    private static final long WATCH_ASSET_ID = 987_655_204L;
    private static final long OTHER_TENANT_ACCOUNT_ID = 987_655_103L;
    private static final long OTHER_TENANT_ASSET_ID = 987_655_205L;

    @Autowired private CashAccountService cashAccountService;
    @Autowired private AssetQueryService assetQueryService;
    @Autowired private LedgerCommandService commandService;
    @Autowired private LedgerEntryQueryService entryQueryService;
    @Autowired private CalibrationService calibrationService;
    @Autowired private AstTradeMapper tradeMapper;
    @Autowired private AstCashFlowMapper cashFlowMapper;
    @Autowired private AstAssetMapper assetMapper;
    @Autowired private MktPriceSnapshotMapper priceMapper;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        clean();
        jdbc.update("""
            INSERT INTO sys_user (id, username, password_hash, role, status)
            VALUES (?, ?, '$2a$10$abcdefghijklmnopqrstuv', 'USER', 'ACTIVE')
            """, USER_ID, "rw-" + USER_ID);
        jdbc.update("""
            INSERT INTO sys_user (id, username, password_hash, role, status)
            VALUES (?, ?, '$2a$10$abcdefghijklmnopqrstuv', 'USER', 'ACTIVE')
            """, OTHER_USER_ID, "rw-" + OTHER_USER_ID);
        jdbc.update("""
            INSERT INTO ast_cash_account
            (id, user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status)
            VALUES (?, ?, 'CNY', '主账户', 5000, 5000, '2026-11-20T09:00:00', 0, 'ACTIVE')
            """, ACCOUNT_ID, USER_ID);
        jdbc.update("""
            INSERT INTO ast_cash_account
            (id, user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status)
            VALUES (?, ?, 'CNY', '备用账户', 0, 0, '2026-11-20T09:00:00', 0, 'ACTIVE')
            """, OTHER_ACCOUNT_ID, USER_ID);
        jdbc.update("""
            INSERT INTO ast_asset
            (id, user_id, class_code, market_code, type, symbol, name, currency, quantity,
             avg_cost, cost_basis, realized_pnl, status, feed_status)
            VALUES (?, ?, 'STOCK', 'SSE', 'STOCK', '600519.SH', '贵州茅台', 'CNY', 0, 0, 0, 0, 'ACTIVE', 'ACTIVE')
            """, ASSET_ID, USER_ID);
        TenantContext.set(USER_ID);
    }

    @AfterEach
    void cleanUp() {
        clean();
        TenantContext.clear();
    }

    private void clean() {
        jdbc.update("DELETE FROM val_reconciliation_log WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM val_holding_snapshot WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM val_valuation_snapshot WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_trade_revision WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_ledger_baseline WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_ledger_batch WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_trade WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_cash_flow WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_cash_account WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_asset WHERE id IN (?, ?, ?, ?, ?)",
                ASSET_ID, HK_ASSET_ID, CRYPTO_ASSET_ID, WATCH_ASSET_ID, OTHER_TENANT_ASSET_ID);
        jdbc.update("DELETE FROM sys_user WHERE id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM mkt_price_snapshot WHERE market_code = 'SSE' AND symbol = '600519.SH'");
        jdbc.update("DELETE FROM mkt_price_snapshot WHERE market_code = 'SSE' AND symbol = '600000.SH'");
        jdbc.update("DELETE FROM mkt_kline WHERE market_code = 'SSE' AND symbol = '600519.SH' "
                + "AND interval_code = '1H' AND source = 'TEST'");
        jdbc.update("DELETE FROM mkt_fx_rate WHERE base_ccy = 'HKD' AND quote_ccy = 'CNY'");
    }

    private LedgerPublishService.TradeCommand buy(double qty, double price, double fee, String at) {
        return new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "BUY",
                BigDecimal.valueOf(qty), BigDecimal.valueOf(price), BigDecimal.valueOf(fee),
                LocalDateTime.parse(at), null);
    }

    private LedgerPublishService.TradeCommand sell(double qty, double price, double fee, String at) {
        return new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "SELL",
                BigDecimal.valueOf(qty), BigDecimal.valueOf(price), BigDecimal.valueOf(fee),
                LocalDateTime.parse(at), null);
    }

    private static LedgerPublishService.CashFlowCommand deposit(double amount, String at) {
        return new LedgerPublishService.CashFlowCommand(ACCOUNT_ID, "DEPOSIT",
                BigDecimal.valueOf(amount), LocalDateTime.parse(at), null);
    }

    private static LedgerPublishService.CashFlowCommand withdraw(double amount, String at) {
        return new LedgerPublishService.CashFlowCommand(ACCOUNT_ID, "WITHDRAW",
                BigDecimal.valueOf(amount), LocalDateTime.parse(at), null);
    }

    private static String key(String name) {
        return "rwtest-" + name;
    }

    /** 落库报价，保证重放不依赖外部行情源。 */
    private void seedPrice(String at, String price) {
        seedPrice(at, "600519.SH", price);
    }

    private void seedPrice(String at, String symbol, String price) {
        MktPriceSnapshot row = new MktPriceSnapshot();
        row.setMarketCode("SSE");
        row.setSymbol(symbol);
        row.setCurrency("CNY");
        row.setPrice(new BigDecimal(price));
        row.setCapturedAt(LocalDateTime.parse(at));
        row.setSource("TEST");
        row.setStale(0);
        row.setProvider("TEST");
        priceMapper.insert(row);
    }

    private void seedHourlyKline(LocalDateTime bucketStart, String close) {
        jdbc.update("""
                INSERT INTO mkt_kline
                (market_code, asset_type, symbol, interval_code, bucket_start, open, high, low,
                 close, volume, amount, currency, source, closed)
                VALUES ('SSE', 'STOCK', '600519.SH', '1H', ?, ?, ?, ?, ?, 1000, 1000, 'CNY', 'TEST', 1)
                """, bucketStart, new BigDecimal(close), new BigDecimal(close),
                new BigDecimal(close), new BigDecimal(close));
    }

    private void seedBoundaryAsset(long id, String marketCode, String classCode, String symbol,
                                   String name, String currency) {
        jdbc.update("""
                INSERT INTO ast_asset
                (id, user_id, class_code, market_code, type, symbol, name, currency, quantity,
                 avg_cost, cost_basis, realized_pnl, status, feed_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 0, 0, 'ACTIVE', 'ACTIVE')
                """, id, USER_ID, classCode, marketCode, classCode, symbol, name, currency);
    }

    private void seedPublishedEod(LocalDateTime capturedAt) {
        jdbc.update("""
                INSERT INTO val_valuation_snapshot
                (user_id, captured_at, business_date, is_current, cur_key, is_eod, cur_eod_date,
                 expected_count, valued_count, fx_rates_cny, net_cash_flow, reconcile_status)
                VALUES (?, ?, ?, 1, ?, 1, ?, 1, 1, '{"CNY":{"rate":1}}', 0, 'SKIP')
                """, USER_ID, capturedAt, capturedAt.toLocalDate(), capturedAt, capturedAt.toLocalDate());
    }

    private void seedHkdRate(String rateDate) {
        jdbc.update("""
                INSERT INTO mkt_fx_rate
                (base_ccy, quote_ccy, rate_date, rate, is_carried, source, fetched_at)
                VALUES ('HKD', 'CNY', ?, 0.85, 0, 'TEST', CURRENT_TIMESTAMP)
                """, LocalDate.parse(rateDate));
    }

    // ===== 061/062：统一流水只读当前租户 =====

    @Test
    void ledgerQueryRejectsOtherTenantsSubjects() {
        jdbc.update("""
            INSERT INTO ast_cash_account
            (id, user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status)
            VALUES (?, ?, 'CNY', '其他租户账户', 0, 0, '2026-11-20T09:00:00', 0, 'ACTIVE')
            """, OTHER_TENANT_ACCOUNT_ID, OTHER_USER_ID);
        jdbc.update("""
            INSERT INTO ast_asset
            (id, user_id, class_code, market_code, type, symbol, name, currency, quantity,
             avg_cost, cost_basis, realized_pnl, status, feed_status)
            VALUES (?, ?, 'STOCK', 'SSE', 'STOCK', '600519.SH', '其他租户标的', 'CNY', 0, 0, 0, 0, 'ACTIVE', 'ACTIVE')
            """, OTHER_TENANT_ASSET_ID, OTHER_USER_ID);

        jdbc.update("""
            INSERT INTO ast_trade
            (user_id, asset_id, cash_account_id, side, qty, price, amount, avg_cost_after,
             cost_basis_after, realized_pnl_after, cost_delta, fx_rate, fx_rate_mode,
             cash_balance_after, origin_batch_id, batch_entry_no, traded_at)
            VALUES (?, ?, ?, 'BUY', 1, 100, 100, 100, 100, 0, 100, 1, 'FIXED', 4900,
                    987654001, 1, '2026-11-30T10:00:00')
            """, OTHER_USER_ID, OTHER_TENANT_ASSET_ID, OTHER_TENANT_ACCOUNT_ID);
        jdbc.update("""
            INSERT INTO ast_cash_flow
            (user_id, cash_account_id, type, amount, currency, fx_rate, fx_rate_mode,
             cash_balance_after, origin_batch_id, batch_entry_no, occurred_at)
            VALUES (?, ?, 'DEPOSIT', 100, 'CNY', 1, 'FIXED', 100,
                    987654002, 1, '2026-11-30T10:05:00')
            """, OTHER_USER_ID, OTHER_TENANT_ACCOUNT_ID);

        TenantContext.set(USER_ID);
        assertThatThrownBy(() -> entryQueryService.list(null, OTHER_TENANT_ASSET_ID, null,
                LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-01"), 20, null, "next"))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.NOT_FOUND));
        assertThatThrownBy(() -> entryQueryService.list(null, null, OTHER_TENANT_ACCOUNT_ID,
                LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-01"), 20, null, "next"))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.NOT_FOUND));

        Map<String, Object> plain = entryQueryService.list(null, null, null,
                LocalDate.parse("2026-11-30"), LocalDate.parse("2026-12-01"), 20, null, "next");
        assertThat(toItems(plain)).isEmpty();
        assertThat(((Number) ((Map<?, ?>) plain.get("summary")).get("count")).longValue()).isZero();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> toItems(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("items");
    }

    // ===== 040：已发布 EOD 的组合边界保护 =====

    @Test
    void earlierClosingMarketTradeKeepsLaterPortfolioCutoff() {
        seedBoundaryAsset(HK_ASSET_ID, "HKEX", "STOCK", "09927.HK", "香港测试标的", "HKD");
        seedPublishedEod(LocalDateTime.parse("2026-11-30T16:00:00"));
        seedHkdRate("2026-11-30");
        seedPrice(LocalDateTime.now().minusHours(1).withNano(0).toString(), "100");

        Map<String, Object> result = commandService.submitTrade(key("portfolio-cutoff-ok"),
                buy(1, 100, 0, "2026-11-30T14:10:00"));

        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
    }

    @Test
    void matchingHourlyKlineIsUsedWithoutMinuteSnapshot() {
        seedHourlyKline(LocalDateTime.parse("2026-11-30T14:00:00"), "42.00");

        Map<String, Object> result = commandService.submitTrade(key("hourly-price-fallback"),
                buy(100, 41.12, 10, "2026-11-30T14:10:00"));

        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("""
                SELECT price FROM mkt_price_snapshot
                WHERE market_code = 'SSE' AND symbol = '600519.SH'
                  AND captured_at = '2026-11-30T14:10:00'
                """, BigDecimal.class)).isEqualByComparingTo("42.00");
    }

    @Test
    void missingHourlyKlineFallsBackToTradePriceWithoutBlocking() {
        Map<String, Object> result = commandService.submitTrade(key("trade-price-fallback"),
                buy(100, 41.12, 10, "2026-11-30T14:10:00"));

        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("""
                SELECT price FROM mkt_price_snapshot
                WHERE market_code = 'SSE' AND symbol = '600519.SH'
                  AND captured_at = '2026-11-30T14:10:00'
                """, BigDecimal.class)).isEqualByComparingTo("41.12");
    }

    @Test
    void laterMarketAssetStillRejectsChangedPortfolioCutoff() {
        seedBoundaryAsset(HK_ASSET_ID, "HKEX", "STOCK", "09927.HK", "香港测试标的", "HKD");
        seedBoundaryAsset(CRYPTO_ASSET_ID, "BINANCE", "CRYPTO", "BTC", "比特币测试标的", "USDT");
        seedPublishedEod(LocalDateTime.parse("2026-11-30T16:00:00"));

        assertThatThrownBy(() -> commandService.submitTrade(key("portfolio-cutoff-blocked"),
                buy(1, 100, 0, "2026-11-30T14:10:00")))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.FINANCIAL_DAY_CHANGED));
    }

    // ===== 051：新增现金账户 =====

    @Test
    void createCashAccountRejectsDuplicateNameAndCountsHistoricalFundingOnce() {
        Map<String, Object> listed = cashAccountService.list();
        assertThat((Integer) listed.get("total")).isEqualTo(2);

        assertThatThrownBy(() -> cashAccountService.create(key("dup"),
                new CashAccountService.CreateRequest("CNY", "主账户", BigDecimal.ZERO, null)))
                .isInstanceOfSatisfying(BizException.class, error -> {
                    assertThat(error.bizCode()).isEqualTo(BizCode.ACCOUNT_NAME_EXISTS);
                    assertThat(error.data()).isNotNull();
                });

        Map<String, Object> created = cashAccountService.create(key("history"),
                new CashAccountService.CreateRequest("CNY", "历史户", BigDecimal.valueOf(1000),
                        LocalDateTime.parse("2026-11-21T09:00:00")));
        long newAccountId = ((Number) created.get("accountId")).longValue();

        Map<String, Object> flow = cashAccountService.dailyFlow(newAccountId,
                LocalDate.parse("2026-11-21"), LocalDate.parse("2026-11-21"));
        assertThat(((Map<?, ?>) flow.get("external")).get("openingFunding")).isEqualTo("1000.00");
        assertThat(flow.get("openingBalance")).isEqualTo("0.00");
        assertThat(flow.get("closingBalance")).isEqualTo("1000.00");
    }

    // ===== 052：查看现金账户 =====

    @Test
    void listCashAccountsShowsBalanceAndFx() {
        Map<String, Object> listed = cashAccountService.list();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) listed.get("items");
        assertThat(items).hasSize(2);
        for (Map<String, Object> item : items) {
            assertThat(item.get("balanceCny")).isNotNull();
            assertThat(item.get("fxRateMode")).isEqualTo("EXACT");
            assertThat(item.get("asOf")).isNotNull();
        }
        assertThat(((Number) items.get(0).get("id")).longValue()).isEqualTo(ACCOUNT_ID);
    }

    // ===== 053：编辑现金账户 =====

    @Test
    void updateCashAccountEnforcesUniqueNameAndDerivedBalance() {
        cashAccountService.update(ACCOUNT_ID, new CashAccountService.UpdateRequest("招商主账户", null, null, null, null));
        assertThat(cashAccountService.list().get("total")).isEqualTo(2);

        // 改名撞名 → 4018
        assertThatThrownBy(() -> cashAccountService.update(OTHER_ACCOUNT_ID,
                new CashAccountService.UpdateRequest("招商主账户", null, null, null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.ACCOUNT_NAME_EXISTS));

        // 已有流水的账户期初不可直改（余额由账本驱动）
        commandService.submitCashFlow(key("flow-before-update"), deposit(100, "2026-11-23T09:00:00"));
        assertThatThrownBy(() -> cashAccountService.update(ACCOUNT_ID,
                new CashAccountService.UpdateRequest(null, BigDecimal.valueOf(9999), null, null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.FIELD_IMMUTABLE));
    }

    // ===== 054：记一笔出入金 =====

    @Test
    void cashFlowDepositIncreasesBalanceAndWithdrawRejectsInsufficient() {
        Map<String, Object> result = commandService.submitCashFlow(key("deposit-1"),
                deposit(2000, "2026-11-23T09:00:00"));
        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(result.get("cashBalanceAfter")).isEqualTo("7000.00");

        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?",
                BigDecimal.class, ACCOUNT_ID)).isEqualByComparingTo("7000");

        // 出金不足 → 4002
        assertThatThrownBy(() -> commandService.submitCashFlow(key("withdraw-big"),
                withdraw(99999, "2026-11-23T10:00:00")))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CASH_INSUFFICIENT));
    }

    // ===== 055：记一笔交易 =====

    @Test
    void tradeBuyCapitalizesFeeAndRejectsOutOfSession() {
        Map<String, Object> result = commandService.submitTrade(key("buy-1"),
                buy(10, 100, 10, "2026-11-23T09:35:00"));
        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        // 现金变动 = -(1000 + 10) = -1010 → 3990
        assertThat(result.get("cashBalanceAfter")).isEqualTo("3990.00");
        assertThat(result.get("avgCostAfter")).isEqualTo("101.000000");
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("10");

        // 时段外（周六上午）→ 4010
        assertThatThrownBy(() -> commandService.submitTrade(key("buy-weekend"),
                buy(1, 100, 0, "2026-11-28T10:00:00")))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.SESSION_INVALID));

        // 资金不足 → 4002
        assertThatThrownBy(() -> commandService.submitTrade(key("buy-too-much"),
                buy(1000, 100, 0, "2026-11-23T10:00:00")))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CASH_INSUFFICIENT));
    }

    @Test
    void firstBuyBackfillExemptsWindowButLaterBackfillRejected() {
        // 账户生效时间提前，允许 10 月补录
        jdbc.update("UPDATE ast_cash_account SET opened_at = '2026-09-01T09:00:00' WHERE id = ?", ACCOUNT_ID);
        // 首笔买入豁免 30 天窗口（2026-10-01 距今超 30 天）
        commandService.submitTrade(key("first-buy-old"),
                buy(10, 100, 0, "2026-10-01T09:35:00"));
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("10");

        // 第二笔超窗买入 → 4011
        assertThatThrownBy(() -> commandService.submitTrade(key("second-buy-old"),
                buy(1, 100, 0, "2026-10-02T09:35:00")))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.WINDOW_EXCEEDED));
    }

    // ===== 056：批量补录 =====

    @Test
    void batchAcceptsMixedEntriesAtomicallyAndRejectsInvalidWholesale() {
        List<LedgerPublishService.BatchEntry> entries = List.of(
                new LedgerPublishService.BatchEntry("CASH_FLOW", null, ACCOUNT_ID, null, null, null, null,
                        null, "DEPOSIT", BigDecimal.valueOf(2000), LocalDateTime.parse("2026-11-23T09:00:00"), null),
                new LedgerPublishService.BatchEntry("TRADE", ASSET_ID, ACCOUNT_ID, "BUY",
                        BigDecimal.valueOf(10), BigDecimal.valueOf(100), BigDecimal.valueOf(10),
                        LocalDateTime.parse("2026-11-23T09:35:00"), null, null, null, null));
        Map<String, Object> result = commandService.submitBatch(key("batch-1"), entries);
        assertThat(result.get("recomputeStatus")).isEqualTo("PENDING");
        assertThat(result.get("batchId")).isNotNull();

        // 任一条无效 → 整批拒绝（出金 99999 不可行）
        List<LedgerPublishService.BatchEntry> invalid = List.of(
                new LedgerPublishService.BatchEntry("CASH_FLOW", null, ACCOUNT_ID, null, null, null, null,
                        null, "WITHDRAW", BigDecimal.valueOf(99999), LocalDateTime.parse("2026-11-23T09:30:00"), null),
                new LedgerPublishService.BatchEntry("TRADE", ASSET_ID, ACCOUNT_ID, "BUY",
                        BigDecimal.ONE, BigDecimal.valueOf(100), BigDecimal.ZERO,
                        LocalDateTime.parse("2026-11-23T09:35:00"), null, null, null, null));
        assertThatThrownBy(() -> commandService.submitBatch(key("batch-invalid"), invalid))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CASH_INSUFFICIENT));
        // 无效批次整批未落库（有效批次的出金也不存在；异步工作器可能已处理有效批次，故按方向断言）
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ast_cash_flow WHERE user_id = ? AND type = 'WITHDRAW'",
                Integer.class, USER_ID)).isZero();

        // 超 200 条 → 4023
        List<LedgerPublishService.BatchEntry> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i < 201; i++) {
            tooMany.add(new LedgerPublishService.BatchEntry("CASH_FLOW", null, ACCOUNT_ID, null, null, null,
                    null, null, "DEPOSIT", BigDecimal.ONE,
                    LocalDateTime.parse("2026-11-23T09:00:00"), null));
        }
        assertThatThrownBy(() -> commandService.submitBatch(key("batch-limit"), tooMany))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.BATCH_LIMIT));
    }

    // ===== 057：更正交易 =====

    @Test
    void amendTradeValidatesVersionWritesRevisionAndReplays() {
        Map<String, Object> created = commandService.submitTrade(key("amend-buy"),
                buy(10, 100, 0, "2026-11-23T09:35:00"));
        long tradeId = ((Number) created.get("tradeId")).longValue();

        // 版本不匹配 → 4020
        assertThatThrownBy(() -> commandService.amendTrade(key("amend-wrong-version"),
                new LedgerPublishService.AmendTradeCommand(tradeId, "5", "误填",
                        null, BigDecimal.ONE, null, null, null)))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.VERSION_CONFLICT));

        // 白名单外字段不可改：方向变更被拒绝（构造不可变字段通过 targetId 不变更方向——
        // 修正接口只接受 tradedAt/qty/price/fee/remark，无法表达改方向，白名单由签名保证。）
        Map<String, Object> amended = commandService.amendTrade(key("amend-ok"),
                new LedgerPublishService.AmendTradeCommand(tradeId, "0", "实际成交 100 股",
                        LocalDateTime.parse("2026-11-23T09:40:00"), BigDecimal.valueOf(100),
                        BigDecimal.valueOf(10.05), BigDecimal.valueOf(5), "补正数量"));
        assertThat(amended.get("recomputeStatus")).isEqualTo("PUBLISHED");

        AstTrade row = tradeMapper.selectById(tradeId);
        assertThat(row.getRevisionNo()).isEqualTo(1);
        assertThat(row.getQty()).isEqualByComparingTo("100");
        assertThat(row.getTradedAt()).isEqualTo(LocalDateTime.parse("2026-11-23T09:40:00"));
        Integer revisions = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ast_trade_revision WHERE subject_id = ? AND action = 'AMEND'",
                Integer.class, tradeId);
        assertThat(revisions).isEqualTo(1);
        String beforeJson = jdbc.queryForObject(
                "SELECT before_json FROM ast_trade_revision WHERE subject_id = ? AND revision_no = 1",
                String.class, tradeId);
        assertThat(beforeJson).contains("\"qty\":10");

        // 账本末态按更正后重放：持仓 100 股 @ 10.05（含 5 费用资本化）
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("100");
    }

    // ===== 058：更正出入金 =====

    @Test
    void amendCashFlowMovesAmountAndKeepsRevisionHistory() {
        Map<String, Object> created = commandService.submitCashFlow(key("flow-amend"),
                deposit(2000, "2026-11-23T09:00:00"));
        long flowId = ((Number) created.get("cashFlowId")).longValue();

        Map<String, Object> amended = commandService.amendCashFlow(key("flow-amend-ok"),
                new LedgerPublishService.AmendCashFlowCommand(flowId, "0", "更正金额",
                        LocalDateTime.parse("2026-11-23T09:30:00"), BigDecimal.valueOf(3000), null));
        assertThat(amended.get("recomputeStatus")).isEqualTo("PUBLISHED");

        AstCashFlow row = cashFlowMapper.selectById(flowId);
        assertThat(row.getRevisionNo()).isEqualTo(1);
        assertThat(row.getAmount()).isEqualByComparingTo("3000");
        assertThat(row.getOccurredAt()).isEqualTo(LocalDateTime.parse("2026-11-23T09:30:00"));

        // 账本余额按新值重放
        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?",
                BigDecimal.class, ACCOUNT_ID)).isEqualByComparingTo("8000");
    }

    // ===== 059/060：撤销 =====

    @Test
    void reverseTradeRemovesBothRowsFromEffectiveSet() {
        commandService.submitTrade(key("reverse-buy"), buy(10, 100, 0, "2026-11-23T09:35:00"));
        Map<String, Object> created = commandService.submitTrade(key("reverse-sell"),
                sell(10, 110, 0, "2026-11-23T10:35:00"));
        long sellId = ((Number) created.get("tradeId")).longValue();

        Map<String, Object> reversed = commandService.reverseTrade(key("reverse-do"),
                sellId, "录错价格");
        assertThat(reversed.get("recomputeStatus")).isEqualTo("PUBLISHED");

        // 原笔作废 + 反向行留痕；计算排除两行 → 持仓回到 10 股，现金回到买入后状态 4000。
        AstTrade original = tradeMapper.selectById(sellId);
        assertThat(original.getVoidedAt()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ast_trade WHERE reverse_of = ?",
                Integer.class, sellId)).isEqualTo(1);
        long reverseId = jdbc.queryForObject("SELECT id FROM ast_trade WHERE reverse_of = ?",
                Long.class, sellId);
        assertThat(entryQueryService.detail("TRADE", reverseId).get("amount")).isEqualTo("-1100.00");
        assertThat(entryQueryService.detail("TRADE", sellId).get("voidedAt")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?",
                BigDecimal.class, ACCOUNT_ID)).isEqualByComparingTo("4000");

        // 再次撤销 → 4006
        assertThatThrownBy(() -> commandService.reverseTrade(key("reverse-again"), sellId, null))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.ALREADY_REVERSED));
    }

    @Test
    void reverseCashFlowRejectsWhenSubsequentCashInsufficient() {
        Map<String, Object> created = commandService.submitCashFlow(key("reverse-flow"),
                deposit(2000, "2026-11-23T09:00:00"));
        long flowId = ((Number) created.get("cashFlowId")).longValue();
        // 后续花费现金 → 撤销入金会导致余额不足
        commandService.submitTrade(key("reverse-flow-buy"), buy(55, 100, 0, "2026-11-23T10:00:00"));

        assertThatThrownBy(() -> commandService.reverseCashFlow(key("reverse-flow-do"), flowId, null))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CASH_INSUFFICIENT));
        // 失败保留原状态
        assertThat(cashFlowMapper.selectById(flowId).getVoidedAt()).isNull();
    }

    // ===== 061：统一流水（同毫秒往返）=====

    @Test
    void mergedEntriesPaginateSameMillisecondRowsWithoutDuplication() {
        commandService.submitTrade(key("merge-trade"), buy(10, 100, 0, "2026-11-23T10:00:00"));
        commandService.submitCashFlow(key("merge-flow"), deposit(500, "2026-11-23T10:00:00"));

        // 第一页 limit=1：TRADE（kindRank=0）在前
        Map<String, Object> page1 = entryQueryService.list(null, null, null,
                LocalDate.parse("2026-11-23"), LocalDate.parse("2026-11-23"), 1, null, "next");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items1 = (List<Map<String, Object>>) page1.get("items");
        assertThat(items1).hasSize(1);
        assertThat(items1.get(0).get("source")).isEqualTo("TRADE");
        assertThat(items1.get(0).get("kind")).isEqualTo("BUY");
        assertThat((Boolean) page1.get("hasMore")).isTrue();

        // 第二页：同毫秒 CASH
        Map<String, Object> page2 = entryQueryService.list(null, null, null,
                LocalDate.parse("2026-11-23"), LocalDate.parse("2026-11-23"), 1,
                (String) page1.get("nextCursor"), "next");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items2 = (List<Map<String, Object>>) page2.get("items");
        assertThat(items2).hasSize(1);
        assertThat(items2.get(0).get("source")).isEqualTo("CASH");
        assertThat(items2.get(0).get("kind")).isEqualTo("DEPOSIT");
        // 两行各出现一次，不重复
        assertThat(items2.get(0).get("id")).isNotEqualTo(items1.get(0).get("id"));

        // 回翻第一页：与首次第一页完全一致
        Map<String, Object> back = entryQueryService.list(null, null, null,
                LocalDate.parse("2026-11-23"), LocalDate.parse("2026-11-23"), 1,
                (String) page2.get("prevCursor"), "prev");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> itemsBack = (List<Map<String, Object>>) back.get("items");
        assertThat(itemsBack).hasSize(1);
        assertThat(itemsBack.get(0).get("source")).isEqualTo("TRADE");
        assertThat(itemsBack.get(0).get("id")).isEqualTo(items1.get(0).get("id"));
    }

    @Test
    void mergedEntriesCanTraverseSeveralSameTimeRowsInBothDirections() {
        commandService.submitTrade(key("cursor-trade-1"), buy(1, 100, 5, "2026-11-23T10:00:00"));
        commandService.submitTrade(key("cursor-trade-2"), buy(1, 100, 0, "2026-11-23T10:00:00"));
        commandService.submitCashFlow(key("cursor-flow-1"), deposit(500, "2026-11-23T10:00:00"));
        commandService.submitCashFlow(key("cursor-flow-2"), deposit(300, "2026-11-23T10:00:00"));

        LocalDate date = LocalDate.parse("2026-11-23");
        List<String> forward = new java.util.ArrayList<>();
        String cursor = null;
        Map<String, Object> page = null;
        for (int i = 0; i < 4; i++) {
            page = entryQueryService.list(null, null, null, date, date, 1, cursor, "next");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("items");
            assertThat(rows).hasSize(1);
            forward.add(rows.get(0).get("source") + ":" + rows.get(0).get("id"));
            cursor = (String) page.get("nextCursor");
            @SuppressWarnings("unchecked")
            Map<String, Object> summary = (Map<String, Object>) page.get("summary");
            assertThat(((Number) summary.get("count")).longValue()).isEqualTo(4);
            assertThat(summary.get("netCashImpact")).isEqualTo("595.00");
        }
        assertThat(forward).doesNotHaveDuplicates();
        assertThat(forward.stream().map(value -> value.split(":")[0]).toList())
                .containsExactly("TRADE", "TRADE", "CASH", "CASH");
        assertThat(page.get("hasMore")).isEqualTo(false);

        for (int i = 2; i >= 0; i--) {
            page = entryQueryService.list(null, null, null, date, date, 1,
                    (String) page.get("prevCursor"), "prev");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("items");
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).get("source") + ":" + rows.get(0).get("id")).isEqualTo(forward.get(i));
        }
        assertThat(page.get("prevCursor")).isNull();
        assertThat(page.get("hasMore")).isEqualTo(true);

        Map<String, Object> cashOnly = entryQueryService.list(null, null, ACCOUNT_ID,
                date, date, 20, null, "next");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cashRows = (List<Map<String, Object>>) cashOnly.get("items");
        assertThat(cashRows).hasSize(2).allSatisfy(row -> assertThat(row.get("source")).isEqualTo("CASH"));
        Map<String, Object> tradeOnly = entryQueryService.list(null, ASSET_ID, null,
                date, date, 20, null, "next");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tradeRows = (List<Map<String, Object>>) tradeOnly.get("items");
        assertThat(tradeRows).hasSize(2).allSatisfy(row -> assertThat(row.get("source")).isEqualTo("TRADE"));

        assertThatThrownBy(() -> entryQueryService.list(null, 998877L, null,
                date, date, 20, null, "next"))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.NOT_FOUND));
        assertThatThrownBy(() -> entryQueryService.list(null, null, null,
                date, date, 101, null, "next"))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.PARAM_INVALID));
        assertThatThrownBy(() -> entryQueryService.list(null, null, null,
                date, date, 1, null, "prev"))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.PARAM_INVALID));
    }

    @Test
    void openingBalanceAppearsAsReadOnlyLedgerEntry() {
        LocalDate openedDate = LocalDate.parse("2026-11-20");
        Map<String, Object> page = entryQueryService.list(null, null, null,
                openedDate, openedDate, 20, null, "next");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("items");

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("source")).isEqualTo("CASH");
        assertThat(rows.get(0).get("kind")).isEqualTo("OPENING");
        assertThat(((Number) rows.get(0).get("id")).longValue()).isEqualTo(-ACCOUNT_ID);
        assertThat(rows.get(0).get("amount")).isEqualTo("5000.00");
        assertThat(rows.get(0).get("cashImpact")).isEqualTo("5000.00");
        assertThat(rows.get(0).get("note")).isEqualTo("开户注资");
        assertThat(rows.get(0).get("canAmend")).isEqualTo(false);
        assertThat(rows.get(0).get("canVoid")).isEqualTo(false);
        assertThat(((Map<?, ?>) page.get("summary")).get("netCashImpact")).isEqualTo("5000.00");

        Map<String, Object> detail = entryQueryService.detail("CASH", -ACCOUNT_ID);
        assertThat(detail.get("kind")).isEqualTo("OPENING");
        assertThat(detail.get("accountId")).isEqualTo((long) ACCOUNT_ID);
        assertThat(detail.get("canAmend")).isEqualTo(false);
        assertThat(detail.get("canVoid")).isEqualTo(false);

        long secondAccountId = OTHER_ACCOUNT_ID + 1;
        jdbc.update("""
            INSERT INTO ast_cash_account
            (id, user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status)
            VALUES (?, ?, 'CNY', '第二主账户', 1000, 1000, '2026-11-20T09:00:00', 0, 'ACTIVE')
            """, secondAccountId, USER_ID);

        Map<String, Object> openingPage1 = entryQueryService.list("OPENING", null, null,
                openedDate, openedDate, 1, null, "next");
        Map<String, Object> openingPage2 = entryQueryService.list("OPENING", null, null,
                openedDate, openedDate, 1, (String) openingPage1.get("nextCursor"), "next");
        Map<String, Object> openingBack = entryQueryService.list("OPENING", null, null,
                openedDate, openedDate, 1, (String) openingPage2.get("prevCursor"), "prev");
        assertThat(((Number) ((Map<?, ?>) ((List<?>) openingPage1.get("items")).get(0)).get("id")).longValue())
                .isEqualTo(-ACCOUNT_ID);
        assertThat(((Number) ((Map<?, ?>) ((List<?>) openingPage2.get("items")).get(0)).get("id")).longValue())
                .isEqualTo(-secondAccountId);
        assertThat(((Number) ((Map<?, ?>) ((List<?>) openingBack.get("items")).get(0)).get("id")).longValue())
                .isEqualTo(-ACCOUNT_ID);

        Map<String, Object> cashFlowsOnly = entryQueryService.list("DEPOSIT,WITHDRAW", null, null,
                openedDate, openedDate, 20, null, "next");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cashRows = (List<Map<String, Object>>) cashFlowsOnly.get("items");
        assertThat(cashRows).isEmpty();
        assertThat(((Map<?, ?>) cashFlowsOnly.get("summary")).get("count")).isEqualTo(0L);
    }

    // ===== 062：流水详情 =====

    @Test
    void entryDetailDistinguishesNumericIdsAcrossSources() {
        Map<String, Object> trade = commandService.submitTrade(key("detail-trade"),
                buy(10, 100, 0, "2026-11-23T09:35:00"));
        long tradeId = ((Number) trade.get("tradeId")).longValue();
        Map<String, Object> flow = commandService.submitCashFlow(key("detail-flow"),
                deposit(500, "2026-11-23T09:36:00"));
        long flowId = ((Number) flow.get("cashFlowId")).longValue();

        Map<String, Object> tradeDetail = entryQueryService.detail("TRADE", tradeId);
        assertThat(tradeDetail.get("source")).isEqualTo("TRADE");
        assertThat(tradeDetail.get("quantity")).isEqualTo("10.000000");
        assertThat((Boolean) tradeDetail.get("canVoid")).isTrue();

        Map<String, Object> flowDetail = entryQueryService.detail("CASH", flowId);
        assertThat(flowDetail.get("source")).isEqualTo("CASH");
        assertThat(flowDetail.get("amount")).isEqualTo("500.00");

        // 越权/未知 id → 3002
        assertThatThrownBy(() -> entryQueryService.detail("TRADE", 998877L))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.NOT_FOUND));
        // 非法 source → 1001
        assertThatThrownBy(() -> entryQueryService.detail("FX", tradeId))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.PARAM_INVALID));
    }

    // ===== 063/064：校准上下文与提交 =====

    @Test
    void calibrationContextAllowsDayActivityAndValidatesSelectedSubjects() {
        seedPrice(LocalDateTime.now().minusHours(1).withNano(0).toString(), "100");
        commandService.submitTrade(key("ctx-trade"), buy(10, 100, 0,
                LocalDate.now().atTime(9, 35).toString()));

        // 上下文不再因用户当天有任意记账而全局冻结。
        Map<String, Object> context = calibrationService.context();
        assertThat((Boolean) context.get("canCalibrate")).isTrue();
        assertThat(context.get("blockedCode")).isNull();
        assertThat(context.get("baselineAt")).isEqualTo(LocalDate.now().atStartOfDay());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cashRows = (List<Map<String, Object>>) context.get("cashAccounts");
        assertThat(cashRows).extracting(row -> row.get("cashAccountId"))
                .containsExactly((long) ACCOUNT_ID, (long) OTHER_ACCOUNT_ID);

        // 但所选标的当日已有交易时仍拒绝，避免锚点后的交易叠加导致最终数量错误。
        assertThatThrownBy(() -> calibrationService.calibrate(key("ctx-selected-trade"),
                new CalibrationService.CalibrateRequest("盘点持仓", null, null,
                        List.of(new CalibrationService.PositionInput(ASSET_ID, BigDecimal.TEN, BigDecimal.valueOf(101))),
                        List.of())))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CALIBRATION_DAY_CONFLICT));

        // 所选现金账户当日已有出入金时也拒绝。
        commandService.submitCashFlow(key("ctx-flow"),
                new LedgerPublishService.CashFlowCommand(ACCOUNT_ID, "DEPOSIT",
                        BigDecimal.valueOf(100), LocalDateTime.now().withNano(0), null));
        assertThatThrownBy(() -> calibrationService.calibrate(key("ctx-selected-flow"),
                new CalibrationService.CalibrateRequest("盘点现金", null, null,
                        List.of(),
                        List.of(new CalibrationService.CashInput(ACCOUNT_ID, BigDecimal.valueOf(5000))))))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CALIBRATION_DAY_CONFLICT));
    }

    @Test
    void positionCalibrationAllowsUnrelatedDayActivityAndBlocksSelectedAssetTrade() {
        seedBoundaryAsset(WATCH_ASSET_ID, "SSE", "STOCK", "600000.SH", "零持仓期初标的", "CNY");
        seedPrice(LocalDateTime.now().minusMinutes(1).withNano(0).toString(), "600000.SH", "20");
        commandService.submitCashFlow(key("position-context-flow"),
                new LedgerPublishService.CashFlowCommand(ACCOUNT_ID, "DEPOSIT",
                        BigDecimal.valueOf(100), LocalDateTime.now().withNano(0), null));
        assertThat((Boolean) calibrationService.context().get("canCalibrate")).isTrue();

        Map<String, Object> result = calibrationService.calibrate(key("position-unrelated"),
                new CalibrationService.CalibrateRequest("期初持仓", null, null,
                        List.of(new CalibrationService.PositionInput(
                                WATCH_ASSET_ID, BigDecimal.valueOf(5), BigDecimal.valueOf(20))),
                        List.of()));
        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, WATCH_ASSET_ID)).isEqualByComparingTo("5");

        commandService.submitTrade(key("position-watch-buy"),
                new LedgerPublishService.TradeCommand(WATCH_ASSET_ID, ACCOUNT_ID, "BUY",
                        BigDecimal.ONE, BigDecimal.valueOf(10), BigDecimal.ZERO,
                        LocalDate.now().atTime(9, 35), null));
        assertThatThrownBy(() -> calibrationService.calibrate(key("position-selected-conflict"),
                new CalibrationService.CalibrateRequest("再次覆盖", null, null,
                        List.of(new CalibrationService.PositionInput(
                                WATCH_ASSET_ID, BigDecimal.valueOf(6), BigDecimal.valueOf(21))),
                        List.of())))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CALIBRATION_DAY_CONFLICT));
    }

    @Test
    void calibrateUpdatesOnlyChosenSubjectsAndFreezesAnchor() {
        commandService.submitTrade(key("cal-buy"), buy(10, 100, 0, "2026-11-23T09:35:00"));
        // 当前：持仓 10 @ 100，现金 3990。校准只更新现金主体。
        Map<String, Object> result = calibrationService.calibrate(key("cal-do"),
                new CalibrationService.CalibrateRequest("盘点现金", null, null, null,
                        List.of(new CalibrationService.CashInput(ACCOUNT_ID, BigDecimal.valueOf(4500)))));
        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(result.get("baselineAt")).isEqualTo(LocalDate.now().atStartOfDay());
        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?",
                BigDecimal.class, ACCOUNT_ID)).isEqualByComparingTo("4500");
        // 未选择的主体保持原值
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("10");

        // 校准后锚点冻结：锚点前新流水 → 4024
        assertThatThrownBy(() -> commandService.submitTrade(key("cal-early"),
                buy(1, 100, 0, "2026-11-23T10:35:00")))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.BEFORE_ANCHOR));

        // 校准后现金不足的重放仍然拒绝（现金流无时段约束）
        assertThatThrownBy(() -> commandService.submitCashFlow(key("cal-big"),
                new LedgerPublishService.CashFlowCommand(ACCOUNT_ID, "WITHDRAW",
                        BigDecimal.valueOf(99999), LocalDateTime.now().withNano(0), null)))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CASH_INSUFFICIENT));
    }

    @Test
    void openingPositionUsesBaselineWithoutCreatingTradeOrDebitingCash() {
        // 期初持仓发布估值时需要一份仍在沿用窗口内的确定性报价。
        seedPrice(LocalDateTime.now().minusHours(1).withNano(0).toString(), "100");
        int tradeCountBefore = jdbc.queryForObject(
                "SELECT COUNT(*) FROM ast_trade WHERE user_id = ?", Integer.class, USER_ID);
        BigDecimal cashBefore = jdbc.queryForObject(
                "SELECT balance FROM ast_cash_account WHERE id = ?", BigDecimal.class, ACCOUNT_ID);

        Map<String, Object> result = calibrationService.calibrate(key("opening-position"),
                new CalibrationService.CalibrateRequest("系统启用前已有持仓", null, null,
                        List.of(new CalibrationService.PositionInput(
                                ASSET_ID, BigDecimal.valueOf(100), BigDecimal.valueOf(80.25))),
                        List.of()));

        assertThat(result.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(result.get("baselineAt")).isEqualTo(LocalDate.now().atStartOfDay());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ast_trade WHERE user_id = ?", Integer.class, USER_ID))
                .isEqualTo(tradeCountBefore);
        assertThat(jdbc.queryForObject(
                "SELECT balance FROM ast_cash_account WHERE id = ?", BigDecimal.class, ACCOUNT_ID))
                .isEqualByComparingTo(cashBefore);
        assertThat(jdbc.queryForObject(
                "SELECT quantity FROM ast_asset WHERE id = ?", BigDecimal.class, ASSET_ID))
                .isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject(
                "SELECT avg_cost FROM ast_asset WHERE id = ?", BigDecimal.class, ASSET_ID))
                .isEqualByComparingTo("80.25");
        assertThat(jdbc.queryForObject(
                "SELECT cost_basis FROM ast_asset WHERE id = ?", BigDecimal.class, ASSET_ID))
                .isEqualByComparingTo("8025");
        assertThat(jdbc.queryForObject(
                "SELECT baseline_qty FROM ast_asset WHERE id = ?", BigDecimal.class, ASSET_ID))
                .isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject(
                "SELECT baseline_avg_cost FROM ast_asset WHERE id = ?", BigDecimal.class, ASSET_ID))
                .isEqualByComparingTo("80.25");
    }

    // ===== 065：撤销最近校准 =====

    @Test
    void revertRestoresPreviousAnchorStateAndRejectsNonLatest() {
        commandService.submitTrade(key("rev-buy"), buy(10, 100, 0, "2026-11-23T09:35:00"));
        Map<String, Object> calibrated = calibrationService.calibrate(key("rev-cal"),
                new CalibrationService.CalibrateRequest("盘点", null, null,
                        List.of(new CalibrationService.PositionInput(ASSET_ID, BigDecimal.valueOf(50),
                                BigDecimal.valueOf(99))),
                        List.of(new CalibrationService.CashInput(ACCOUNT_ID, BigDecimal.valueOf(1234)))));
        long batchId = ((Number) calibrated.get("batchId")).longValue();
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("50");

        // 撤销 → 恢复校准前状态（10 股 @ 100，现金 4000）
        Map<String, Object> reverted = calibrationService.revert(batchId, key("rev-undo"), "校准有误");
        assertThat(reverted.get("recomputeStatus")).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_ID)).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?",
                BigDecimal.class, ACCOUNT_ID)).isEqualByComparingTo("4000");

        // 不可再撤销（已撤销）→ 4029
        assertThatThrownBy(() -> calibrationService.revert(batchId, key("rev-undo2"), null))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.CALIBRATION_NOT_REVERTABLE));

        // 撤销后锚点解除：11-23 的交易不再 4024
        Map<String, Object> trade = commandService.submitTrade(key("rev-after"),
                buy(1, 100, 0, "2026-11-23T10:35:00"));
        assertThat(trade.get("recomputeStatus")).isEqualTo("PUBLISHED");
    }

    // ===== 066：单账户日变动 =====

    @Test
    void dailyFlowReconcilesExternalSettleAndAdjustment() {
        commandService.submitCashFlow(key("df-deposit"), deposit(2000, "2026-11-23T09:00:00"));
        commandService.submitTrade(key("df-buy"), buy(50, 120.138, 10, "2026-11-23T10:00:00"));
        commandService.submitTrade(key("df-sell"), sell(25, 266.81, 10, "2026-11-23T13:00:00"));

        Map<String, Object> flow = cashAccountService.dailyFlow(ACCOUNT_ID,
                LocalDate.parse("2026-11-23"), LocalDate.parse("2026-11-23"));
        assertThat(flow.get("accountId")).isEqualTo((Object) ACCOUNT_ID);
        Map<?, ?> external = (Map<?, ?>) flow.get("external");
        assertThat(external.get("deposit")).isEqualTo("2000.00");
        Map<?, ?> settle = (Map<?, ?>) flow.get("settle");
        assertThat(settle.get("feeTotal")).isEqualTo("20.00");
        // 买含费流出 = 50*120.138+10 = 6016.90；卖净入 = 25*266.81-10 = 6660.25
        assertThat(settle.get("buyOutflow")).isEqualTo("6016.90");
        assertThat(settle.get("sellInflow")).isEqualTo("6660.25");
        assertThat((Boolean) ((Map<?, ?>) flow.get("check")).get("passed")).isTrue();
        assertThat(flow.get("closingBalanceCny")).isNotNull();
        assertThat(flow.get("provisional")).isEqualTo(false);
    }

    // ===== 067/068：持仓列表与详情 =====

    @Test
    void assetListSeparatesPricedAndUnpricedWatchAssets() {
        // 先播种报价：避免建仓时估值回退到静态 Provider 样本价。
        seedPrice(LocalDateTime.now().minusHours(1).withNano(0).toString(), "1680");
        commandService.submitTrade(key("pos-buy"), buy(2, 1500, 0, "2026-11-23T09:35:00"));

        Map<String, Object> page = assetQueryService.list(null, null, "ALL", "ACTIVE",
                "marketValue_desc", 1, 20);
        assertThat((Integer) page.get("total")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");
        assertThat(items).hasSize(1);
        Map<String, Object> item = items.get(0);
        assertThat(item.get("lastPrice")).isEqualTo("1680.000000");
        assertThat(item.get("quantity")).isEqualTo("2.000000");
        // 浮盈 = (1680 - 1500) * 2
        assertThat(item.get("floatingPnlCny")).isEqualTo("360.00");

        // WATCH 筛选排除持仓资产
        Map<String, Object> watch = assetQueryService.list(null, null, "WATCH", "ACTIVE",
                "marketValue_desc", 1, 20);
        assertThat((Integer) watch.get("total")).isZero();

        // 详情
        Map<String, Object> detail = assetQueryService.detail(ASSET_ID);
        assertThat(detail.get("id")).isEqualTo((Object) ASSET_ID);
        assertThat(detail.get("feedStatus")).isEqualTo("ACTIVE");
        assertThat(detail.get("stale")).isEqualTo(false);
        assertThat(detail.get("recentEntries")).isNotNull();

        // 越权 → 3002（其他用户上下文）
        TenantContext.set(OTHER_USER_ID);
        assertThatThrownBy(() -> assetQueryService.detail(ASSET_ID))
                .isInstanceOfSatisfying(BizException.class,
                        error -> assertThat(error.bizCode()).isEqualTo(BizCode.NOT_FOUND));
    }

    @Test
    void relatedListOnlyContainsHeldOrTradedAssets() {
        seedBoundaryAsset(WATCH_ASSET_ID, "SSE", "STOCK", "600000.SH", "零持仓未交易", "CNY");
        seedPrice(LocalDateTime.now().minusHours(1).withNano(0).toString(), "42");
        commandService.submitTrade(key("related-buy"), buy(100, 41.12, 0, "2026-11-30T14:10:00"));
        commandService.submitTrade(key("related-sell"), sell(100, 42.50, 0, "2026-11-30T14:50:00"));

        Map<String, Object> page = assetQueryService.list(null, null, "RELATED", "ACTIVE",
                "marketValue_desc", 1, 20);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");

        assertThat(page.get("total")).isEqualTo(1);
        assertThat(items).extracting(item -> item.get("id")).containsExactly(ASSET_ID);
    }

    @Test
    void holdingListExcludesZeroQuantityAndSortsByMarketValueDescending() {
        seedBoundaryAsset(WATCH_ASSET_ID, "SSE", "STOCK", "600000.SH", "零持仓测试", "CNY");
        seedPrice(LocalDateTime.now().minusHours(1).withNano(0).toString(), "42");
        commandService.submitTrade(key("holding-sort"), buy(100, 41.12, 0, "2026-11-30T14:10:00"));

        Map<String, Object> page = assetQueryService.list(null, null, "HOLDING", "ACTIVE",
                "marketValue_desc", 1, 20);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");

        assertThat(page.get("total")).isEqualTo(1);
        assertThat(items).extracting(item -> item.get("id")).containsExactly(ASSET_ID);
        assertThat(items.get(0).get("marketValueCny")).isEqualTo("4200.00");
    }
}








