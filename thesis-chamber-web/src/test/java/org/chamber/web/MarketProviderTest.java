package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.chamber.infra.market.InstrumentSearchRateLimiter;
import org.chamber.app.market.InstrumentSearchService;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;
import org.chamber.infra.market.StaticMarketDataProvider;
import org.chamber.domain.shared.context.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.chamber.infra.market.provider.CnStockHttpProvider;
import org.chamber.infra.market.provider.CryptoHttpProvider;
import org.chamber.infra.market.provider.GoldHttpProvider;

/** 022/027/073～075：Provider 能力、路由、固定检索样本和限流。 */
@ActiveProfiles("test")
@SpringBootTest
class MarketProviderTest {
    @Autowired MarketDataProviderRouter router;
    @Autowired StaticMarketDataProvider staticProvider;
    @Autowired InstrumentSearchRateLimiter rateLimiter;
    @Autowired InstrumentSearchService searchService;
    @Autowired JdbcTemplate jdbc;

    @Test
    void capabilitiesAndNamedRouteAreReplaceable() {
        assertThat(staticProvider.capabilities().quote()).isTrue();
        assertThat(staticProvider.capabilities().search()).isTrue();
        assertThat(staticProvider.capabilities().kline()).isTrue();
        assertThat(staticProvider.capabilities().orderBook()).isTrue();
        assertThat(MarketDataProvider.capabilityNames(staticProvider.capabilities()))
                .isEqualTo(Set.of("QUOTE", "SEARCH", "KLINE", "ORDER_BOOK"));
        assertThat(router.route("CryptoHttpProvider")).isNotSameAs(staticProvider);
        assertThat(router.route("unknown-provider")).isSameAs(staticProvider);
    }

    @Test
    void searchReturnsIdentityOnlyFixedCandidates() {
        var result = staticProvider.searchInstruments("CRYPTO", "B", 10);
        assertThat(result).isNotEmpty();
        assertThat(result).allSatisfy(item -> {
            assertThat(item.marketCode()).isNotBlank();
            assertThat(item.symbol()).isNotBlank();
            assertThat(item.currency()).isNotBlank();
            assertThat(item.name()).isNotBlank();
        });
    }

    @Test
    void searchFindsEnabledInstrumentCatalogEntries() {
        String symbol = "601127.SH";
        jdbc.update("DELETE FROM mkt_instrument WHERE market_code = 'SSE' AND symbol = ?", symbol);
        jdbc.update("""
                INSERT INTO mkt_instrument
                (asset_type, market_code, display_type, symbol, name, currency, unit,
                 market, provider, state, enabled, sort_no)
                VALUES ('STOCK', 'SSE', 'STOCK', ?, '赛力斯', 'CNY', '股',
                        '上交所', 'CnStockHttpProvider', 'AVAILABLE', 1, 25)
                """, symbol);
        TenantContext.set(991_002L);
        try {
            var result = searchService.search(991_002L, "赛力斯", "STOCK", 20);
            assertThat(result.degraded()).isFalse();
            assertThat(result.candidates()).anySatisfy(item -> {
                assertThat(item.marketCode()).isEqualTo("SSE");
                assertThat(item.symbol()).isEqualTo(symbol);
                assertThat(item.name()).isEqualTo("赛力斯");
                assertThat(item.assetType()).isEqualTo("STOCK");
            });
        } finally {
            TenantContext.clear();
            jdbc.update("DELETE FROM mkt_instrument WHERE market_code = 'SSE' AND symbol = ?", symbol);
        }
    }

    @Test
    void localOnlySearchSkipsProviderExpansion() {
        long userId = 991_004L;
        jdbc.update("DELETE FROM mkt_instrument WHERE symbol = 'ETH'");
        jdbc.update("DELETE FROM ast_asset WHERE user_id = ?", userId);
        TenantContext.set(userId);
        try {
            var result = searchService.search(userId, "ETH", "CRYPTO", 20, true);
            assertThat(result.candidates()).isEmpty();
            assertThat(result.degraded()).isFalse();
        } finally {
            TenantContext.clear();
            jdbc.update("DELETE FROM ast_asset WHERE user_id = ?", userId);
        }
    }

    @Test
    void searchMarksExistingOwnedAssets() {
        long userId = 991_003L;
        String symbol = "601127.SH";
        jdbc.update("DELETE FROM ast_asset WHERE user_id = ?", userId);
        jdbc.update("""
                INSERT INTO ast_asset
                (user_id, class_code, market_code, type, symbol, name, currency, quantity,
                 avg_cost, cost_basis, realized_pnl, status, feed_status)
                VALUES (?, 'STOCK', 'SSE', 'STOCK', ?, '赛力斯', 'CNY', 800,
                        0, 0, 0, 'ACTIVE', 'ACTIVE')
                """, userId, symbol);
        TenantContext.set(userId);
        try {
            var result = searchService.search(userId, "赛力斯", "STOCK", 20);
            assertThat(result.candidates()).anySatisfy(item -> {
                assertThat(item.symbol()).isEqualTo(symbol);
                assertThat(item.assetId()).isNotNull();
            });
        } finally {
            TenantContext.clear();
            jdbc.update("DELETE FROM ast_asset WHERE user_id = ?", userId);
        }
    }

    @Test
    void searchRateLimitRejectsTwentyFirstRequestInSameMinute() {
        rateLimiter.reset();
        long userId = 991_001L;
        for (int i = 0; i < InstrumentSearchRateLimiter.LIMIT; i++) {
            assertThat(rateLimiter.tryAcquire(userId)).isTrue();
        }
        assertThat(rateLimiter.tryAcquire(userId)).isFalse();
        assertThat(rateLimiter.tryAcquire(userId + 1)).isTrue();
    }

    @Test
    void builtinProvidersDeclareContractCapabilities() {
        var cn = router.route("CnStockHttpProvider");
        var crypto = router.route("CryptoHttpProvider");
        var gold = router.route("GoldHttpProvider");
        assertThat(cn.capabilities().kline()).isTrue();
        assertThat(crypto.capabilities().kline()).isTrue();
        assertThat(crypto.capabilities().orderBook()).isTrue();
        assertThat(gold.capabilities().orderBook()).isFalse();
        assertThat(gold.fetchOrderBook("SGE", "AU9999", 5)).isEmpty();
    }
}

