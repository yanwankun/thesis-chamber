package org.chamber.portfolio;

import org.chamber.portfolio.shared.DomainException;
import org.chamber.portfolio.shared.value.Currency;
import org.chamber.portfolio.shared.value.Money;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 007 验收：不同币种直接相加被拒绝；金额字符串往返无精度损失。 */
class MoneyTest {

    @Test
    void crossCurrencyAdditionIsRejected() {
        Money cny = Money.ofCny("100.00");
        Money usd = Money.of("50.00", new Currency("USD"));

        assertThatThrownBy(() -> cny.add(usd))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("币种不同");
        assertThatThrownBy(() -> cny.subtract(usd))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void stringRoundtripKeepsFullPrecision() {
        Currency cny = new Currency("CNY");
        Money original = Money.parse("48000.123456789012345678", cny);
        Money reparsed = Money.parse(original.toPlainString(), cny);

        assertThat(reparsed).isEqualTo(original);
        assertThat(reparsed.toPlainString()).isEqualTo("48000.123456789012345678");
    }

    @Test
    void arithmeticAndComparison() {
        Money a = Money.ofCny("0.1");
        Money b = Money.ofCny("0.2");
        assertThat(a.add(b).toPlainString()).isEqualTo("0.300000000000000000");
        assertThat(a.subtract(b).isNegative()).isTrue();
        assertThat(Money.ofCny("0").isZero()).isTrue();
    }

    @Test
    void invalidValuesRejected() {
        assertThatThrownBy(() -> new Money(null, new Currency("CNY")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Currency("cny1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Currency("XX9"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}