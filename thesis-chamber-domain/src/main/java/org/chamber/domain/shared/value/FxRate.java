package org.chamber.domain.shared.value;

import org.chamber.domain.shared.DomainException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.chamber.domain.shared.value.Currency;
import org.chamber.domain.shared.value.Money;

/**
 * 008 汇率值对象：DECIMAL(18,8) 口径；V1 仅支持外币对 CNY 的直接汇率，不做交叉汇率。
 * 同币种对仅允许 rate=1（恒等折算）。
 */
public record FxRate(Currency from, Currency to, BigDecimal rate) {

    public static final int SCALE = 8;

    public FxRate {
        Objects.requireNonNull(from, "源币种不能为空");
        Objects.requireNonNull(to, "目标币种不能为空");
        Objects.requireNonNull(rate, "汇率不能为空");
        rate = rate.setScale(SCALE, RoundingMode.HALF_UP);
        if (rate.signum() <= 0) {
            throw new DomainException("汇率必须为正数: " + rate.toPlainString());
        }
        if (from.equals(to) && rate.compareTo(BigDecimal.ONE) != 0) {
            throw new DomainException("同币种汇率只能为 1");
        }
    }

    public static FxRate toCny(Currency base, String rate) {
        return new FxRate(base, new Currency("CNY"), new BigDecimal(rate));
    }

    public Money convert(Money money) {
        if (!money.currency().equals(from)) {
            throw new DomainException(
                    "折算方向不匹配: money=" + money.currency().code() + ", rate=" + from.code() + "->" + to.code());
        }
        return new Money(money.amount().multiply(rate), to);
    }

    @Override
    public String toString() {
        return from.code() + "->" + to.code() + " " + rate.toPlainString();
    }
}