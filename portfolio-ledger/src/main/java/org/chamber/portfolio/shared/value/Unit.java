package org.chamber.portfolio.shared.value;

/**
 * 008 数量单位：对应 sys_asset_class.default_unit（股/份/克/个/—）。
 */
public enum Unit {
    SHARE("股"),
    FUND_SHARE("份"),
    GRAM("克"),
    PIECE("个"),
    NONE("—");

    private final String label;

    Unit(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}