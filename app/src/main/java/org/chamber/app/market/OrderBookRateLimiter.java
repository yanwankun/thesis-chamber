package org.chamber.app.market;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Component;

/** 盘口 20 次/分/用户；搜索限流键独立，避免页面刷新互相挤占。 */
@Component
public class OrderBookRateLimiter {
    public static final int LIMIT = 20;
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private final Map<Long, Window> windows = new ConcurrentHashMap<>();

    public boolean tryAcquire(long userId) {
        long minute = System.currentTimeMillis() / WINDOW.toMillis();
        Window next = windows.compute(userId, (ignored, current) ->
                current == null || current.minute() != minute ? new Window(minute, 0) : current);
        synchronized (next) {
            if (next.count() >= LIMIT) {
                return false;
            }
            next.increment();
            return true;
        }
    }

    public void reset() {
        windows.clear();
    }

    public static void requireAcquired(boolean acquired) {
        if (!acquired) {
            throw new BizException(BizCode.RATE_LIMITED, "盘口请求过于频繁");
        }
    }

    private static final class Window {
        private final long minute;
        private int count;
        private Window(long minute, int count) { this.minute = minute; this.count = count; }
        private long minute() { return minute; }
        private int count() { return count; }
        private void increment() { count++; }
    }
}
