package org.chamber.domain.shared.value;

import org.chamber.domain.shared.DomainException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.chamber.domain.shared.value.Unit;

/**
 * 008 数量值对象：DECIMAL(18,6) 口径，统一 6 位小数。
 * 数量 ≥ 0 的不变量由聚合根守护（卖出/清仓场景），本对象仅拒绝非法负值构造。
 */
public record Quantity(BigDecimal value, Unit unit) {

    public static final int SCALE = 6;

    public Quantity {
        Objects.requireNonNull(value, "数量不能为空");
        Objects.requireNonNull(unit, "单位不能为空");
        value = value.setScale(SCALE, RoundingMode.HALF_UP);
        if (value.signum() < 0) {
            throw new DomainException("数量不能为负: " + value.toPlainString());
        }
    }

    public static Quantity of(String value, Unit unit) {
        return new Quantity(new BigDecimal(value), unit);
    }

    public Quantity add(Quantity other) {
        requireSameUnit(other);
        return new Quantity(value.add(other.value), unit);
    }

    public Quantity subtract(Quantity other) {
        requireSameUnit(other);
        return new Quantity(value.subtract(other.value), unit);
    }

    public int signum() {
        return value.signum();
    }

    public boolean isPositive() {
        return value.signum() > 0;
    }

    public int compareTo(Quantity other) {
        requireSameUnit(other);
        return value.compareTo(other.value);
    }

    public String toPlainString() {
        return value.toPlainString();
    }

    private void requireSameUnit(Quantity other) {
        if (unit != other.unit) {
            throw new DomainException("单位不同，禁止直接运算: " + unit + " vs " + other.unit);
        }
    }

    @Override
    public String toString() {
        return toPlainString() + " " + unit.label();
    }
}