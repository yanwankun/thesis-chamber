package org.chamber.portfolio.shared.value;

import java.util.Objects;

/**
 * 007 货币代码值对象：ISO-4217 三字码（CNY 本位币，外币按字典表启用）。
 * 自定义类型避免与 java.util.Currency 混用。
 */
public record Currency(String code) {

    public Currency {
        Objects.requireNonNull(code, "currency code 不能为空");
        String normalized = code.trim().toUpperCase();
        if (normalized.length() != 3 || !normalized.chars().allMatch(Character::isLetter)) {
            throw new IllegalArgumentException("非法货币代码: " + code);
        }
        java.util.Currency.getInstance(normalized); // 非 ISO 代码在此抛出
        code = normalized;
    }
}