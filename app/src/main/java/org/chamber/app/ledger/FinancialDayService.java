package org.chamber.app.ledger;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.chamber.app.market.TradingSessionRegistry;
import org.springframework.stereotype.Service;

/**
 * 040：财务日截止点由市场结算时间派生。
 * 7×24 用所在时区次日 00:00 记上一日；普通市场用最后一个时段收盘；跨午夜段归属开始日。
 */
@Service
public class FinancialDayService {
    private final TradingSessionRegistry sessionRegistry;

    public FinancialDayService(TradingSessionRegistry sessionRegistry) {
        this.sessionRegistry = sessionRegistry;
    }

    public record FinancialBoundary(LocalDateTime capturedAt, LocalDate businessDate,
                                    TradingSessionRegistry.Source source, String timezone) {

        /** capturedAt 是市场时区的本地时间；跨市场/与库内时间比较必须换算为绝对时刻。 */
        public java.time.Instant instant() {
            return capturedAt.atZone(java.time.ZoneId.of(timezone)).toInstant();
        }
    }
    public Optional<FinancialBoundary> settlementAtOrAfter(String marketCode, String classCode, LocalDateTime at) {
        TradingSessionRegistry.ResolvedSession session = sessionRegistry.resolve(marketCode, classCode,
                at.toInstant(ZoneId.systemDefault().getRules().getOffset(at)));
        ZoneId zone = ZoneId.of(session.timezone());
        TradingSessionRegistry.SessionConfig config = session.config();
        LocalDateTime wanted = at.atZone(zone).toLocalDateTime();
        List<FinancialBoundary> candidates = boundariesForWindow(config, zone, wanted.toLocalDate().minusDays(2),
                wanted.toLocalDate().plusDays(2));
        return candidates.stream()
                .filter(item -> !item.capturedAt().isBefore(at))
                .min(Comparator.comparing(FinancialBoundary::capturedAt));
    }

    /** 指定业务日的结算边界（当日最后时段收盘）；每市场每业务日恰有一个。 */
    public Optional<FinancialBoundary> settlementForBusinessDate(String marketCode, String classCode,
                                                                 LocalDate businessDate) {
        TradingSessionRegistry.ResolvedSession session = sessionRegistry.resolve(marketCode, classCode,
                businessDate.atStartOfDay(ZoneId.systemDefault()).toInstant());
        ZoneId zone = ZoneId.of(session.timezone());
        TradingSessionRegistry.SessionConfig config = session.config();
        return boundariesForWindow(config, zone, businessDate.minusDays(2), businessDate.plusDays(2)).stream()
                .filter(item -> item.businessDate().equals(businessDate))
                .min(Comparator.comparing(FinancialBoundary::capturedAt));
    }

    public Optional<FinancialBoundary> latestSettlement(String marketCode, String classCode, LocalDateTime at) {
        TradingSessionRegistry.ResolvedSession session = sessionRegistry.resolve(marketCode, classCode,
                at.toInstant(ZoneId.systemDefault().getRules().getOffset(at)));
        ZoneId zone = ZoneId.of(session.timezone());
        TradingSessionRegistry.SessionConfig config = session.config();
        LocalDate localDate = at.atZone(zone).toLocalDate();
        return boundariesForWindow(config, zone, localDate.minusDays(2), localDate.plusDays(2)).stream()
                .filter(item -> !item.capturedAt().isAfter(at))
                .max(Comparator.comparing(FinancialBoundary::capturedAt));
    }

    private List<FinancialBoundary> boundariesForWindow(TradingSessionRegistry.SessionConfig config,
                                                        ZoneId zone,
                                                        LocalDate from,
                                                        LocalDate to) {
        List<FinancialBoundary> result = new ArrayList<>();
        if (config.alwaysOn()) {
            for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
                LocalDateTime start = LocalDateTime.of(date, LocalTime.MIDNIGHT);
                result.add(new FinancialBoundary(start.plusDays(1), date, TradingSessionRegistry.Source.MARKET,
                        zone.getId()));
            }
            return result;
        }

        List<TradingSessionRegistry.Interval> intervals = config.allDay()
                ? List.of(new TradingSessionRegistry.Interval(LocalTime.MIDNIGHT, LocalTime.of(23, 59, 59), null))
                : config.intervals();
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            if (!config.allDay() && !config.days().contains(date.getDayOfWeek().getValue())) {
                continue;
            }
            TradingSessionRegistry.Interval latest = null;
            LocalDateTime latestEnd = null;
            for (TradingSessionRegistry.Interval interval : intervals) {
                LocalDateTime end = interval.crossesMidnight()
                        ? LocalDateTime.of(date.plusDays(1), interval.end())
                        : LocalDateTime.of(date, interval.end());
                if (latestEnd == null || end.isAfter(latestEnd)) {
                    latestEnd = end;
                    latest = interval;
                }
            }
            if (latest != null) {
                LocalDate businessDate = latest.crossesMidnight() && !"END".equals(config.dayBasis())
                        ? date
                        : latestEnd.toLocalDate();
                result.add(new FinancialBoundary(latestEnd, businessDate, TradingSessionRegistry.Source.MARKET,
                        zone.getId()));
            }
        }
        return result;
    }
}

