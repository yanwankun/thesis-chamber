package org.chamber.portfolio;

import org.chamber.portfolio.shared.DomainException;
import org.chamber.portfolio.shared.value.Currency;
import org.chamber.portfolio.shared.value.FxRate;
import org.chamber.portfolio.shared.value.Money;
import org.chamber.portfolio.shared.value.Quantity;
import org.chamber.portfolio.shared.value.Unit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 008 验收：小数数量、外币折算与非法值边界。 */
class QuantityFxRateTest {

    @Test
    void decimalQuantityArithmeticRequiresSameUnit() {
        Quantity shares = Quantity.of("100.5", Unit.SHARE);
        Quantity delta = Quantity.of("0.000001", Unit.SHARE);

        assertThat(shares.add(delta).toPlainString()).isEqualTo("100.500001");
        assertThat(shares.subtract(shares).isPositive()).isFalse();

        Quantity grams = Quantity.of("1", Unit.GRAM);
        assertThatThrownBy(() -> shares.add(grams))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("单位不同");
    }

    @Test
    void fxConversionToCny() {
        Currency usd = new Currency("USD");
        Money price = Money.of("100.00", usd);
        FxRate rate = FxRate.toCny(usd, "7.12345678");

        Money converted = rate.convert(price);
        assertThat(converted.currency().code()).isEqualTo("CNY");
        assertThat(converted.toPlainString()).isEqualTo("712.345678000000000000");
    }

    @Test
    void invalidFxValuesRejected() {
        Currency usd = new Currency("USD");
        Currency cny = new Currency("CNY");

        assertThatThrownBy(() -> FxRate.toCny(usd, "0")).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> FxRate.toCny(usd, "-1")).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> new FxRate(cny, cny, new java.math.BigDecimal("7")))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("同币种");
    }

    @Test
    void convertDirectionMismatchRejected() {
        Currency usd = new Currency("USD");
        Money cnyMoney = Money.ofCny("100");
        FxRate usdToCny = FxRate.toCny(usd, "7");

        assertThatThrownBy(() -> usdToCny.convert(cnyMoney))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("折算方向不匹配");
    }

    @Test
    void weightedAverageCapitalizesFee() {
        // 原持仓 10 股 @100，买入 10 股共 1220（含费）→ 均价 (10×100 + 1220)/20 = 111
        Quantity oldQty = Quantity.of("10", Unit.SHARE);
        Quantity addQty = Quantity.of("10", Unit.SHARE);
        Money oldAvg = Money.ofCny("100");
        Money addTotalCost = Money.ofCny("1220");

        Money newAvg = oldAvg.weightedAvg(oldQty, addQty, addTotalCost);
        assertThat(newAvg.toPlainString()).isEqualTo("111.000000000000000000");
    }

    @Test
    void negativeQuantityRejected() {
        assertThatThrownBy(() -> Quantity.of("-0.5", Unit.SHARE))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("数量不能为负");
    }

    @Test
    void moneyMultiplyQuantity() {
        Money price = Money.ofCny("13.35");
        Quantity qty = Quantity.of("3.333333", Unit.GRAM);
        assertThat(price.multiply(qty).toPlainString()).isEqualTo("44.499995550000000000");
    }
}