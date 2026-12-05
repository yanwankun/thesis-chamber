package org.chamber.infra.market.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.chamber.infra.market.StaticMarketDataProvider;
import org.junit.jupiter.api.Test;
import org.chamber.infra.market.provider.CryptoHttpProvider;

class CryptoHttpProviderSearchTest {
    private static final String EXCHANGE_INFO_BODY = """
            {
              "timezone": "UTC",
              "symbols": [
                {"symbol": "ETHUSDT", "status": "TRADING", "baseAsset": "ETH",
                 "quoteAsset": "USDT", "isSpotTradingAllowed": true},
                {"symbol": "ETHBTC", "status": "TRADING", "baseAsset": "ETH",
                 "quoteAsset": "BTC", "isSpotTradingAllowed": true},
                {"symbol": "ETHUSDC", "status": "TRADING", "baseAsset": "ETH",
                 "quoteAsset": "USDC", "isSpotTradingAllowed": true},
                {"symbol": "BTCUSDT", "status": "TRADING", "baseAsset": "BTC",
                 "quoteAsset": "USDT", "isSpotTradingAllowed": true},
                {"symbol": "ETHUPUSDT", "status": "BREAK", "baseAsset": "ETHUP",
                 "quoteAsset": "USDT", "isSpotTradingAllowed": true},
                {"symbol": "BTCUSDT", "status": "TRADING", "baseAsset": "BTC",
                 "quoteAsset": "USDT", "isSpotTradingAllowed": false}
              ]
            }
            """;

    private final CryptoHttpProvider provider = new CryptoHttpProvider(
            false, "", "", 7890, 800, 1200, new StaticMarketDataProvider());

    @Test
    void parsesSpotUsdtSymbolsOnlyAndDedupesBaseAsset() {
        var result = provider.parseSearch("CRYPTO", 20, EXCHANGE_INFO_BODY);

        assertThat(result).extracting(item -> item.symbol())
                .containsExactly("ETH", "BTC");
        assertThat(result).allSatisfy(item -> {
            assertThat(item.marketCode()).isEqualTo("BINANCE");
            assertThat(item.assetType()).isEqualTo("CRYPTO");
            assertThat(item.currency()).isEqualTo("USDT");
            assertThat(item.unit()).isEqualTo("个");
            assertThat(item.provider()).isEqualTo("CryptoHttpProvider");
        });
        assertThat(result.get(0).name()).isEqualTo("ETH");
    }

    @Test
    void honorsLimit() {
        assertThat(provider.parseSearch("CRYPTO", 1, EXCHANGE_INFO_BODY))
                .extracting(item -> item.symbol())
                .containsExactly("ETH");
    }

    @Test
    void rejectsNonCryptoTypeBlankBodyAndInvalidJson() {
        assertThat(provider.parseSearch("STOCK", 20, EXCHANGE_INFO_BODY)).isEmpty();
        assertThat(provider.parseSearch("CRYPTO", 20, "  ")).isEmpty();
        assertThat(provider.parseSearch("CRYPTO", 20, "not-json")).isEmpty();
        assertThat(provider.parseSearch(null, 20, EXCHANGE_INFO_BODY))
                .extracting(item -> item.symbol())
                .containsExactly("ETH", "BTC");
    }

    @Test
    void returnsEmptyWhenDisabledWithoutNetwork() {
        assertThat(provider.searchInstruments("CRYPTO", "ETH", 10)).isEmpty();
    }

    @Test
    void guardsTypeAndBlankKeywordBeforeCallingRemote() {
        var enabled = new CryptoHttpProvider(true, "", "", 7890, 800, 1200, new StaticMarketDataProvider());

        assertThat(enabled.searchInstruments("STOCK", "ETH", 10)).isEmpty();
        assertThat(enabled.searchInstruments("CRYPTO", "   ", 10)).isEmpty();
    }

    @Test
    void paginatesKlinesAcrossPagesUntilWindowCovered() {
        Instant from = Instant.ofEpochMilli(0).plusSeconds(420);
        Instant to = Instant.ofEpochMilli(0).plusSeconds(3600L * 2500);
        java.util.List<String> uris = new java.util.ArrayList<>();

        var result = provider.fetchKline("ETH", "1H", from, to, uri -> {
            uris.add(uri);
            long start = param(uri, "startTime");
            long end = param(uri, "endTime");
            return klineJson(start, (int) Math.min(1000, (end - start) / 3_600_000L + 1));
        });

        assertThat(result).hasSize(2501);
        assertThat(result.get(0).bucketStart()).isEqualTo(Instant.ofEpochMilli(0));
        assertThat(result.get(2500).bucketStart())
                .isEqualTo(Instant.ofEpochMilli(3600_000L * 2500));
        assertThat(uris).hasSize(3);
        assertThat(param(uris.get(0), "startTime")).isZero();
        assertThat(param(uris.get(1), "startTime")).isEqualTo(3600_000L * 1000L);
        assertThat(param(uris.get(2), "startTime")).isEqualTo(3600_000L * 2000L);
        assertThat(uris.get(0)).contains("limit=1000");
    }

    @Test
    void mapsFiveMinuteIntervalAndAlignsTheInitialCursor() {
        Instant from = Instant.EPOCH.plusSeconds(420);
        Instant to = Instant.EPOCH.plusSeconds(900);
        java.util.List<String> uris = new java.util.ArrayList<>();

        var result = provider.fetchKline("BTC", "5M", from, to, uri -> {
            uris.add(uri);
            return "[[0,\"1\",\"2\",\"0.5\",\"1.5\",\"10\",299999,\"20\"],"
                    + "[300000,\"1.5\",\"2.5\",\"1\",\"2\",\"11\",599999,\"22\"],"
                    + "[600000,\"2\",\"3\",\"1.5\",\"2.5\",\"12\",899999,\"24\"],"
                    + "[900000,\"2.5\",\"3.5\",\"2\",\"3\",\"13\",1199999,\"26\"]]";
        });

        assertThat(result).hasSize(4);
        assertThat(result).allSatisfy(bar -> assertThat(bar.intervalCode()).isEqualTo("5M"));
        assertThat(result.get(1).bucketStart()).isEqualTo(Instant.EPOCH.plusSeconds(300));
        assertThat(uris).hasSize(1);
        assertThat(uris.get(0)).contains("interval=5m", "startTime=300000", "endTime=900000");
    }

    @Test
    void marksFinishedBarsClosedAndRunningBarOpen() {
        long now = System.currentTimeMillis();
        String body = "[" +
                "[0,\"1\",\"2\",\"0.5\",\"1.5\",\"10\"," + (now - 1000) + ",\"20\"]," +
                "[" + (now + 3_600_000L) + ",\"1\",\"2\",\"0.5\",\"1.5\",\"10\"," + (now + 7_200_000L) + ",\"20\"]" +
                "]";

        var bars = provider.parseKline("1H", body);

        assertThat(bars).hasSize(2);
        assertThat(bars.get(0).closed()).isTrue();
        assertThat(bars.get(1).closed()).isFalse();
    }

    private static long param(String uri, String name) {
        for (String part : uri.split("[?&]")) {
            if (part.startsWith(name + "=")) {
                return Long.parseLong(part.substring(name.length() + 1));
            }
        }
        throw new IllegalArgumentException("missing param " + name + " in " + uri);
    }

    private static String klineJson(long startOpenMillis, int count) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            long open = startOpenMillis + 3_600_000L * i;
            if (i > 0) {
                sb.append(',');
            }
            sb.append('[')
              .append(open).append(",\"1\",\"2\",\"0.5\",\"1.5\",\"10\",")
              .append(open + 3_599_999L).append(",\"20\"]");
        }
        return sb.append(']').toString();
    }
}
