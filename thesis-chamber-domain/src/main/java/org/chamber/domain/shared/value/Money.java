package org.chamber.domain.shared.value;

import org.chamber.domain.shared.DomainException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.chamber.domain.shared.value.Currency;
import org.chamber.domain.shared.value.Quantity;

/**
 * 007 金额值对象：全程 BigDecimal，统一 18 位小数（技术方案 §2.6.5 / NFR-1）。
 * 不可变；运算自带币种校验；JSON 传输以字符串承载（toPlainString / parse）。
 */
public record Money(BigDecimal amount, Currency currency) {

    public static final int SCALE = 18;

    public Money {
        Objects.requireNonNull(amount, "金额不能为空");
        Objects.requireNonNull(currency, "币种不能为空");
        amount = amount.setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static Money of(String amount, Currency currency) {
        return new Money(new BigDecimal(amount), currency);
    }

    public static Money ofCny(String amount) {
        return of(amount, new Currency("CNY"));
    }

    public Money add(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money subtract(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    /** 数量 × 单价 → 总金额（币种不变）。 */
    public Money multiply(Quantity quantity) {
        Objects.requireNonNull(quantity, "数量不能为空");
        return new Money(amount.multiply(quantity.value()), currency);
    }

    /** 加权平均均价 = (原数量×原均价 + 新增总成本) / (原数量+新增数量)；addCost 为买入含费用总成本（费用资本化）。 */
    public Money weightedAvg(Quantity oldQty, Quantity addQty, Money addTotalCost) {
        requireSameCurrency(addTotalCost);
        BigDecimal newQty = oldQty.value().add(addQty.value());
        if (newQty.signum() == 0) {
            throw new DomainException("加权均价分母为零");
        }
        BigDecimal numerator = amount.multiply(oldQty.value()).add(addTotalCost.amount);
        return new Money(numerator.divide(newQty, SCALE, RoundingMode.HALF_UP), currency);
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    /** 字符串往返：parse(toPlainString()) 保持 18 位精度不丢失。 */
    public String toPlainString() {
        return amount.toPlainString();
    }

    public static Money parse(String text, Currency currency) {
        return of(text, currency);
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new DomainException("币种不同，禁止直接运算: " + currency.code() + " vs " + other.currency.code());
        }
    }

    @Override
    public String toString() {
        return toPlainString() + " " + currency.code();
    }
}