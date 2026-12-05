package org.chamber.infra.market.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.chamber.infra.market.StaticMarketDataProvider;
import org.junit.jupiter.api.Test;
import org.chamber.infra.market.provider.CnStockHttpProvider;

class CnStockHttpProviderSearchTest {
    private final CnStockHttpProvider provider = new CnStockHttpProvider(
            false, true, "", "", "", "", "", "", "", "", "",
            new StaticMarketDataProvider());

    @Test
    void parsesShanghaiAndShenzhenAStockIdentities() {
        String body = """
                {
                  "QuotationCodeTable": {
                    "Data": [
                      {
                        "Code": "600104",
                        "Name": "上汽集团",
                        "Classify": "AStock",
                        "SecurityTypeName": "沪A"
                      },
                      {
                        "Code": "000001",
                        "Name": "平安银行",
                        "Classify": "AStock",
                        "SecurityTypeName": "深A"
                      }
                    ]
                  }
                }
                """;

        var result = provider.parseSearch("STOCK", 20, body);

        assertThat(result).extracting(item -> item.marketCode())
                .containsExactly("SSE", "SZSE");
        assertThat(result).extracting(item -> item.symbol())
                .containsExactly("600104.SH", "000001.SZ");
        assertThat(result).extracting(item -> item.name())
                .containsExactly("上汽集团", "平安银行");
        assertThat(result).allSatisfy(item -> {
            assertThat(item.assetType()).isEqualTo("STOCK");
            assertThat(item.currency()).isEqualTo("CNY");
            assertThat(item.unit()).isEqualTo("股");
            assertThat(item.provider()).isEqualTo("CnStockHttpProvider");
        });
    }

    @Test
    void parsesShanghaiShenzhenAndBeijingIndexesAndHonorsRequestedType() {
        String body = """
                {
                  "QuotationCodeTable": {
                    "Data": [
                      {
                        "Code": "000001",
                        "Name": "上证指数",
                        "Classify": "Index",
                        "JYS": "1"
                      },
                      {
                        "Code": "399001",
                        "Name": "深证成指",
                        "Classify": "Index",
                        "JYS": "5",
                        "MarketType": "2"
                      },
                      {
                        "Code": "899050",
                        "Name": "北证50",
                        "Classify": "34",
                        "JYS": "34"
                      },
                      {
                        "Code": "600104",
                        "Name": "上汽集团",
                        "Classify": "AStock",
                        "SecurityTypeName": "沪A"
                      }
                    ]
                  }
                }
                """;

        var all = provider.parseSearch(null, 20, body);
        assertThat(all).extracting(item -> item.marketCode() + "/" + item.symbol())
                .containsExactly(
                        "SSE_INDEX/000001.SH", "SZSE_INDEX/399001.SZ", "BSE_INDEX/899050.BJ",
                        "SSE/600104.SH");

        var indexes = provider.parseSearch("INDEX", 20, body);
        assertThat(indexes).extracting(item -> item.marketCode() + "/" + item.symbol())
                .containsExactly(
                        "SSE_INDEX/000001.SH", "SZSE_INDEX/399001.SZ", "BSE_INDEX/899050.BJ");
        assertThat(indexes).allSatisfy(item -> {
            assertThat(item.assetType()).isEqualTo("INDEX");
            assertThat(item.currency()).isEqualTo("CNY");
            assertThat(item.unit()).isEqualTo("点");
            assertThat(item.provider()).isEqualTo("CnStockHttpProvider");
        });

        assertThat(provider.parseSearch("STOCK", 20, body))
                .extracting(item -> item.symbol())
                .containsExactly("600104.SH");
    }
    @Test
    void filtersNonStockRowsAndHonorsLimit() {
        String body = """
                {
                  "QuotationCodeTable": {
                    "Data": [
                      {
                        "Code": "246296",
                        "Name": "26上汽01",
                        "Classify": "Bond",
                        "SecurityTypeName": "债券"
                      },
                      {
                        "Code": "600104",
                        "Name": "上汽集团",
                        "Classify": "AStock",
                        "SecurityTypeName": "沪A"
                      }
                    ]
                  }
                }
                """;

        assertThat(provider.parseSearch("STOCK", 20, body))
                .extracting(item -> item.symbol())
                .containsExactly("600104.SH");
        assertThat(provider.parseSearch("STOCK", 1, body)).hasSize(1);
        assertThat(provider.parseSearch("CRYPTO", 20, body)).isEmpty();
    }

    @Test
    void mapsBeijingExchangeAndHongKongSymbols() {
        String body = """
                {
                  "QuotationCodeTable": {
                    "Data": [
                      {
                        "Code": "920001",
                        "Name": "纬达光电",
                        "Classify": "NEEQ",
                        "SecurityTypeName": "京A"
                      },
                      {
                        "Code": "01810",
                        "Name": "小米集团-W",
                        "Classify": "HK",
                        "SecurityTypeName": "港股"
                      }
                    ]
                  }
                }
                """;

        var result = provider.parseSearch("STOCK", 20, body);

        assertThat(result).extracting(item -> item.symbol())
                .containsExactly("920001.BJ", "01810.HK");
        assertThat(result.get(1).currency()).isEqualTo("HKD");
    }

    @Test
    void parsesEastMoneyDailyAndNormalizesHourlyBuckets() {
        String body = """
                {
                  "data": {
                    "klines": [
                      "2026-11-27,39.00,41.14,41.26,38.86,172773,697899771.00,6.15,5.49,2.14,1.11",
                      "2026-11-30,41.15,41.59,41.86,40.55,184393,759679984.00,3.18,1.09,0.45,1.18"
                    ]
                  }
                }
                """;
        var daily = provider.parseKline("1D", body);
        assertThat(daily).hasSize(2);
        assertThat(daily.get(0).open()).isEqualByComparingTo("39.00");
        assertThat(daily.get(0).high()).isEqualByComparingTo("41.26");
        assertThat(daily.get(0).close()).isEqualByComparingTo("41.14");
        assertThat(daily.get(0).turnover()).isEqualByComparingTo("697899771.00");
        assertThat(LocalDateTime.ofInstant(daily.get(0).bucketStart(), java.time.ZoneId.systemDefault()))
                .isEqualTo(LocalDateTime.of(2026, 11, 27, 0, 0));

        String hourlyBody = """
                {
                  "data": {
                    "klines": [
                      "2026-11-30 10:30,41.15,40.86,41.34,40.55,61080,249889021.00,1.92,-0.68,-0.28,0.39"
                    ]
                  }
                }
                """;
        var hourly = provider.parseKline("1H", hourlyBody);
        assertThat(hourly).hasSize(1);
        assertThat(LocalDateTime.ofInstant(hourly.get(0).bucketStart(), java.time.ZoneId.systemDefault()))
                .isEqualTo(LocalDateTime.of(2026, 11, 30, 10, 0));
    }

    @Test
    void parsesAndAlignsEastMoneyFiveMinuteBars() {
        String body = """
                {
                  "data": {
                    "klines": [
                      "2026-11-30 09:37,41.15,40.86,41.34,40.55,61080,249889021.00,1.92,-0.68,-0.28,0.39"
                    ]
                  }
                }
                """;

        var result = provider.parseKline("5M", body);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).intervalCode()).isEqualTo("5M");
        assertThat(LocalDateTime.ofInstant(result.get(0).bucketStart(), java.time.ZoneId.of("Asia/Shanghai")))
                .isEqualTo(LocalDateTime.of(2026, 11, 30, 9, 35));
    }

    @Test
    void parsesTencentHongKongDailyBars() {
        String body = """
                {
                  "data": {
                    "hk09927": {
                      "day": [
                        ["2026-11-27", "24.580", "26.320", "26.500", "24.400", "1620300.000"],
                        ["2026-11-30", "26.680", "26.980", "27.280", "25.780", "1582600.00"]
                      ]
                    }
                  }
                }
                """;

        var result = provider.parseTencentDailyKline("1D", body);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).open()).isEqualByComparingTo("24.580");
        assertThat(result.get(0).high()).isEqualByComparingTo("26.500");
        assertThat(result.get(0).low()).isEqualByComparingTo("24.400");
        assertThat(result.get(0).close()).isEqualByComparingTo("26.320");
    }

    @Test
    void parsesTencentMainlandDailyBars() {
        String body = """
                {
                  "data": {
                    "sh601127": {
                      "day": [
                        ["2026-11-27", "39.000", "41.140", "41.260", "38.860", "172773.000"],
                        ["2026-11-30", "41.150", "41.590", "41.860", "40.550", "184393"]
                      ]
                    }
                  }
                }
                """;

        var result = provider.parseTencentDailyKline("1D", body);

        assertThat(result).hasSize(2);
        assertThat(result.get(1).open()).isEqualByComparingTo("41.150");
        assertThat(result.get(1).high()).isEqualByComparingTo("41.860");
        assertThat(result.get(1).low()).isEqualByComparingTo("40.550");
        assertThat(result.get(1).close()).isEqualByComparingTo("41.590");
        assertThat(result.get(1).volume()).isEqualByComparingTo("184393");
    }

    @Test
    void prefersUnadjustedDayWhenTencentReturnsBothSeries() {
        String body = """
                {
                  "data": {
                    "sh600104": {
                      "day": [["1997-12-01", "13.500", "12.900", "14.180", "12.800", "1000"]],
                      "qfqday": [["1997-12-01", "-10.03", "-10.33", "-9.98", "-10.38", "1000"]]
                    }
                  }
                }
                """;

        var result = provider.parseTencentDailyKline("1D", body);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).open()).isEqualByComparingTo("13.500");
        assertThat(result.get(0).low()).isEqualByComparingTo("12.800");
    }

    @Test
    void rejectsForwardAdjustedDailyRowsWhenUnadjustedDayIsMissing() {
        String body = """
                {
                  "data": {
                    "sh600104": {
                      "qfqday": [
                        ["1997-12-01", "-10.03", "-10.33", "-9.98", "-10.38", "1000"]
                      ]
                    }
                  }
                }
                """;

        assertThat(provider.parseTencentDailyKline("1D", body)).isEmpty();
    }

    @Test
    void parsesTencentMainlandHourlyBarsAndTurnover() {
        String body = """
                {
                  "data": {
                    "sh601127": {
                      "m60": [
                        ["202611301030", "41.15", "40.86", "41.33", "40.55", "61080.00", {}, "39.22"],
                        ["202611301130", "40.86", "41.43", "41.44", "40.62", "39669.00", {}, "25.47"]
                      ]
                    }
                  }
                }
                """;

        var result = provider.parseTencentHourlyKline("1H", body);

        assertThat(result).hasSize(2);
        assertThat(LocalDateTime.ofInstant(result.get(0).bucketStart(), java.time.ZoneId.of("Asia/Shanghai")))
                .isEqualTo(LocalDateTime.of(2026, 11, 30, 10, 0));
        assertThat(result.get(0).open()).isEqualByComparingTo("41.15");
        assertThat(result.get(0).close()).isEqualByComparingTo("40.86");
        assertThat(result.get(0).turnover()).isEqualByComparingTo("39.22");
    }

    @Test
    void aggregatesTencentHongKongIntradayIntoHourlyBars() {
        String body = """
                {
                  "data": {
                    "hk09927": {
                      "data": [
                        {
                          "date": "20261127",
                          "data": [
                            "0930 24.58 100 1000",
                            "0931 24.76 250 3500",
                            "1030 25.26 400 7600",
                            "1031 25.28 550 11700",
                            "1300 25.66 700 17200",
                            "1301 26.04 900 24800",
                            "1600 24.54 1000 27100"
                          ]
                        }
                      ]
                    }
                  }
                }
                """;

        var result = provider.parseTencentHkHourlyKline("1H", body);

        assertThat(result).hasSize(4);
        assertThat(LocalDateTime.ofInstant(result.get(0).bucketStart(), java.time.ZoneId.of("Asia/Shanghai")))
                .isEqualTo(LocalDateTime.of(2026, 11, 27, 9, 0));
        assertThat(result.get(0).open()).isEqualByComparingTo("24.58");
        assertThat(result.get(0).close()).isEqualByComparingTo("25.26");
        assertThat(result.get(0).high()).isEqualByComparingTo("25.26");
        assertThat(result.get(0).low()).isEqualByComparingTo("24.58");
        assertThat(result.get(0).volume()).isEqualByComparingTo("400");
        assertThat(result.get(0).turnover()).isEqualByComparingTo("7600");
        assertThat(result.get(3).bucketStart())
                .isEqualTo(LocalDateTime.of(2026, 11, 27, 15, 0)
                        .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant());
        assertThat(result.get(3).volume()).isEqualByComparingTo("100");
    }
}
