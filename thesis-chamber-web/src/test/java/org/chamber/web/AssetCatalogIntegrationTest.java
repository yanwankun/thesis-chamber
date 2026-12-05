package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.chamber.app.asset.AssetService;
import org.chamber.app.market.PriceService;
import org.chamber.app.asset.CatalogService;
import org.chamber.app.asset.dto.CatalogOrderRequest;
import org.chamber.app.asset.dto.AssetCreateRequest;
import org.chamber.app.asset.dto.AssetResponse;
import org.chamber.app.asset.dto.AssetUpdateRequest;
import org.chamber.app.asset.dto.CatalogResponse;
import org.chamber.app.asset.dto.DictionaryViewResponse;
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
import org.chamber.infra.market.provider.CnStockHttpProvider;

/** 020/023～026 验收：身份、准入、软停用、目录三态和管理台字典。 */
@ActiveProfiles("test")
@SpringBootTest
class AssetCatalogIntegrationTest {
    private static final long USER_ID = 990_101L;

    @Autowired AssetService assetService;
    @Autowired CatalogService catalogService;
    @Autowired PriceService priceService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM ast_asset WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM usr_catalog_order_item WHERE user_id = ?", USER_ID);
        TenantContext.set(USER_ID);
    }

    private void insertAsset(String marketCode, String symbol) {
        jdbc.update(
                "INSERT INTO ast_asset (user_id, class_code, market_code, type, symbol, name, currency) VALUES (?, ?, ?, ?, ?, ?, ?)",
                USER_ID, "STOCK", marketCode, "STOCK", symbol, marketCode + " " + symbol, "CNY");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM ast_asset WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM usr_catalog_order_item WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM mkt_instrument WHERE note = ?", "用户录入时自动补充");
        TenantContext.clear();
    }

    @Test
    void createZeroHoldingAssetAndRejectPreviewMarket() {
        AssetResponse created = assetService.create(new AssetCreateRequest("SSE", "600519.SH", "贵州茅台", "CNY"));
        assertThat(created.id()).isNotNull();
        assertThat(created.quantity()).isEqualTo("0.000000");
        assertThat(created.marketCode()).isEqualTo("SSE");
        assertThat(created.status()).isEqualTo("ACTIVE");
        assertThat(created.feedStatus()).isEqualTo("ACTIVE");
        assertThat(created.klineBackfillScheduled()).isFalse();

        AssetResponse hk = assetService.create(new AssetCreateRequest("HKEX", "09927.HK", "赛力斯", "HKD"));
        assertThat(hk.marketCode()).isEqualTo("HKEX");
        assertThat(hk.currency()).isEqualTo("HKD");

        assertThatThrownBy(() -> assetService.create(new AssetCreateRequest("NYSE", "AAPL", "Apple", "USD")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.SYMBOL_INVALID));
        assertThatThrownBy(() -> assetService.create(new AssetCreateRequest(null, "600519", "缺后缀", "CNY")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.SYMBOL_INVALID));
    }

    @Test
    void createAssetRegistersMissingCatalogInstrument() {
        jdbc.update("DELETE FROM mkt_instrument WHERE market_code = ? AND symbol = ?", "SSE", "600999.SH");

        AssetResponse created = assetService.create(
                new AssetCreateRequest("SSE", "600999.SH", "目录外标的", "CNY"));

        Map<String, Object> catalog = jdbc.queryForMap(
                "SELECT asset_type, display_type, market, provider, state, enabled, note "
                        + "FROM mkt_instrument WHERE market_code = ? AND symbol = ?",
                "SSE", "600999.SH");
        assertThat(catalog)
                .containsEntry("ASSET_TYPE", "STOCK")
                .containsEntry("DISPLAY_TYPE", "STOCK")
                .containsEntry("MARKET", "上交所")
                .containsEntry("PROVIDER", "CnStockHttpProvider")
                .containsEntry("STATE", "AVAILABLE")
                .containsEntry("NOTE", "用户录入时自动补充");
        assertThat(((Number) catalog.get("ENABLED")).intValue()).isEqualTo(1);
        assertThat(created.id()).isNotNull();
    }

    @Test
    void storedMarketPatternsAcceptCanonicalSymbols() {
        Map<String, String> symbols = Map.of(
                "SSE", "601127.SH",
                "SZSE", "000001.SZ",
                "BSE", "920001.BJ");

        symbols.forEach((marketCode, symbol) -> {
            String pattern = jdbc.queryForObject(
                    "SELECT symbol_pattern FROM mkt_market WHERE market_code = ?",
                    String.class, marketCode);
            assertThat(symbol).matches(pattern);
        });
    }

    @Test
    void duplicateAssetReturnsExistingId() {
        var first = assetService.create(new AssetCreateRequest("SSE", "600519.SH", "贵州茅台", "CNY"));
        var request = new AssetCreateRequest("SSE", "600519.SH", "重复", "CNY");
        assertThatThrownBy(() -> assetService.create(request))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.bizCode()).isEqualTo(BizCode.ASSET_EXISTS);
                    assertThat(e.data()).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP)
                            .containsEntry("existingAssetId", first.id());
                });
    }

    @Test
    void updateFeedStatusRejectsSymbolAndDisableKeepsRow() {
        var created = assetService.create(new AssetCreateRequest("SSE", "600519.SH", "贵州茅台", "CNY"));
        var updated = assetService.update(created.id(), new AssetUpdateRequest(null, null, "茅台", null, "PAUSED", null));
        assertThat(updated.name()).isEqualTo("茅台");
        assertThat(updated.feedStatus()).isEqualTo("PAUSED");
        assertThatThrownBy(() -> assetService.update(created.id(),
                new AssetUpdateRequest(null, "000001.SZ", null, null, null, null)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.bizCode()).isEqualTo(BizCode.PARAM_INVALID));

        assetService.disable(created.id());
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM ast_asset WHERE id = ?", Integer.class, created.id());
        String status = jdbc.queryForObject("SELECT status FROM ast_asset WHERE id = ?", String.class, created.id());
        assertThat(count).isEqualTo(1);
        assertThat(status).isEqualTo("DISABLED");
    }

    @Test
    void catalogThreeStatesPageTotalIsStable() {
        var created = assetService.create(new AssetCreateRequest("SSE", "600519.SH", "贵州茅台", "CNY"));
        CatalogResponse page1 = catalogService.defaultView(USER_ID, null, null, "ALL", 1, 1);
        CatalogResponse page2 = catalogService.defaultView(USER_ID, null, null, "ALL", 2, 1);
        assertThat(page1.total()).isEqualTo(page2.total());
        assertThat(page1.counts().total()).isEqualTo(page1.total());
        assertThat(page1.items()).hasSize(1);
        CatalogResponse.CatalogItem createdItem = catalogService.defaultView(
                USER_ID, "茅台", "STOCK", "ALL", 1, 200).items().stream()
                .filter(item -> created.id().equals(item.assetId()))
                .findFirst()
                .orElseThrow();
        assertThat(createdItem.state()).isEqualTo("IN_USE");
        assertThat(createdItem.feedStatus()).isEqualTo("ACTIVE");
        assertThat(createdItem.quantity()).isEqualTo("0.000000");

        CatalogResponse typeFiltered = catalogService.defaultView(USER_ID, "茅台", "STOCK", "ALL", 1, 20);
        assertThat(typeFiltered.total()).isEqualTo(1);
        assertThat(typeFiltered.items()).allSatisfy(item -> assertThat(item.assetType()).isEqualTo("STOCK"));

        CatalogResponse pausedFiltered = catalogService.defaultView(USER_ID, null, null, "ALL", "PAUSED", 1, 20);
        assertThat(pausedFiltered.total()).isZero();
        assertThat(pausedFiltered.counts().inUse()).isEqualTo(page1.counts().inUse());

        CatalogResponse activeFiltered = catalogService.defaultView(USER_ID, null, null, "ALL", "ACTIVE", 1, 20);
        assertThat(activeFiltered.items()).anySatisfy(item -> {
            assertThat(item.assetId()).isEqualTo(created.id());
            assertThat(item.feedStatus()).isEqualTo("ACTIVE");
        });
    }

    @Test
    void catalogFiltersByCurrentTradingSessionBeforePagination() {
        CatalogResponse all = catalogService.defaultView(USER_ID, null, null, "ALL", 1, 200);
        CatalogResponse open = catalogService.defaultView(
                USER_ID, null, null, "ALL", null, "OPEN", 1, 200);
        CatalogResponse closed = catalogService.defaultView(
                USER_ID, null, null, "ALL", null, "CLOSED", 1, 200);

        long openRows = all.items().stream().filter(item -> Boolean.TRUE.equals(item.sessionOpen())).count();
        long closedRows = all.items().stream().filter(item -> Boolean.FALSE.equals(item.sessionOpen())).count();
        assertThat(open.total()).isEqualTo(openRows);
        assertThat(open.items()).allSatisfy(item -> assertThat(item.sessionOpen()).isTrue());
        assertThat(closed.total()).isEqualTo(closedRows);
        assertThat(closed.items()).allSatisfy(item -> assertThat(item.sessionOpen()).isFalse());
        assertThat(open.total() + closed.total()).isEqualTo(all.total());
        assertThat(all.items()).extracting(CatalogResponse.CatalogItem::sessionOpen)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        assertThatThrownBy(() -> catalogService.defaultView(
                USER_ID, null, null, "ALL", null, "INVALID", 1, 20))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.bizCode()).isEqualTo(BizCode.PARAM_INVALID));
    }

    @Test
    void catalogCustomOrderAppliesWithinSessionGroupBeforePagination() {
        CatalogResponse full = catalogService.defaultView(USER_ID, null, null, "ALL", 1, 200);
        assertThat(full.items()).isNotEmpty();

        CatalogResponse.CatalogItem moved = full.items().stream()
                .filter(item -> Boolean.TRUE.equals(item.sessionOpen()))
                .reduce((first, second) -> second)
                .orElseThrow(() -> new AssertionError("测试数据至少需要一个交易中的标的"));
        List<String> savedOrder = catalogService.saveOrder(USER_ID, new CatalogOrderRequest(List.of(
                new CatalogOrderRequest.Member(moved.marketCode(), moved.symbol()))));
        assertThat(savedOrder).containsExactly(moved.marketCode() + "/" + moved.symbol());

        CatalogResponse page = catalogService.defaultView(USER_ID, null, null, "ALL", 1, 1);
        assertThat(page.total()).isEqualTo(full.total());
        assertThat(page.orderKeys()).containsExactly(moved.marketCode() + "/" + moved.symbol());
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).marketCode()).isEqualTo(moved.marketCode());
        assertThat(page.items().get(0).symbol()).isEqualTo(moved.symbol());
        assertThat(page.items().get(0).assetId()).isEqualTo(moved.assetId());
    }
    @Test
    void catalogChangeRateUsesPreviousClosedDailyBar() {
        String marketCode = "SSE";
        String symbol = "600519.SH";
        jdbc.update("DELETE FROM mkt_kline WHERE market_code = ? AND symbol = ?", marketCode, symbol);
        LocalDateTime currentHour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS);
        LocalDateTime previousDay = LocalDate.now().minusDays(1).atStartOfDay();

        jdbc.update(
                "INSERT INTO mkt_kline (market_code, asset_type, symbol, interval_code, bucket_start, "
                        + "open, high, low, close, currency, source, closed) "
                        + "VALUES (?, 'STOCK', ?, '1D', ?, 190, 201, 189, 200, 'CNY', 'TEST', 1)",
                marketCode, symbol, previousDay);
        jdbc.update(
                "INSERT INTO mkt_kline (market_code, asset_type, symbol, interval_code, bucket_start, "
                        + "open, high, low, close, currency, source, closed) "
                        + "VALUES (?, 'STOCK', ?, '1H', ?, 218, 221, 217, 220, 'CNY', 'TEST', 1)",
                marketCode, symbol, currentHour);

        try {
            CatalogResponse response = catalogService.defaultView(USER_ID, symbol, null, "ALL", 1, 200);
            CatalogResponse.CatalogItem item = response.items().stream()
                    .filter(row -> marketCode.equals(row.marketCode()) && symbol.equals(row.symbol()))
                    .findFirst()
                    .orElseThrow();

            assertThat(item.lastPrice()).isEqualTo("220.00");
            assertThat(item.prevClose()).isEqualTo("200.00");
            assertThat(item.prevCloseAt()).isEqualTo(previousDay.toString());
            assertThat(item.priceChangeRate()).isEqualTo("10.00");
        } finally {
            jdbc.update("DELETE FROM mkt_kline WHERE market_code = ? AND symbol = ?", marketCode, symbol);
        }
    }

    @Test
    void closedMarketLivePriceUsesClosedHourlyBeyondReuseWindow() {
        String marketCode = "SSE";
        String symbol = "600199.SH";
        jdbc.update("DELETE FROM mkt_kline WHERE market_code = ? AND symbol = ?", marketCode, symbol);
        jdbc.update("DELETE FROM mkt_price_snapshot WHERE market_code = ? AND symbol = ?", marketCode, symbol);
        LocalDateTime staleHour = LocalDateTime.now().minusDays(3).truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        jdbc.update(
                "INSERT INTO mkt_kline (market_code, asset_type, symbol, interval_code, bucket_start, "
                        + "open, high, low, close, currency, source, closed) "
                        + "VALUES (?, 'STOCK', ?, '1H', ?, 10, 10, 10, 10.5, 'CNY', 'TEST', 1)",
                marketCode, symbol, staleHour);

        try {
            assertThatThrownBy(() -> priceService.resolve(marketCode, "STOCK", symbol, "CNY",
                    LocalDateTime.now(), false))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.bizCode()).isEqualTo(BizCode.MARKET_DATA_INCOMPLETE));

            var resolved = priceService.resolveLive(marketCode, "STOCK", symbol, "CNY",
                    LocalDateTime.now(), false);
            assertThat(resolved.price()).isEqualByComparingTo("10.5");
            assertThat(resolved.stale()).isTrue();
        } finally {
            jdbc.update("DELETE FROM mkt_kline WHERE market_code = ? AND symbol = ?", marketCode, symbol);
            jdbc.update("DELETE FROM mkt_price_snapshot WHERE market_code = ? AND symbol = ?", marketCode, symbol);
        }
    }

    @Test
    void dictionaryViewContainsRawAndResolvedSessionWithoutTenantData() {
        DictionaryViewResponse view = catalogService.dictionaryView();
        assertThat(view.types()).extracting(t -> t.code()).contains("STOCK", "GOLD", "CRYPTO");
        var stockMarket = view.types().stream().filter(t -> "STOCK".equals(t.code())).findFirst().orElseThrow()
                .markets().stream().filter(m -> "SSE".equals(m.marketCode())).findFirst().orElseThrow();
        assertThat(stockMarket.sessionConfig()).contains("\"intervals\"");
        assertThat(stockMarket.session()).contains("09:30");
        assertThat(stockMarket.sessionSource()).isEqualTo("MARKET");
    }
}
