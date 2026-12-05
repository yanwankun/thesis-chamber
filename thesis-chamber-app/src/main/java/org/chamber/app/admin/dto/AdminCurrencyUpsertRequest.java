package org.chamber.app.admin.dto;

/** 101～103 新增/编辑币种请求；path code 优先，body code 只用于重复校验。 */
public record AdminCurrencyUpsertRequest(String code, String name, String symbol, Integer rateScale,
                                         String providerKey, Boolean enabled, Integer sortNo) {}
