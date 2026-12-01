package org.chamber.app.fx.dto;

import java.util.List;

/** 033 单个外币对 CNY 的日汇率曲线。 */
public record FxRateHistoryResponse(String currency, String quoteCcy, boolean enabled,
                                    Coverage coverage, String from, String to,
                                    List<Item> items, Latest latest, long carriedDays,
                                    String carriedRatio, String lastFetchedAt) {
    public record Coverage(String firstDate, String lastDate, long missingDays) {}
    public record Item(String date, String rate, boolean isCarried, String carriedFrom) {}
    public record Latest(String date, String rate) {}
}
