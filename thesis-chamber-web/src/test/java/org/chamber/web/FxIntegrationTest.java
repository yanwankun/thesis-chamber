package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstCashAccountMapper;
import org.chamber.app.fx.FxQueryService;
import org.chamber.app.fx.FxRateService;
import org.chamber.app.fx.FxRateSyncService;
import org.chamber.app.fx.FxRateWriter;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxRateMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.infra.fx.FxHttpProvider;

/** 028～033 验收：唯一性、回退、冻结、沿用同步、账户计数和历史曲线。 */
@ActiveProfiles("test")
@SpringBootTest
class FxIntegrationTest {
    private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 27);
    private static final LocalDate SATURDAY = LocalDate.of(2026, 11, 28);
    private static final long USER_ID = 990_201L;

    @Autowired FxRateService rateService;
    @Autowired FxRateWriter rateWriter;
    @Autowired FxRateSyncService syncService;
    @Autowired FxQueryService queryService;
    @Autowired MktFxRateMapper rateMapper;
    @Autowired MktFxCurrencyMapper currencyMapper;
    @Autowired AstCashAccountMapper accountMapper;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM mkt_fx_rate");
        jdbc.update("DELETE FROM ast_cash_account WHERE user_id = ?", USER_ID);
        TenantContext.set(USER_ID);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM mkt_fx_rate");
        jdbc.update("DELETE FROM ast_cash_account WHERE user_id = ?", USER_ID);
        TenantContext.clear();
    }

    private MktFxRate insertRate(LocalDate date, String rate, boolean carried, LocalDate carriedFrom,
                                 LocalDateTime appliedAt) {
        MktFxRate row = new MktFxRate();
        row.setBaseCcy("USDT");
        row.setQuoteCcy("CNY");
        row.setRateDate(date);
        row.setRate(new BigDecimal(rate));
        row.setIsCarried(carried ? 1 : 0);
        row.setCarriedFrom(carriedFrom);
        row.setSource(carried ? "CARRIED" : "FxHttpProvider");
        row.setFetchedAt(LocalDateTime.of(2026, 11, 27, 0, 20));
        row.setAppliedAt(appliedAt);
        rateMapper.insert(row);
        return row;
    }

    @Test
    void resolveUsesPreviousRealRateAndRejectsFutureOnly() {
        insertRate(FRIDAY, "7.10000000", false, null, null);
        var resolved = rateService.resolve("USDT", SATURDAY);
        assertThat(resolved.rate()).isEqualByComparingTo("7.10000000");
        assertThat(resolved.mode()).isEqualTo("FALLBACK");
        assertThat(resolved.sourceDate()).isEqualTo(FRIDAY);

        jdbc.update("DELETE FROM mkt_fx_rate");
        insertRate(SATURDAY.plusDays(1), "7.20000000", false, null, null);
        assertThatThrownBy(() -> rateService.resolve("USDT", FRIDAY))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.FX_MISSING));
    }

    @Test
    void cnyAndUnknownCurrencyAreUnsupported() {
        assertThatThrownBy(() -> rateService.resolve("CNY", FRIDAY))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.CURRENCY_UNSUPPORTED));
        assertThatThrownBy(() -> rateService.resolve("XXX", FRIDAY))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.CURRENCY_UNSUPPORTED));
    }

    @Test
    void appliedDateIsFrozenAndRerunDoesNotInsertAnotherRow() {
        MktFxRate row = insertRate(FRIDAY, "7.10000000", false, null, LocalDateTime.now());
        rateWriter.markApplied(row, LocalDateTime.now());
        var result = rateWriter.upsert("USDT", FRIDAY, new BigDecimal("9.999"), false, null,
                "FxHttpProvider", LocalDateTime.now());
        assertThat(result.inserted()).isFalse();
        assertThat(result.retained()).isTrue();
        assertThat(result.row().getRate()).isEqualByComparingTo("7.10000000");
        assertThat(result.row().getAppliedAt()).isNotNull();
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mkt_fx_rate WHERE base_ccy='USDT' AND rate_date=?", Integer.class, FRIDAY);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void missingWeekendRateBecomesCarriedRowAndIsIdempotent() {
        insertRate(FRIDAY, "7.10000000", false, null, null);
        syncService.syncCurrency(usdt(), SATURDAY);
        MktFxRate row = rateMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MktFxRate>()
                .eq("base_ccy", "USDT").eq("rate_date", SATURDAY));
        assertThat(row).isNotNull();
        assertThat(row.carried()).isTrue();
        assertThat(row.getCarriedFrom()).isEqualTo(FRIDAY);
        assertThat(row.getRate()).isEqualByComparingTo("7.10000000");
        syncService.syncCurrency(usdt(), SATURDAY);
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM mkt_fx_rate WHERE base_ccy='USDT' AND rate_date=?", Integer.class, SATURDAY);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void currencyListContainsEnabledCnyAndCountsAccounts() {
        insertRate(FRIDAY, "7.10000000", false, null, null);
        insertAccount("CNY", "招商银行");
        insertAccount("CNY", "建设银行");
        insertAccount("USD", "美元现金");
        var response = queryService.currencies(USER_ID, SATURDAY);
        assertThat(response.baseCurrency().code()).isEqualTo("CNY");
        assertThat(response.currencies()).extracting(c -> c.code()).contains("CNY", "USDT", "USD", "HKD", "JPY");
        var cny = response.currencies().stream().filter(c -> "CNY".equals(c.code())).findFirst().orElseThrow();
        assertThat(cny.accountCount()).isEqualTo(2);
        assertThat(cny.isBase()).isTrue();
        assertThat(cny.latestRate()).isNull();
        var usdt = response.currencies().stream().filter(c -> "USDT".equals(c.code())).findFirst().orElseThrow();
        assertThat(usdt.accountCount()).isZero();
        assertThat(usdt.latestRate()).isEqualTo("7.10000000");
        assertThat(usdt.rateDate()).isEqualTo("2026-11-27");
    }

    @Test
    void historyKeepsDisabledCurrencyAndReportsGap() {
        insertRate(FRIDAY.minusDays(1), "7.08000000", false, null, null);
        insertRate(FRIDAY, "7.10000000", false, null, null);
        jdbc.update("UPDATE mkt_fx_currency SET enabled = 0 WHERE currency = 'USDT'");
        var history = queryService.history("USDT", FRIDAY.minusDays(2), FRIDAY);
        assertThat(history.enabled()).isFalse();
        assertThat(history.items()).hasSize(2);
        assertThat(history.items().get(0).date()).isEqualTo("2026-11-26");
        assertThat(history.coverage().firstDate()).isEqualTo("2026-11-26");
        assertThat(history.coverage().lastDate()).isEqualTo("2026-11-27");
        assertThat(history.coverage().missingDays()).isEqualTo(1);
    }

    @Test
    void cnyCurveAndNonCnyQuoteAreRejected() {
        assertThatThrownBy(() -> queryService.history("CNY", FRIDAY, FRIDAY))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.CURRENCY_UNSUPPORTED));
        assertThatThrownBy(() -> queryService.history("USDT", FRIDAY, FRIDAY.plusYears(2)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.CURRENCY_UNSUPPORTED));
    }

    private org.chamber.dao.fx.MktFxCurrency usdt() {
        return currencyMapper.selectById("USDT");
    }

    private void insertAccount(String currency, String accountName) {
        AstCashAccount account = new AstCashAccount();
        account.setUserId(USER_ID);
        account.setCurrency(currency);
        account.setAccountName(accountName);
        account.setBalance(BigDecimal.ZERO);
        account.setOpeningBalance(BigDecimal.ZERO);
        account.setOpenedAt(LocalDateTime.of(2026, 11, 27, 9, 0));
        account.setAdjustment(BigDecimal.ZERO);
        account.setStatus("ACTIVE");
        accountMapper.insert(account);
    }
}







