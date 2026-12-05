package org.chamber.web.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;
import org.chamber.infra.market.provider.CryptoHttpProvider;
import org.chamber.app.market.KlineQueryService;

@ExtendWith(MockitoExtension.class)
class KlineQueryServiceTest {
    @Mock AstAssetMapper assetMapper;
    @Mock MktMarketMapper marketMapper;
    @Mock MktKlineMapper klineMapper;
    @Mock MarketDataProviderRouter router;
    @Mock MarketDataProvider provider;

    @Test
    void fiveMinuteFullRangeQueryIsNotCappedAtFiveHundredBars() {
        AstAsset asset = new AstAsset();
        asset.setId(1L);
        asset.setMarketCode("BINANCE");
        asset.setSymbol("BTC");
        asset.setType("CRYPTO");
        asset.setCurrency("USDT");
        MktMarket market = new MktMarket();
        market.setMarketCode("BINANCE");
        market.setProvider("CryptoHttpProvider");
        when(assetMapper.selectById(1L)).thenReturn(asset);
        when(marketMapper.selectById("BINANCE")).thenReturn(market);
        when(router.route("CryptoHttpProvider")).thenReturn(provider);
        when(provider.capabilities()).thenReturn(
                MarketDataProvider.capabilitiesOf(true, false, true, false));
        List<MktKline> stored = new ArrayList<>();
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
        for (int i = 0; i < 501; i++) {
            MktKline row = new MktKline();
            row.setIntervalCode("5M");
            row.setBucketStart(start.plusMinutes(i * 5L));
            row.setOpen(BigDecimal.ONE);
            row.setHigh(BigDecimal.ONE);
            row.setLow(BigDecimal.ONE);
            row.setClose(BigDecimal.ONE);
            row.setClosed(1);
            stored.add(row);
        }
        when(klineMapper.selectList(any())).thenReturn(stored);

        Map<String, Object> result = new KlineQueryService(assetMapper, marketMapper, klineMapper, router)
                .query(1L, "5M", null, LocalDateTime.of(1970, 1, 1, 0, 0), null);

        assertThat(result.get("interval")).isEqualTo("5M");
        assertThat((List<?>) result.get("bars")).hasSize(501);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<MktKline>> query = ArgumentCaptor.forClass(QueryWrapper.class);
        org.mockito.Mockito.verify(klineMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment()).doesNotContain("LIMIT");
    }

    @Test
    void fromWithLimitReturnsLatestBarsInRange() {
        stubBars(501);

        Map<String, Object> result = new KlineQueryService(assetMapper, marketMapper, klineMapper, router)
                .query(1L, "5M", 100, LocalDateTime.of(1970, 1, 1, 0, 0), null);

        assertThat((List<?>) result.get("bars")).hasSize(100);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<QueryWrapper<MktKline>> query = ArgumentCaptor.forClass(QueryWrapper.class);
        org.mockito.Mockito.verify(klineMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("LIMIT 100");
    }

    @Test
    void toWithLimitReturnsLastBarsBeforeBoundary() {
        stubBars(501);
        LocalDateTime boundary = LocalDateTime.of(2026, 1, 1, 0, 0).plusMinutes(500 * 5L);

        Map<String, Object> result = new KlineQueryService(assetMapper, marketMapper, klineMapper, router)
                .query(1L, "5M", 100, LocalDateTime.of(1970, 1, 1, 0, 0), boundary);

        assertThat((List<?>) result.get("bars")).hasSize(100);
        Map<String, Object> last = (Map<String, Object>) ((List<?>) result.get("bars")).get(99);
        assertThat(last.get("bucketStart")).isEqualTo(boundary);
    }

    private void stubBars(int count) {
        AstAsset asset = new AstAsset();
        asset.setId(1L);
        asset.setMarketCode("BINANCE");
        asset.setSymbol("BTC");
        asset.setType("CRYPTO");
        asset.setCurrency("USDT");
        MktMarket market = new MktMarket();
        market.setMarketCode("BINANCE");
        market.setProvider("CryptoHttpProvider");
        when(assetMapper.selectById(1L)).thenReturn(asset);
        when(marketMapper.selectById("BINANCE")).thenReturn(market);
        when(router.route("CryptoHttpProvider")).thenReturn(provider);
        when(provider.capabilities()).thenReturn(
                MarketDataProvider.capabilitiesOf(true, false, true, false));
        List<MktKline> stored = new ArrayList<>();
        LocalDateTime start = LocalDateTime.of(2026, 1, 1, 0, 0);
        for (int i = 0; i < count; i++) {
            MktKline row = new MktKline();
            row.setIntervalCode("5M");
            row.setBucketStart(start.plusMinutes(i * 5L));
            row.setOpen(BigDecimal.ONE);
            row.setHigh(BigDecimal.ONE);
            row.setLow(BigDecimal.ONE);
            row.setClose(BigDecimal.ONE);
            row.setClosed(1);
            stored.add(row);
        }
        when(klineMapper.selectList(any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            QueryWrapper<MktKline> wrapper = invocation.getArgument(0);
            String sql = wrapper.getSqlSegment();
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("LIMIT (\\d+)").matcher(sql);
            int limit = matcher.find() ? Integer.parseInt(matcher.group(1)) : stored.size();
            List<MktKline> page = new ArrayList<>(stored.subList(Math.max(0, stored.size() - limit), stored.size()));
            // 真实 SQL 按 bucket_start DESC 返回，服务层再反转成升序。
            java.util.Collections.reverse(page);
            return page;
        });
    }
}
