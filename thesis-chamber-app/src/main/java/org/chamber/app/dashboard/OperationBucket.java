package org.chamber.app.dashboard;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;

/** 082/083：估值桶与行情桶的服务端唯一取整实现。 */
public final class OperationBucket {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private OperationBucket() {}

    public static LocalDateTime valuationBucket(LocalDateTime at, String granularity) {
        if ("DAY".equals(granularity)) {
            return at.toLocalDate().atStartOfDay();
        }
        if ("4H".equals(granularity)) {
            return at.truncatedTo(ChronoUnit.HOURS).minusHours(at.getHour() % 4);
        }
        if ("1H".equals(granularity)) {
            return at.truncatedTo(ChronoUnit.HOURS);
        }
        throw new BizException(BizCode.PARAM_INVALID, "granularity 只支持 1H|4H|DAY");
    }

    /** K线自然桶；5M 按本地 5 分钟边界取整，1M/1Y 在日表基础上月/年聚合。 */
    public static LocalDateTime klineBucket(LocalDateTime at, String interval) {
        return switch (interval.toUpperCase()) {
            case "5M" -> at.truncatedTo(ChronoUnit.MINUTES).minusMinutes(at.getMinute() % 5);
            case "1H" -> at.truncatedTo(ChronoUnit.HOURS);
            case "4H" -> at.truncatedTo(ChronoUnit.HOURS).minusHours(at.getHour() % 4);
            case "1D" -> at.toLocalDate().atStartOfDay();
            case "1M" -> at.toLocalDate().withDayOfMonth(1).atStartOfDay();
            case "1Y" -> at.toLocalDate().withDayOfYear(1).atStartOfDay();
            default -> throw new BizException(BizCode.PARAM_INVALID, "interval 只支持 5M|1H|4H|1D|1M|1Y");
        };
    }

    public static Instant toInstant(LocalDateTime value) {
        return value.atZone(ZONE).toInstant();
    }
}
