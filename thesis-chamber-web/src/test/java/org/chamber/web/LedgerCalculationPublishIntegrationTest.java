package org.chamber.web;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.app.ledger.FinancialDayService;
import org.chamber.app.ledger.LedgerCalculationService;
import org.chamber.app.ledger.LedgerPublishService;
import org.chamber.dao.ledger.AstLedgerBatchMapper;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.dao.market.MktPriceSnapshot;
import org.chamber.dao.market.MktPriceSnapshotMapper;
import org.chamber.app.market.PriceService;
import org.chamber.app.valuation.ValuationSnapshotService;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;
import org.chamber.infra.market.StaticMarketDataProvider;

@SpringBootTest
@ActiveProfiles("test")
class LedgerCalculationPublishIntegrationTest {
    private static final long USER_ID = 987_654_001L;
    private static final long OTHER_USER_ID = 987_654_002L;
    private static final long ACCOUNT_ID = 987_654_101L;
    private static final long ASSET_ID = 987_654_201L;

    @Autowired private LedgerCalculationService calculator;
    @Autowired private LedgerPublishService publishService;
    @Autowired private FinancialDayService financialDayService;
    @Autowired private PriceService priceService;
    @Autowired private ValuationSnapshotService valuationService;
    @Autowired private AstLedgerBatchMapper batchMapper;
    @Autowired private MktPriceSnapshotMapper priceMapper;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        clean();
        jdbc.update("""
            INSERT INTO sys_user (id, username, password_hash, role, status)
            VALUES (?, ?, '$2a$10$abcdefghijklmnopqrstuv', 'USER', 'ACTIVE')
            """, USER_ID, "ledger-" + USER_ID);
        jdbc.update("""
            INSERT INTO sys_user (id, username, password_hash, role, status)
            VALUES (?, ?, '$2a$10$abcdefghijklmnopqrstuv', 'USER', 'ACTIVE')
            """, OTHER_USER_ID, "ledger-" + OTHER_USER_ID);
        jdbc.update("""
            INSERT INTO ast_cash_account
            (id, user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status)
            VALUES (?, ?, 'CNY', '主账户', 5000, 5000, '2026-11-20T09:00:00', 0, 'ACTIVE')
            """, ACCOUNT_ID, USER_ID);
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
        jdbc.update("DELETE FROM ast_trade WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_cash_flow WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_ledger_batch WHERE user_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM ast_asset WHERE id = ?", ASSET_ID);
        jdbc.update("DELETE FROM ast_cash_account WHERE id = ?", ACCOUNT_ID);
        jdbc.update("DELETE FROM sys_user WHERE id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM mkt_price_snapshot WHERE market_code = 'SSE' AND symbol = '600519.SH'");
        jdbc.update("DELETE FROM mkt_kline WHERE market_code = 'SSE' AND symbol = '600519.SH'");
    }

    @Test
    void cashAndPositionRulesUseCapitalizedBuyFeeAndCleanUpTail() {
        var openedAt = LocalDateTime.parse("2026-11-20T09:00:00");
        var opening = new LedgerCalculationService.LedgerEvent("OPENING", 1L, openedAt, "OPEN",
                null, ACCOUNT_ID, BigDecimal.valueOf(5000), null, null, null, null, 0);
        var buy1 = trade(2L, 1, "2026-11-23T09:35:00", "BUY", 100, 10, 0);
        var buy2 = trade(3L, 2, "2026-11-23T10:35:00", "BUY", 100, 12, 10);
        var sell = trade(4L, 3, "2026-11-23T13:35:00", "SELL", 200, 12, 0);
        var result = calculator.replay(List.of(sell, buy2, buy1, opening),
                Map.of(ACCOUNT_ID, BigDecimal.valueOf(5000)), Map.of(ACCOUNT_ID, openedAt), Map.of());
        var cash = result.cash().get(ACCOUNT_ID).balance;
        var asset = result.assets().get(ASSET_ID);
        assertThat(cash.compareTo(new BigDecimal("5190"))).isZero();
        assertThat(asset.quantity.compareTo(BigDecimal.ZERO)).isZero();
        assertThat(asset.costBasis.compareTo(BigDecimal.ZERO)).isZero();
        assertThat(asset.realizedPnl.compareTo(new BigDecimal("190"))).isZero();
    }

    private LedgerCalculationService.LedgerEvent trade(Long id, long sequence, String at, String action, double qty, double price, double fee) {
        return new LedgerCalculationService.LedgerEvent("TRADE", id, LocalDateTime.parse(at), action,
                ASSET_ID, ACCOUNT_ID, BigDecimal.valueOf(qty), BigDecimal.valueOf(price), BigDecimal.valueOf(fee),
                null, null, sequence);
    }

    @Test
    void replayReturnsFirstConflictWhenWithdrawalMakesBalanceNegative() {
        var openedAt = LocalDateTime.parse("2026-11-20T09:00:00");
        List<LedgerCalculationService.LedgerEvent> events = List.of(
                new LedgerCalculationService.LedgerEvent("OPENING", 1L, openedAt, "OPEN", null,
                        ACCOUNT_ID, BigDecimal.valueOf(80), null, null, null, null, 0),
                new LedgerCalculationService.LedgerEvent("CASH_FLOW", 2L, LocalDateTime.parse("2026-11-23T10:00:00"),
                        "DEPOSIT", null, ACCOUNT_ID, BigDecimal.valueOf(80), null, null, null, null, 1),
                new LedgerCalculationService.LedgerEvent("CASH_FLOW", 3L, LocalDateTime.parse("2026-11-23T11:00:00"),
                        "WITHDRAW", null, ACCOUNT_ID, BigDecimal.valueOf(100), null, null, null, null, 2),
                new LedgerCalculationService.LedgerEvent("CASH_FLOW", 4L, LocalDateTime.parse("2026-11-23T12:00:00"),
                        "WITHDRAW", null, ACCOUNT_ID, BigDecimal.valueOf(80), null, null, null, null, 3));
        assertThatThrownBy(() -> calculator.replay(events,
                Map.of(ACCOUNT_ID, BigDecimal.valueOf(80)), Map.of(ACCOUNT_ID, openedAt), Map.of()))
                .isInstanceOfSatisfying(LedgerCalculationService.LedgerValidationException.class,
                        error -> assertThat(error.conflict().id()).isEqualTo(4L));
    }

    @Test
    void settlementRulesCoverNormalMarketOvernightMarketAndCrypto() {
        var saturday = LocalDateTime.parse("2026-11-28T10:00:00");
        var sse = financialDayService.latestSettlement("SSE", "STOCK", saturday).orElseThrow();
        assertThat(sse.capturedAt()).isEqualTo(LocalDateTime.parse("2026-11-27T15:00:00"));
        assertThat(sse.businessDate()).isEqualTo(java.time.LocalDate.parse("2026-11-27"));
        assertThat(financialDayService.settlementAtOrAfter("SSE", "STOCK", saturday).orElseThrow().capturedAt())
                .isEqualTo(LocalDateTime.parse("2026-11-30T15:00:00"));

        var overnight = financialDayService.latestSettlement("SGE", "GOLD", LocalDateTime.parse("2026-11-28T03:00:00")).orElseThrow();
        assertThat(overnight.capturedAt()).isEqualTo(LocalDateTime.parse("2026-11-28T02:30:00"));
        assertThat(overnight.businessDate()).isEqualTo(java.time.LocalDate.parse("2026-11-27"));

        var crypto = financialDayService.settlementAtOrAfter("BINANCE", "CRYPTO", saturday).orElseThrow();
        assertThat(crypto.capturedAt()).isEqualTo(LocalDateTime.parse("2026-11-29T00:00:00"));
        assertThat(crypto.businessDate()).isEqualTo(java.time.LocalDate.parse("2026-11-28"));
    }

    @Test
    void priceServiceReusesEffectiveQuoteAndReportsMissingStoredQuote() {
        var at = LocalDateTime.parse("2026-11-27T10:00:00");
        priceMapper.insert(snapshot(at.minusHours(1), "11"));
        var reused = priceService.resolve("SSE", "STOCK", "600519.SH", "CNY", at, false);
        assertThat(reused.price()).isEqualByComparingTo("11");
        assertThat(reused.reused()).isTrue();

        assertThat(priceService.resolve("SSE", "STOCK", "600519.SH", "CNY", at, true).price())
                .isEqualByComparingTo("11");

        assertThatThrownBy(() -> priceService.resolve("NO_MARKET", "STOCK", "NO_SYMBOL", "CNY", at, false))
                .isInstanceOfSatisfying(BizException.class, error -> {
                    assertThat(error.bizCode()).isEqualTo(BizCode.MARKET_DATA_INCOMPLETE);
                    assertThat(error.data()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                            .containsKey("missing");
                });
    }

    @Test
    void historicalValuationUsesSavedHourlyKlineWithoutFetchingProvider() {
        LocalDateTime at = LocalDateTime.parse("2026-11-23T10:00:00");
        jdbc.update("""
                INSERT INTO mkt_kline (market_code, asset_type, symbol, interval_code, bucket_start,
                                       open, high, low, close, currency, source, closed)
                VALUES ('SSE', 'STOCK', '600519.SH', '1H', ?, 12, 12, 12, 12, 'CNY', 'TEST', 1)
                """, at);
        AstAsset asset = new AstAsset();
        asset.setMarketCode("SSE");
        asset.setClassCode("STOCK");
        asset.setSymbol("600519.SH");
        asset.setCurrency("CNY");
        assertThat(valuationService.resolveStored(asset, at).price()).isEqualByComparingTo("12");
    }

    private MktPriceSnapshot snapshot(LocalDateTime capturedAt, String price) {
        MktPriceSnapshot row = new MktPriceSnapshot();
        row.setMarketCode("SSE");
        row.setSymbol("600519.SH");
        row.setCurrency("CNY");
        row.setPrice(new BigDecimal(price));
        row.setCapturedAt(capturedAt);
        row.setSource("TEST");
        row.setStale(0);
        row.setProvider("StaticMarketDataProvider");
        return row;
    }

    @Test
    void precheckValidatesThenPublishesAtomicallyAndReplaysIdempotentResult() {
        jdbc.update("""
                INSERT INTO mkt_kline (market_code, asset_type, symbol, interval_code, bucket_start,
                                       open, high, low, close, currency, source, closed)
                VALUES ('SSE', 'STOCK', '600519.SH', '1H', '2026-11-23 10:00:00',
                        10, 10, 10, 10, 'CNY', 'TEST', 1)
                """);
        var command = new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "BUY",
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO,
                LocalDateTime.parse("2026-11-23T09:35:00"), null);
        var request = new LedgerPublishService.LedgerWriteRequest("TRADE", "publish-buy-1", command,
                null, null, null, null, null, null, null);

        var precheck = publishService.precheck(request);
        assertThat(precheck.valid()).isTrue();
        assertThat(precheck.conflicts()).isEmpty();

        AstLedgerBatch first = publishService.publish(request);
        assertThat(first.getState()).isEqualTo("PUBLISHED");
        AstLedgerBatch replayed = publishService.publish(request);
        assertThat(replayed.getId()).isEqualTo(first.getId());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ast_trade WHERE user_id = ?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?", BigDecimal.class, ASSET_ID))
                .isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?", BigDecimal.class, ACCOUNT_ID))
                .isEqualByComparingTo("4900");
        assertThat(jdbc.queryForObject("SELECT ledger_version - 0 FROM sys_user WHERE id = ?", Long.class, USER_ID))
                .isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM val_valuation_snapshot WHERE user_id = ?",
                Integer.class, USER_ID)).isGreaterThan(1);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM val_valuation_snapshot
                WHERE user_id = ? AND is_current = 1 AND captured_at = '2026-11-23 10:00:00'
                """, Integer.class, USER_ID)).isEqualTo(1);

        var oversell = new LedgerPublishService.LedgerWriteRequest("TRADE", "publish-oversell",
                new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "SELL", BigDecimal.valueOf(11),
                        BigDecimal.TEN, BigDecimal.ZERO, LocalDateTime.parse("2026-11-23T10:35:00"), null),
                null, null, null, null, null, null, null);
        assertThat(publishService.precheck(oversell).valid()).isFalse();

        assertThatThrownBy(() -> publishService.publish(new LedgerPublishService.LedgerWriteRequest("TRADE",
                "publish-buy-1", new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "BUY", BigDecimal.TEN,
                        BigDecimal.valueOf(11), BigDecimal.ZERO, LocalDateTime.parse("2026-11-23T09:35:00"), null),
                null, null, null, null, null, null, null)))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.bizCode()).isEqualTo(BizCode.IDEMPOTENCY_CONFLICT));
    }

    @Test
    void secondPublishReconcilesAssetAndAttributionPaths() {
        publishService.publish(new LedgerPublishService.LedgerWriteRequest("TRADE", "reconcile-1",
                new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "BUY", BigDecimal.TEN,
                        BigDecimal.TEN, BigDecimal.ZERO, LocalDateTime.parse("2026-11-23T09:35:00"), null),
                null, null, null, null, null, null, null));
        AstLedgerBatch second = publishService.publish(new LedgerPublishService.LedgerWriteRequest("TRADE", "reconcile-2",
                new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "BUY", BigDecimal.TEN,
                        BigDecimal.TEN, BigDecimal.ZERO, LocalDateTime.parse("2026-11-23T10:35:00"), null),
                null, null, null, null, null, null, null));
        Integer logs = jdbc.queryForObject("SELECT COUNT(*) FROM val_reconciliation_log WHERE user_id = ?",
                Integer.class, USER_ID);
        Integer failures = jdbc.queryForObject("""
            SELECT COUNT(*) FROM val_reconciliation_log WHERE user_id = ? AND ABS(diff) > 0.000000000001
            """, Integer.class, USER_ID);
        assertThat(logs).isGreaterThanOrEqualTo(1);
        assertThat(failures).isZero();
        assertThat(second.getState()).isEqualTo("PUBLISHED");
    }

    @Test
    void concurrentWithdrawalsPublishOnlyOneSuccessfulLedgerVersion() throws Exception {
        jdbc.update("UPDATE ast_cash_account SET opening_balance = 100, balance = 100 WHERE id = ?", ACCOUNT_ID);
        var threads = java.util.concurrent.Executors.newFixedThreadPool(2);
        var futures = new java.util.ArrayList<java.util.concurrent.Future<AstLedgerBatch>>();
        for (int i = 0; i < 2; i++) {
            final String key = "concurrent-buy-" + i;
            futures.add(threads.submit(() -> {
                TenantContext.set(USER_ID);
                try {
                    return publishService.publish(new LedgerPublishService.LedgerWriteRequest("TRADE", key,
                            new LedgerPublishService.TradeCommand(ASSET_ID, ACCOUNT_ID, "BUY", BigDecimal.ONE,
                                    BigDecimal.valueOf(100), BigDecimal.ZERO,
                                    LocalDateTime.parse("2026-11-23T09:35:00"), null), null, null, null, null, null, null, null));
                } finally {
                    TenantContext.clear();
                }
            }));
        }
        int success = 0;
        int insufficient = 0;
        for (var future : futures) {
            try {
                assertThat(future.get().getState()).isEqualTo("PUBLISHED");
                success++;
            } catch (java.util.concurrent.ExecutionException error) {
                if (error.getCause() instanceof BizException biz && biz.bizCode() == BizCode.CASH_INSUFFICIENT) {
                    insufficient++;
                } else {
                    throw error;
                }
            }
        }
        threads.shutdownNow();
        assertThat(success).isEqualTo(1);
        assertThat(insufficient).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ast_trade WHERE user_id = ?", Integer.class, USER_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?", BigDecimal.class, ACCOUNT_ID))
                .isEqualByComparingTo("0");
    }
    @Test
    void batchResultIsTenantScopedAndLeaseCannotBeStolenBeforeExpiry() {
        byte[] key = "lease-key".getBytes();
        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(USER_ID);
        batch.setOperation("TRADE");
        batch.setIdempotencyKey(key);
        batch.setRequestHash("hash");
        batch.setRequestBody("{}");
        batch.setState("PENDING");
        batch.setAttemptNo(0);
        batchMapper.insert(batch);

        TenantContext.set(OTHER_USER_ID);
        assertThatThrownBy(() -> publishService.getBatch(batch.getId()))
                .isInstanceOfSatisfying(BizException.class, error ->
                        assertThat(error.bizCode()).isEqualTo(BizCode.NOT_FOUND));
        TenantContext.set(USER_ID);
        assertThat(publishService.getBatch(batch.getId()).getId()).isEqualTo(batch.getId());

        var now = LocalDateTime.now();
        String token = publishService.claimNext(now);
        assertThat(token).isNotBlank();
        assertThat(publishService.claimNext(now)).isNull();
        assertThat(publishService.finishBatch(batch.getId(), token, true, 9L, "{\"ok\":true}")).isTrue();
        assertThat(publishService.getBatch(batch.getId()).getState()).isEqualTo("PUBLISHED");
    }

    @Test
    void migrationUniqueGuardsProtectReverseAndIdempotency() {
        assertThatNoException().isThrownBy(() -> jdbc.update("""
            INSERT INTO ast_ledger_batch
            (id, user_id, operation, idempotency_key, request_hash, request_body, state)
            VALUES (?, ?, 'TRADE', ?, 'hash', '{}', 'PENDING')
            """, 987_654_301L, USER_ID, key("uk")));
        assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO ast_ledger_batch
            (id, user_id, operation, idempotency_key, request_hash, request_body, state)
            VALUES (?, ?, 'TRADE', ?, 'hash2', '{}', 'PENDING')
            """, 987_654_302L, USER_ID, key("uk")))
                .isInstanceOf(DuplicateKeyException.class);
        jdbc.update("DELETE FROM ast_ledger_batch WHERE id = ?", 987_654_301L);
    }

    private byte[] key(String value) {
        return value.getBytes();
    }
}







