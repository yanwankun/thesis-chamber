package org.chamber.web.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.app.fx.FxRateSyncService;
import org.chamber.dao.system.SysSystemConfig;
import org.chamber.dao.system.SysSystemConfigMapper;
import org.chamber.app.valuation.HourlyValuationWorker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;
import org.chamber.infra.market.provider.CnStockHttpProvider;
import org.chamber.infra.market.provider.CryptoHttpProvider;
import org.chamber.app.market.AssetKlineBackfillRequested;
import org.chamber.app.market.KlineBackfillWorker;
import org.chamber.app.market.KlineStorageService;
import org.chamber.app.market.ProviderHealthService;

@ExtendWith(MockitoExtension.class)
class KlineBackfillWorkerTest {
    @Mock AstAssetMapper assetMapper;
    @Mock MktMarketMapper marketMapper;
    @Mock MarketDataProviderRouter router;
    @Mock KlineStorageService storage;
    @Mock ProviderHealthService healthService;
    @Mock SysSystemConfigMapper configMapper;
    @Mock JdbcTemplate jdbc;
    @Mock HourlyValuationWorker valuationWorker;
    @Mock FxRateSyncService fxRateSyncService;
    @Mock MarketDataProvider provider;

    private KlineBackfillWorker worker;

    @BeforeEach
    void setUp() {
        worker = new KlineBackfillWorker(assetMapper, marketMapper, router, storage, healthService,
                configMapper, jdbc, valuationWorker, fxRateSyncService, false, true);
    }

    @Test
    void initialBackfillRequestsFullHistoryFromEpoch() {
        MktMarket market = new MktMarket();
        market.setMarketCode("SSE");
        market.setState("ACTIVE");
        market.setEnabled(1);
        market.setProvider("CnStockHttpProvider");
        when(marketMapper.selectById("SSE")).thenReturn(market);
        when(router.route("CnStockHttpProvider")).thenReturn(provider);
        when(provider.capabilities()).thenReturn(
                MarketDataProvider.capabilitiesOf(true, false, true, false));

        Instant recent = Instant.now().minus(Duration.ofDays(100));
        Instant olderThanOneYear = Instant.now().minus(Duration.ofDays(400));
        when(provider.fetchKline(eq("SSE"), eq("601127.SH"), eq("1D"), any(), any()))
                .thenReturn(List.of(
                        bar("1D", olderThanOneYear),
                        bar("1D", recent)));
        when(provider.fetchKline(eq("SSE"), eq("601127.SH"), eq("1H"), any(), any()))
                .thenReturn(List.of());
        when(provider.fetchKline(eq("SSE"), eq("601127.SH"), eq("5M"), any(), any()))
                .thenReturn(List.of());
        when(provider.fetchKline(eq("SSE"), eq("601127.SH"), eq("4H"), any(), any()))
                .thenReturn(List.of());
        when(storage.deriveSessionFourHourIntervals(eq("SSE"), eq("STOCK"), eq("601127.SH"), eq("CNY"),
                any(LocalDateTime.class), any(LocalDateTime.class), anyString())).thenReturn(0);
        when(storage.writeBatch(eq("SSE"), eq("STOCK"), eq("601127.SH"), eq("CNY"),
                anyList(), anyString()))
                .thenAnswer(invocation -> ((List<?>) invocation.getArgument(4)).size());

        boolean result = worker.backfillFullHistory(
                new AssetKlineBackfillRequested(1L, "SSE", "STOCK", "601127.SH", "CNY"),
                "test");

        assertThat(result).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.List<MarketDataProvider.KlineBar>> barsCaptor =
                ArgumentCaptor.forClass(java.util.List.class);
        verify(storage, times(4)).writeBatch(eq("SSE"), eq("STOCK"), eq("601127.SH"), eq("CNY"),
                barsCaptor.capture(), anyString());
        assertThat(barsCaptor.getAllValues().get(0))
                .extracting(MarketDataProvider.KlineBar::bucketStart)
                .containsExactly(olderThanOneYear, recent);

        ArgumentCaptor<Instant> fromCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> toCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(provider).fetchKline(eq("SSE"), eq("601127.SH"), eq("1D"),
                fromCaptor.capture(), toCaptor.capture());
        assertThat(fromCaptor.getValue()).isEqualTo(Instant.EPOCH);
        assertThat(toCaptor.getValue()).isAfter(fromCaptor.getValue());
    }

    @Test
    void emptyDailyKlineResponseDoesNotMarkFullHistoryComplete() {
        MktMarket market = new MktMarket();
        market.setMarketCode("SSE");
        market.setState("ACTIVE");
        market.setEnabled(1);
        market.setProvider("CnStockHttpProvider");
        when(marketMapper.selectById("SSE")).thenReturn(market);
        when(router.route("CnStockHttpProvider")).thenReturn(provider);
        when(provider.capabilities()).thenReturn(
                MarketDataProvider.capabilitiesOf(true, false, true, false));
        when(provider.fetchKline(eq("SSE"), eq("600104.SH"), eq("1D"), any(), any()))
                .thenReturn(List.of());

        worker.onAssetKlineBackfillRequested(
                new AssetKlineBackfillRequested(5L, "SSE", "STOCK", "600104.SH", "CNY"));

        verify(configMapper, never()).insert(any(SysSystemConfig.class));
    }


    @Test
    void incrementalSyncSkipsDailyDerivationForUtcMarkets() {
        KlineBackfillWorker enabledWorker = new KlineBackfillWorker(assetMapper, marketMapper, router,
                storage, healthService, configMapper, jdbc, valuationWorker, fxRateSyncService, true, true);
        MktMarket binance = new MktMarket();
        binance.setMarketCode("BINANCE");
        binance.setState("ACTIVE");
        binance.setEnabled(1);
        binance.setProvider("CryptoHttpProvider");
        binance.setTimezone("UTC");
        when(marketMapper.selectById("BINANCE")).thenReturn(binance);
        when(router.route("CryptoHttpProvider")).thenReturn(provider);
        when(provider.capabilities()).thenReturn(
                MarketDataProvider.capabilitiesOf(true, false, true, false));
        when(jdbc.queryForList(anyString())).thenReturn(java.util.List.of(java.util.Map.of(
                "id", 1L, "market_code", "BINANCE", "type", "CRYPTO",
                "symbol", "ETH", "currency", "USDT", "feed_status", "ACTIVE")));
        when(provider.fetchKline(eq("BINANCE"), eq("ETH"), eq("1H"), any(), any()))
                .thenReturn(List.of());

        enabledWorker.sync("1H", 2, "test");

        verify(storage, never()).deriveHigherIntervals(any(), any(), any(), any(),
                any(LocalDateTime.class), any(LocalDateTime.class), anyString());
        verify(storage).deriveFourHourIntervals(eq("BINANCE"), eq("CRYPTO"), eq("ETH"), eq("USDT"),
                any(LocalDateTime.class), any(LocalDateTime.class), anyString());
    }

    private static MarketDataProvider.KlineBar bar(String interval, Instant bucketStart) {
        return new MarketDataProvider.KlineBar(interval, bucketStart,
                new BigDecimal("10"), new BigDecimal("11"),
                new BigDecimal("9"), new BigDecimal("10.5"),
                new BigDecimal("1000"), new BigDecimal("10500"), true);
    }
}
