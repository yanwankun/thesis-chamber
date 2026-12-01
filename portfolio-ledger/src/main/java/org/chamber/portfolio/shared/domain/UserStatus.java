package org.chamber.portfolio.shared.domain;

/**
 * 用户账号状态机（技术方案 §3.3 / §5.7）。
 * 合法迁移：PENDING → ACTIVE | REJECTED；ACTIVE → FROZEN | DISABLED；
 * FROZEN → ACTIVE | DISABLED；DISABLED → ACTIVE；REJECTED 终态。
 */
public enum UserStatus {
    PENDING,
    ACTIVE,
    FROZEN,
    DISABLED,
    REJECTED;

    /** 判断从当前状态到目标状态的迁移是否合法（不含审计，只做纯状态机）。 */
    public boolean canTransitionTo(UserStatus target) {
        return switch (this) {
            case PENDING -> target == ACTIVE || target == REJECTED;
            case ACTIVE -> target == FROZEN || target == DISABLED;
            case FROZEN -> target == ACTIVE || target == DISABLED;
            case DISABLED -> target == ACTIVE;
            case REJECTED -> false;
        };
    }
}
