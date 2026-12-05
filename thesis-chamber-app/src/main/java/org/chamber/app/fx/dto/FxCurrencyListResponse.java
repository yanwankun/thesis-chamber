package org.chamber.app.fx.dto;

import java.util.List;
import org.chamber.domain.shared.value.Currency;

/** 032 用户端可建户币种。 */
public record FxCurrencyListResponse(BaseCurrency baseCurrency, List<Currency> currencies) {
    public record BaseCurrency(String code, String name, String symbol, Integer rateScale) {}
    public record Currency(String code, String name, String symbol, Integer rateScale, boolean isBase,
                           long accountCount, String latestRate, String rateDate, String fxRateMode) {}
}
