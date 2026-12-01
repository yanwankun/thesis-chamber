package org.chamber.app.market;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.chamber.app.market.MktMarket;
import org.chamber.app.market.MktMarketMapper;
import org.chamber.app.market.SysAssetClass;
import org.chamber.app.market.SysAssetClassMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 021 交易时段配置缓存。市场精确时段优先，大类兜底次之，两级都未配置时 fail-open。
 * 配置非空但非法属于数据错误，必须显式失败，避免把错误配置静默解释成“全天开放”。
 */
@Component
public class TradingSessionRegistry {
    public enum Source { MARKET, ASSET_CLASS_FALLBACK, FAIL_OPEN }

    public record Interval(LocalTime start, LocalTime end, String tag) {
        public boolean crossesMidnight() { return !end.isAfter(start); }
    }

    public record SessionConfig(boolean alwaysOn, boolean allDay, List<Integer> days,
                                String dayBasis, List<Interval> intervals) {
    }

    public record ResolvedSession(Source source, String timezone, String sessionConfigText,
                                  SessionConfig config, String description, boolean open) {
    }

    private static final Logger log = LoggerFactory.getLogger(TradingSessionRegistry.class);
    private final MktMarketMapper marketMapper;
    private final SysAssetClassMapper classMapper;
    private final ObjectMapper objectMapper;
    private volatile Map<String, MktMarket> markets = Map.of();
    private volatile Map<String, SysAssetClass> classes = Map.of();

    public TradingSessionRegistry(MktMarketMapper marketMapper,
                                  SysAssetClassMapper classMapper,
                                  ObjectMapper objectMapper) {
        this.marketMapper = marketMapper;
        this.classMapper = classMapper;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void load() {
        Map<String, MktMarket> loadedMarkets = new HashMap<>();
        marketMapper.selectList(null).forEach(item -> loadedMarkets.put(item.getMarketCode(), item));
        Map<String, SysAssetClass> loadedClasses = new HashMap<>();
        classMapper.selectList(null).forEach(item -> loadedClasses.put(item.getClassCode(), item));
        // 启动时预先解析一次，让配置错误在部署阶段暴露。
        loadedMarkets.values().forEach(market -> parseOptional(market.getTradingSession(), "mkt_market:" + market.getMarketCode()));
        loadedClasses.values().forEach(item -> parseOptional(item.getFallbackSession(), "sys_asset_class:" + item.getClassCode()));
        this.markets = Map.copyOf(loadedMarkets);
        this.classes = Map.copyOf(loadedClasses);
    }

    /** 运维改表后可显式调用；V1 不开放运行时修改入口。 */
    public synchronized void reload() {
        load();
    }

    public Optional<MktMarket> market(String marketCode) {
        return Optional.ofNullable(markets.get(marketCode));
    }

    public Optional<SysAssetClass> assetClass(String classCode) {
        return Optional.ofNullable(classes.get(classCode));
    }

    public ResolvedSession resolve(String marketCode, String classCode, java.time.Instant at) {
        MktMarket market = markets.get(marketCode);
        if (market != null && market.getTradingSession() != null && !market.getTradingSession().isBlank()) {
            SessionConfig config = parse(market.getTradingSession(), "mkt_market:" + marketCode);
            ZoneId zone = zone(market.getTimezone());
            return new ResolvedSession(Source.MARKET, zone.getId(), market.getTradingSession(), config,
                    describe(config), matches(config, at, zone));
        }

        SysAssetClass assetClass = classes.get(classCode);
        if (assetClass != null && assetClass.getFallbackSession() != null && !assetClass.getFallbackSession().isBlank()) {
            SessionConfig config = parse(assetClass.getFallbackSession(), "sys_asset_class:" + classCode);
            ZoneId zone = zone(assetClass.getFallbackTimezone());
            return new ResolvedSession(Source.ASSET_CLASS_FALLBACK, zone.getId(), assetClass.getFallbackSession(),
                    config, describe(config), matches(config, at, zone));
        }

        // 两级均未配置：按 §5.11 fail-open，只保证不误拒，同时留下 WARN 便于修正配置。
        log.warn("trading session not configured, fail-open: market={}, class={}", marketCode, classCode);
        return new ResolvedSession(Source.FAIL_OPEN, "Asia/Shanghai", null, null, "未配置时段（fail-open）", true);
    }

    public ResolvedSession resolve(String marketCode, String classCode, java.time.LocalDateTime at) {
        return resolve(marketCode, classCode, at.atZone(ZoneId.systemDefault()).toInstant());
    }

    private boolean matches(SessionConfig config, java.time.Instant at, ZoneId zone) {
        if (config.alwaysOn()) {
            return true;
        }
        var local = java.time.LocalDateTime.ofInstant(at, zone);
        int day = local.getDayOfWeek().getValue();
        if (config.allDay()) {
            return config.days().contains(day);
        }

        for (Interval interval : config.intervals()) {
            for (Integer configuredDay : config.days()) {
                // 同日段。
                if (configuredDay == day && isWithinSameDay(interval, local.getNano() == 0
                        ? LocalTime.of(local.getHour(), local.getMinute(), local.getSecond())
                        : LocalTime.of(local.getHour(), local.getMinute(), local.getSecond()))) {
                    return true;
                }
                // 跨午夜段的次日凌晨仍归属开始日（如周五 20:00-02:30 → 周六 00:00-02:30）。
                if (interval.crossesMidnight() && configuredDay == (day == 1 ? 7 : day - 1)
                        && local.toLocalTime().isBefore(interval.end())) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isWithinSameDay(Interval interval, LocalTime time) {
        if (interval.crossesMidnight()) {
            return !time.isBefore(interval.start()) || time.isBefore(interval.end());
        }
        return !time.isBefore(interval.start()) && time.isBefore(interval.end());
    }

    private SessionConfig parse(String json, String source) {
        SessionConfig config = parseOptional(json, source);
        if (config == null) {
            throw new IllegalArgumentException("交易时段配置为空: " + source);
        }
        return config;
    }

    private SessionConfig parseOptional(String json, String source) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            boolean alwaysOn = root.path("alwaysOn").asBoolean(false);
            boolean allDay = root.path("allDay").asBoolean(false);
            List<Integer> days = new ArrayList<>();
            root.path("days").forEach(day -> days.add(day.asInt()));
            String dayBasis = root.path("dayBasis").asText("START");
            if (!"START".equals(dayBasis) && !"END".equals(dayBasis)) {
                throw new IllegalArgumentException("dayBasis 仅支持 START|END: " + dayBasis);
            }
            List<Interval> intervals = new ArrayList<>();
            if (root.has("intervals")) {
                JsonNode nodes = root.path("intervals");
                if (!nodes.isArray() || nodes.isEmpty()) {
                    throw new IllegalArgumentException("intervals 必须是非空数组: " + source);
                }
                for (JsonNode node : nodes) {
                    LocalTime start = LocalTime.parse(node.path("start").asText());
                    LocalTime end = LocalTime.parse(node.path("end").asText());
                    if (start.equals(end)) {
                        throw new IllegalArgumentException("interval start/end 不能相等: " + source);
                    }
                    intervals.add(new Interval(start, end, node.hasNonNull("tag") ? node.get("tag").asText() : null));
                }
            }
            if (!alwaysOn && !allDay && intervals.isEmpty()) {
                throw new IllegalArgumentException("必须配置 alwaysOn/allDay/intervals 之一: " + source);
            }
            if (!alwaysOn) {
                for (Integer day : days) {
                    if (day < 1 || day > 7) {
                        throw new IllegalArgumentException("days 必须是 ISO 星期值 1..7: " + source);
                    }
                }
                if (days.isEmpty()) {
                    throw new IllegalArgumentException("days 不能为空: " + source);
                }
            }
            return new SessionConfig(alwaysOn, allDay, List.copyOf(days), dayBasis, List.copyOf(intervals));
        } catch (Exception e) {
            throw new IllegalStateException("交易时段配置错误: " + source + ", " + e.getMessage(), e);
        }
    }

    private ZoneId zone(String value) {
        try {
            return ZoneId.of(value);
        } catch (Exception e) {
            throw new IllegalStateException("IANA 时区配置错误: " + value, e);
        }
    }

    private String describe(SessionConfig config) {
        if (config.alwaysOn()) {
            return "7×24";
        }
        String dayText = config.days().stream().map(TradingSessionRegistry::dayName)
                .reduce((a, b) -> a + "、" + b).orElse("");
        if (config.allDay()) {
            return dayText + "全天";
        }
        String intervalText = config.intervals().stream()
                .map(item -> item.start() + "–" + item.end())
                .reduce((a, b) -> a + " · " + b).orElse("");
        return dayText + " " + intervalText;
    }

    private static String dayName(int day) {
        return switch (day) {
            case 1 -> "周一"; case 2 -> "周二"; case 3 -> "周三"; case 4 -> "周四";
            case 5 -> "周五"; case 6 -> "周六"; default -> "周日";
        };
    }
}


