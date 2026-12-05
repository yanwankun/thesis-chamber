package org.chamber.app.admin.dto;

import java.time.LocalDate;
import java.util.List;
import org.chamber.domain.shared.value.Currency;

/** 100～103 管理台币种字典全量响应。 */
public record AdminCurrencyListResponse(List<Currency> items, long total) {
    public record Currency(String code, String name, String symbol, Integer rateScale,
                           String providerKey, boolean isBase, boolean enabled, Integer sortNo,
                           long accountCount, long cashFlowCount, long fxRateCount,
                           String latestRate, LocalDate rateDate, boolean deletable) {}
}
