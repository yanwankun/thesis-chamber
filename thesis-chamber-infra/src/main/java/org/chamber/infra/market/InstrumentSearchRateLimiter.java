package org.chamber.infra.market;

import java.time.ZonedDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/** 标的检索固定窗口限流（20 次/分钟/用户）。V1 单实例内足够；多实例部署时可替换 Redis。 */
@Component
public class InstrumentSearchRateLimiter {
    public static final int LIMIT = 20;
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private final ConcurrentHashMap<String, AtomicInteger> counters = new ConcurrentHashMap<>();

    public boolean tryAcquire(long userId) {
        String key = userId + ":" + ZonedDateTime.now(ZoneId.of("Asia/Shanghai")).format(MINUTE);
        AtomicInteger counter = counters.computeIfAbsent(key, ignored -> new AtomicInteger());
        return counter.incrementAndGet() <= LIMIT;
    }

    public void reset() {
        counters.clear();
    }
}
