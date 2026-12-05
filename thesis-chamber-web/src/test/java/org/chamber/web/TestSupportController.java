package org.chamber.web;

import java.util.Map;
import java.time.LocalDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.infra.market.provider.CnStockHttpProvider;

/** 仅测试进程可用的支撑入口；生产 jar 不打包，且 application-test 仅放行 /test/**。 */
@RestController
@RequestMapping("/test")
public class TestSupportController {
    private final JdbcTemplate jdbcTemplate;

    public TestSupportController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record UiFixtureRequest(Long userId, Integer assetCount) {}

    @PostMapping("/fx-rate")
    public Map<String, Object> setFxRate() {
        jdbcTemplate.update("""
            MERGE INTO mkt_fx_rate
            (base_ccy, quote_ccy, rate_date, rate, is_carried, source, fetched_at, applied_at)
            KEY (base_ccy, quote_ccy, rate_date)
            VALUES (?, ?, CURRENT_DATE, 7.10, 0, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            """, "USDT", "CNY", "UI_ACCEPTANCE");
        return Map.of("configured", true);
    }

    /** 仅 H2 页面验收进程使用：生成足够跨页的字典与零仓位资产。 */
    @PostMapping("/ui-fixture")
    public Map<String, Object> seedUiFixture(@RequestBody UiFixtureRequest request) {
        if (request.userId() == null || request.assetCount() == null
                || request.assetCount() < 1 || request.assetCount() > 60) {
            throw new IllegalArgumentException("userId 和 1～60 的 assetCount 必填");
        }
        Long users = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_user WHERE id = ? AND role = 'USER'", Long.class, request.userId());
        if (users == null || users != 1L) {
            throw new IllegalArgumentException("验收用户不存在");
        }
        LocalDateTime priceAt = LocalDateTime.now().minusMinutes(1);
        for (int index = 0; index < request.assetCount(); index++) {
            String symbol = String.format("601%03d.SH", index);
            Long instruments = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM mkt_instrument WHERE market_code = 'SSE' AND symbol = ?",
                    Long.class, symbol);
            if (instruments == 0L) {
                jdbcTemplate.update("""
                        INSERT INTO mkt_instrument
                        (asset_type, market_code, display_type, symbol, name, currency, unit,
                         market, provider, state, enabled, sort_no)
                        VALUES ('STOCK', 'SSE', 'STOCK', ?, ?, 'CNY', '股', '上交所',
                                'CnStockHttpProvider', 'AVAILABLE', 1, ?)
                        """, symbol, "验收标的 " + index, 100 + index);
            }
            Long assets = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ast_asset WHERE user_id = ? AND market_code = 'SSE' AND symbol = ?",
                    Long.class, request.userId(), symbol);
            if (assets == 0L) {
                jdbcTemplate.update("""
                        INSERT INTO ast_asset
                        (user_id, class_code, market_code, type, symbol, name, currency, quantity,
                         avg_cost, cost_basis, realized_pnl, status, feed_status)
                        VALUES (?, 'STOCK', 'SSE', 'STOCK', ?, ?, 'CNY', 0, 0, 0, 0, 'ACTIVE', 'ACTIVE')
                        """, request.userId(), symbol, "验收标的 " + index);
            }
            jdbcTemplate.update("""
                    INSERT INTO mkt_price_snapshot
                    (market_code, symbol, currency, price, captured_at, source, stale, provider)
                    VALUES ('SSE', ?, 'CNY', 100, ?, 'UI_ACCEPTANCE', 0, 'UI_ACCEPTANCE')
                    """, symbol, priceAt);
        }
        return Map.of("assetCount", request.assetCount());
    }
}
