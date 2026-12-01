package org.chamber.portfolio.shared.context;

/**
 * 006 租户上下文（技术方案 §2.3）：
 * JWT 解析出的 userId 由接入层注入；业务方法一律从本上下文取租户，不接收外部 user_id。
 */
public final class TenantContext {

    private static final ThreadLocal<Long> USER_ID = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void set(long userId) {
        USER_ID.set(userId);
    }

    /** 无上下文时抛出，避免静默跨租户。 */
    public static long requireUserId() {
        Long userId = USER_ID.get();
        if (userId == null) {
            throw new IllegalStateException("租户上下文缺失：请求未完成认证");
        }
        return userId;
    }

    public static Long currentUserIdOrNull() {
        return USER_ID.get();
    }

    public static boolean present() {
        return USER_ID.get() != null;
    }

    /** 请求结束必须清理，防止线程池复用导致串号。 */
    public static void clear() {
        USER_ID.remove();
    }
}