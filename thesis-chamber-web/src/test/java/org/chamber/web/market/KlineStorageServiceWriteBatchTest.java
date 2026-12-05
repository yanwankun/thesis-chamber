package org.chamber.web.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.provider.CryptoHttpProvider;
import org.chamber.app.market.KlineStorageService;
import org.chamber.app.market.ProviderHealthService;

@ExtendWith(MockitoExtension.class)
class KlineStorageServiceWriteBatchTest {
    @Mock MktKlineMapper mapper;
    @Mock ProviderHealthService healthService;

    private KlineStorageService service;

    @BeforeEach
    void setUp() {
        service = new KlineStorageService(mapper, healthService);
    }

    private static MarketDataProvider.KlineBar bar(LocalDateTime bucketStart, String close) {
        return new MarketDataProvider.KlineBar("1H",
                bucketStart.atZone(ZoneId.systemDefault()).toInstant(),
                new BigDecimal("10"), new BigDecimal("11"), new BigDecimal("9"),
                new BigDecimal(close), new BigDecimal("1000"), new BigDecimal("10000"), true);
    }

    private static MktKline row(LocalDateTime bucketStart, String close) {
        MktKline entity = new MktKline();
        entity.setMarketCode("BINANCE");
        entity.setAssetType("CRYPTO");
        entity.setSymbol("BTC");
        entity.setIntervalCode("1H");
        entity.setBucketStart(bucketStart);
        entity.setOpen(new BigDecimal("10"));
        entity.setHigh(new BigDecimal("11"));
        entity.setLow(new BigDecimal("9"));
        entity.setClose(new BigDecimal(close));
        entity.setVolume(new BigDecimal("1000"));
        entity.setAmount(new BigDecimal("10000"));
        entity.setCurrency("USDT");
        entity.setSource("CryptoHttpProvider");
        entity.setClosed(1);
        return entity;
    }

    @Test
    void insertsAllNewBarsWithoutPerRowHealthSpam() {
        LocalDateTime base = LocalDateTime.of(2026, 1, 5, 10, 0);
        when(mapper.selectList(any())).thenReturn(List.of());

        int written = service.writeBatch("BINANCE", "CRYPTO", "BTC", "USDT",
                List.of(bar(base, "10.5"), bar(base.plusHours(1), "10.8")), "CryptoHttpProvider");

        assertThat(written).isEqualTo(2);
        verify(mapper, times(2)).insert(any(MktKline.class));
        verify(mapper, never()).updateById(any(MktKline.class));
        verify(healthService, never()).success(anyString(), any(), anyInt());
    }

    @Test
    void updatesExistingBucketsInPlace() {
        LocalDateTime base = LocalDateTime.of(2026, 1, 5, 10, 0);
        MktKline existing = row(base, "10.5");
        existing.setId(7L);
        when(mapper.selectList(any())).thenReturn(List.of(existing));

        int written = service.writeBatch("BINANCE", "CRYPTO", "BTC", "USDT",
                List.of(bar(base, "10.9")), "CryptoHttpProvider");

        assertThat(written).isEqualTo(1);
        verify(mapper, never()).insert(any(MktKline.class));
        verify(mapper).updateById(existing);
        assertThat(existing.getClose()).isEqualByComparingTo("10.9");
        assertThat(existing.getId()).isEqualTo(7L);
    }

    @Test
    void fallsBackToUpdateOnDuplicateKeyRace() {
        LocalDateTime base = LocalDateTime.of(2026, 1, 5, 10, 0);
        MktKline concurrent = row(base, "10.5");
        concurrent.setId(9L);
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.insert(any(MktKline.class))).thenThrow(new DuplicateKeyException("race"));
        when(mapper.selectOne(any())).thenReturn(concurrent);

        int written = service.writeBatch("BINANCE", "CRYPTO", "BTC", "USDT",
                List.of(bar(base, "10.9")), "CryptoHttpProvider");

        assertThat(written).isEqualTo(1);
        verify(mapper).updateById(concurrent);
        assertThat(concurrent.getClose()).isEqualByComparingTo("10.9");
    }

    @Test
    void rejectsInvalidOhlcBeforeTouchingStorage() {
        LocalDateTime base = LocalDateTime.of(2026, 1, 5, 10, 0);
        MarketDataProvider.KlineBar invalid = new MarketDataProvider.KlineBar("1H",
                base.atZone(ZoneId.systemDefault()).toInstant(),
                new BigDecimal("10"), new BigDecimal("8"), new BigDecimal("9"),
                new BigDecimal("10.5"), new BigDecimal("1000"), null, true);

        assertThatThrownBy(() -> service.writeBatch("BINANCE", "CRYPTO", "BTC", "USDT",
                List.of(invalid), "CryptoHttpProvider"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(mapper, never()).insert(any(MktKline.class));
    }
}
