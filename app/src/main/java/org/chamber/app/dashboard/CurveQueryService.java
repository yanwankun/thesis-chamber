package org.chamber.app.dashboard;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.chamber.app.asset.AstAsset;
import org.chamber.app.asset.AstAssetMapper;
import org.chamber.app.asset.AstCashAccount;
import org.chamber.app.asset.AstCashAccountMapper;
import org.chamber.app.ledger.*;
import org.chamber.app.market.MktKline;
import org.chamber.app.market.MktKlineMapper;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.app.valuation.ValHoldingSnapshot;
import org.chamber.app.valuation.ValHoldingSnapshotMapper;
import org.chamber.app.valuation.ValValuationSnapshot;
import org.chamber.app.valuation.ValValuationSnapshotMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 090～092：累计盈亏、单标的市值和单账户余额曲线。缺失桶返回 null，不插值。 */
@Service
public class CurveQueryService {
    private final ValValuationSnapshotMapper valuationMapper;
    private final ValHoldingSnapshotMapper holdingMapper;
    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstLedgerBaselineMapper baselineMapper;
    private final LedgerCalculationService calculator;
    private final MktKlineMapper klineMapper;
    private final TradingSessionRegistry sessionRegistry;

    public CurveQueryService(ValValuationSnapshotMapper valuationMapper, ValHoldingSnapshotMapper holdingMapper,
                             AstAssetMapper assetMapper, AstCashAccountMapper accountMapper,
                             AstTradeMapper tradeMapper, AstCashFlowMapper cashFlowMapper,
                             AstLedgerBaselineMapper baselineMapper, LedgerCalculationService calculator,
                             MktKlineMapper klineMapper, TradingSessionRegistry sessionRegistry) {
        this.valuationMapper = valuationMapper; this.holdingMapper = holdingMapper;
        this.assetMapper = assetMapper; this.accountMapper = accountMapper;
        this.tradeMapper = tradeMapper; this.cashFlowMapper = cashFlowMapper;
        this.baselineMapper = baselineMapper; this.calculator = calculator;
        this.klineMapper = klineMapper; this.sessionRegistry = sessionRegistry;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> query(String type, String groupBy, String range, String granularity,
                                     Long assetId, Long cashAccountId) {
        String curveType = normalize(type, "type", Set.of("CUM_PNL", "ASSET_MV", "CASH"));
        String rangeCode = normalize(range == null ? "30D" : range, "range", Set.of("7D", "30D", "90D", "1Y", "ALL"));
        String bucket = normalize(granularity == null ? defaultGranularity(rangeCode) : granularity, "granularity", Set.of("1H", "4H", "DAY"));
        if ("ASSET_MV".equals(curveType) && assetId == null)
            throw new BizException(BizCode.PARAM_INVALID, "ASSET_MV 必填 assetId");
        if ("CASH".equals(curveType) && cashAccountId == null)
            throw new BizException(BizCode.PARAM_INVALID, "CASH 必填 cashAccountId");
        LocalDateTime end = LocalDateTime.now().truncatedTo(bucketUnit(bucket)).plus(bucketSpan(bucket));
        LocalDateTime start = switch (rangeCode) {
            case "7D" -> end.minusDays(7); case "30D" -> end.minusDays(30);
            case "90D" -> end.minusDays(90); case "1Y" -> end.minusDays(365);
            default -> LocalDateTime.of(2000, 1, 1, 0, 0);
        };
        boolean grouped = "CUM_PNL".equals(curveType) && "CURRENCY".equalsIgnoreCase(groupBy == null ? "" : groupBy);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("type", curveType); response.put("range", rangeCode); response.put("granularity", bucket);
        response.put("from", start); response.put("to", end);
        response.put("calibrations", calibrations(assetId, cashAccountId, start, end));
        if ("CASH".equals(curveType)) {
            AstCashAccount account = accountMapper.selectById(cashAccountId);
            if (account == null) throw new BizException(BizCode.NOT_FOUND, "现金账户不存在");
            response.put("currency", account.getCurrency()); response.put("points", cashPoints(account, start, end, bucket));
            return response;
        }
        if ("ASSET_MV".equals(curveType)) {
            AstAsset asset = assetMapper.selectById(assetId);
            if (asset == null) throw new BizException(BizCode.NOT_FOUND, "资产不存在");
            response.put("currency", asset.getCurrency());
            response.put("points", assetPoints(asset.getId(), start, end, bucket));
            return response;
        }
        if (grouped) {
            Set<LocalDateTime> marketTimes = marketValuationTimes(start, end);
            Map<String, Map<String, Object>> series = new LinkedHashMap<>();
            List<ValHoldingSnapshot> holdings = holdingSnapshot(start, end);
            LinkedHashSet<String> currencies = new LinkedHashSet<>();
            holdings.forEach(row -> currencies.add(row.getPriceCurrency()));
            List<AstCashAccount> accounts = accountMapper.selectList(null);
            accounts.forEach(account -> currencies.add(account.getCurrency()));
            if (currencies.isEmpty()) currencies.add("CNY");
            for (String currency : currencies) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("currency", currency);
                item.put("points", holdings.stream().noneMatch(row -> currency.equals(row.getPriceCurrency()))
                        ? cashCurrencyPoints(currency, accounts, start, end, bucket)
                        : cumulativePoints(currency, start, end, bucket, marketTimes));
                series.put(currency, item);
            }
            response.put("series", List.copyOf(series.values()));
            return response;
        }
        response.put("currency", "CNY");
        response.put("points", cumulativeCnyPoints(start, end, bucket, marketValuationTimes(start, end)));
        return response;
    }

    /**
     * 未分组 CUM_PNL：value 是从查询基线起的累计 CNY 盈亏；dailyPnl 仍保留当前可比点区间值。
     * 估值服务的 daily_pnl 当前是相邻可比快照区间，因此这里按选中的桶序列累加；
     * 首个快照前保持 null，不做“从 0 画线”的假基线。
     */
    private Set<LocalDateTime> marketValuationTimes(LocalDateTime start, LocalDateTime end) {
        Map<Long, AstAsset> assets = new HashMap<>();
        assetMapper.selectList(null).forEach(asset -> assets.put(asset.getId(), asset));
        Map<Long, LocalDateTime> firstPositionAt = new HashMap<>();
        assets.values().stream().filter(asset -> asset.getBaselineAt() != null)
                .forEach(asset -> firstPositionAt.put(asset.getId(), asset.getBaselineAt()));
        tradeMapper.selectList(new QueryWrapper<AstTrade>()
                .isNull("voided_at").isNull("reverse_of")).forEach(trade ->
                firstPositionAt.merge(trade.getAssetId(), trade.getTradedAt(),
                        (first, next) -> first.isBefore(next) ? first : next));
        Set<LocalDateTime> result = new HashSet<>();
        Map<String, Boolean> barCache = new HashMap<>();
        for (ValHoldingSnapshot holding : holdingMapper.selectList(new QueryWrapper<ValHoldingSnapshot>()
                .eq("is_current", 1).ge("captured_at", start).le("captured_at", end))) {
            if (holding.getQuantity() == null || holding.getQuantity().signum() <= 0) continue;
            LocalDateTime at = holding.getCapturedAt();
            if (result.contains(at)) continue;
            AstAsset asset = assets.get(holding.getAssetId());
            if (asset == null) continue;
            LocalDateTime firstPosition = firstPositionAt.get(asset.getId());
            if (firstPosition == null || at.isBefore(firstPosition)) continue;
            if (at.getMinute() != 0 || at.getSecond() != 0) {
                if (sessionRegistry.resolve(asset.getMarketCode(), asset.getClassCode(), at).open()) result.add(at);
                continue;
            }
            LocalDateTime hour = at.truncatedTo(ChronoUnit.HOURS);
            String key = asset.getMarketCode() + ':' + asset.getSymbol() + ':' + hour;
            if (barCache.computeIfAbsent(key, ignored -> klineMapper.selectCount(new QueryWrapper<MktKline>()
                    .eq("market_code", asset.getMarketCode()).eq("symbol", asset.getSymbol())
                    .eq("interval_code", "1H").eq("bucket_start", hour).eq("closed", 1)) > 0)) {
                result.add(at);
            }
        }
        return result;
    }

    private List<Map<String, Object>> cumulativeCnyPoints(LocalDateTime start, LocalDateTime end, String bucket,
                                                          Set<LocalDateTime> marketTimes) {
        List<ValValuationSnapshot> snapshots = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).ge("captured_at", start).le("captured_at", end)
                .orderByAsc("captured_at").orderByAsc("id"));
        Map<LocalDateTime, ValValuationSnapshot> byBucket = new TreeMap<>();
        Map<LocalDateTime, BigDecimal> cumulativeByBucket = new HashMap<>();
        BigDecimal cumulative = BigDecimal.ZERO;
        for (ValValuationSnapshot snapshot : snapshots) {
            if (snapshot.getDailyPnl() != null) cumulative = cumulative.add(snapshot.getDailyPnl());
            if (marketTimes.contains(snapshot.getCapturedAt())) {
                LocalDateTime key = bucketStart(snapshot.getCapturedAt(), bucket);
                byBucket.put(key, snapshot);
                cumulativeByBucket.put(key, cumulative);
            }
        }
        List<Map<String, Object>> points = new ArrayList<>();
        for (var bucketStart : buckets(start, end, bucket)) {
            ValValuationSnapshot snapshot = byBucket.get(bucketStart);
            BigDecimal intervalPnl = snapshot == null || snapshot.getDailyPnl() == null ? null : snapshot.getDailyPnl();
            Map<String, Object> point = point(bucketStart, snapshot == null ? null : snapshot.getCapturedAt(),
                    intervalPnl, intervalPnl,
                    snapshot == null || snapshot.getNetCashFlow() == null ? null : snapshot.getNetCashFlow(),
                    snapshot != null && snapshot.getIsEod() != null && snapshot.getIsEod() == 1,
                    null, snapshot);
            point.put("value", cumulativeByBucket.get(bucketStart));
            points.add(point);
        }
        return points;
    }
    private List<Map<String, Object>> cumulativePoints(String currency, LocalDateTime start, LocalDateTime end,
                                                       String bucket, Set<LocalDateTime> marketTimes) {
        List<ValValuationSnapshot> snapshots = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).ge("captured_at", start).le("captured_at", end)
                .orderByAsc("captured_at").orderByAsc("id"));
        Map<LocalDateTime, ValValuationSnapshot> byBucket = new TreeMap<>();
        for (ValValuationSnapshot snapshot : snapshots) {
            if (marketTimes.contains(snapshot.getCapturedAt())) {
                byBucket.put(bucketStart(snapshot.getCapturedAt(), bucket), snapshot);
            }
        }
        List<Map<String, Object>> points = new ArrayList<>();
        for (var bucketStart : buckets(start, end, bucket)) {
            ValValuationSnapshot snapshot = byBucket.get(bucketStart);
            points.add(point(bucketStart, snapshot == null ? null : snapshot.getCapturedAt(),
                    snapshot == null || snapshot.getDailyPnl() == null ? null : snapshot.getDailyPnl(),
                    snapshot == null || snapshot.getDailyPnl() == null ? null : snapshot.getDailyPnl(),
                    snapshot == null || snapshot.getNetCashFlow() == null ? null : snapshot.getNetCashFlow(),
                    snapshot != null && snapshot.getIsEod() != null && snapshot.getIsEod() == 1,
                    currency, snapshot));
        }
        return points;
    }

    /** 纯现金币种：按估值时点计算汇兑损益，入金/出金按流水锁定汇率剔除。 */
    private List<Map<String, Object>> cashCurrencyPoints(String currency, List<AstCashAccount> allAccounts,
                                                          LocalDateTime start, LocalDateTime end, String bucket) {
        List<AstCashAccount> accounts = allAccounts.stream()
                .filter(account -> currency.equals(account.getCurrency())).toList();
        List<ValValuationSnapshot> snapshots = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).ge("captured_at", start).le("captured_at", end)
                .orderByAsc("captured_at").orderByAsc("id"));
        Map<LocalDateTime, Map<String, Object>> byBucket = new HashMap<>();
        BigDecimal previousValue = null;
        LocalDateTime previousAt = null;
        BigDecimal cumulative = BigDecimal.ZERO;
        for (ValValuationSnapshot snapshot : snapshots) {
            BigDecimal rate = fxRate(snapshot, currency);
            if (rate == null) continue;
            BigDecimal balance = BigDecimal.ZERO;
            for (AstCashAccount account : accounts) {
                if (account.getOpenedAt().isAfter(snapshot.getCapturedAt())) continue;
                List<LedgerCalculationService.LedgerEvent> events = cashEvents(account).stream()
                        .filter(event -> !event.occurredAt().isAfter(snapshot.getCapturedAt())).toList();
                var state = calculator.replay(events,
                        Map.of(account.getId(), orZero(account.getOpeningBalance())),
                        Map.of(account.getId(), account.getOpenedAt()), Map.of());
                var position = state.cash().get(account.getId());
                if (position != null) balance = balance.add(position.balance);
            }
            BigDecimal currentValue = balance.multiply(rate);
            BigDecimal interval = BigDecimal.ZERO;
            if (previousValue != null) {
                BigDecimal externalFlow = BigDecimal.ZERO;
                for (AstCashAccount account : accounts) {
                    for (AstCashFlow flow : cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                            .eq("cash_account_id", account.getId()).gt("occurred_at", previousAt)
                            .le("occurred_at", snapshot.getCapturedAt()).isNull("voided_at")
                            .isNull("reverse_of"))) {
                        BigDecimal signed = "DEPOSIT".equals(flow.getType()) ? flow.getAmount()
                                : "WITHDRAW".equals(flow.getType()) ? flow.getAmount().negate() : BigDecimal.ZERO;
                        externalFlow = externalFlow.add(signed.multiply(flow.getFxRate()));
                    }
                }
                interval = currentValue.subtract(previousValue).subtract(externalFlow);
                cumulative = cumulative.add(interval);
            }
            Map<String, Object> point = point(bucketStart(snapshot.getCapturedAt(), bucket),
                    snapshot.getCapturedAt(), cumulative, interval, null,
                    Integer.valueOf(1).equals(snapshot.getIsEod()), null, null);
            point.put("valueCny", cumulative);
            point.put("fxRateToCny", rate);
            byBucket.put(bucketStart(snapshot.getCapturedAt(), bucket), point);
            previousValue = currentValue;
            previousAt = snapshot.getCapturedAt();
        }
        List<Map<String, Object>> points = new ArrayList<>();
        for (LocalDateTime at : buckets(start, end, bucket)) {
            points.add(byBucket.getOrDefault(at, point(at, null, null, null, null, false, null, null)));
        }
        return points;
    }

    private BigDecimal fxRate(ValValuationSnapshot snapshot, String currency) {
        Object fx = parseFx(snapshot.getFxRatesCny(), currency);
        return fx == null ? ("CNY".equals(currency) ? BigDecimal.ONE : null)
                : decimalRate(fx instanceof Map<?, ?> details ? details.get("rate") : fx);
    }

    private List<Map<String, Object>> assetPoints(Long assetId, LocalDateTime start, LocalDateTime end, String bucket) {
        AstTrade firstTrade = tradeMapper.selectOne(new QueryWrapper<AstTrade>()
                .eq("asset_id", assetId).isNull("voided_at").isNull("reverse_of")
                .orderByAsc("traded_at").orderByAsc("id").last("LIMIT 1"));
        AstAsset asset = assetMapper.selectById(assetId);
        LocalDateTime firstPositionAt = firstTrade == null ? null : firstTrade.getTradedAt();
        if (asset != null && asset.getBaselineAt() != null
                && (firstPositionAt == null || asset.getBaselineAt().isBefore(firstPositionAt))) {
            firstPositionAt = asset.getBaselineAt();
        }
        List<ValHoldingSnapshot> snapshots = holdingMapper.selectList(new QueryWrapper<ValHoldingSnapshot>()
                .eq("is_current", 1).eq("asset_id", assetId)
                .ge("captured_at", start).le("captured_at", end)
                .orderByAsc("captured_at").orderByAsc("id"));
        LocalDateTime positionStart = firstPositionAt;
        snapshots = positionStart == null ? List.of() : snapshots.stream()
                .filter(row -> !row.getCapturedAt().isBefore(positionStart)).toList();
        Map<LocalDateTime, ValHoldingSnapshot> byBucket = latestHoldingsByBucket(snapshots, bucket);
        List<Map<String, Object>> points = new ArrayList<>();
        for (var bucketStart : buckets(start, end, bucket)) {
            ValHoldingSnapshot row = byBucket.get(bucketStart);
            points.add(point(bucketStart, row == null ? null : row.getCapturedAt(),
                    row == null || row.getMarketValue() == null ? null : row.getMarketValue(), null, null, false, null, null));
            if (row != null) {
                Map<String, Object> last = points.get(points.size() - 1);
                last.put("quantity", row.getQuantity()); last.put("price", row.getPrice());
                last.put("avgCost", row.getAvgCost()); last.put("costBasis", row.getCostBasis());
            }
        }
        return points;
    }

    private List<Map<String, Object>> cashPoints(AstCashAccount account, LocalDateTime start, LocalDateTime end, String bucket) {
        var events = cashEvents(account);
        Map<Long, BigDecimal> opening = Map.of(account.getId(), orZero(account.getOpeningBalance()));
        Map<Long, LocalDateTime> opened = Map.of(account.getId(), account.getOpenedAt());
        List<Map<String, Object>> points = new ArrayList<>();
        for (var bucketStart : buckets(start, end, bucket)) {
            var bucketEnd = bucketEnd(bucketStart, bucket);
            // 账户生效前没有余额口径，返回 null；前端聚焦到首个有效点，避免长期 0 基线拉宽视窗。
            if (bucketEnd.isBefore(account.getOpenedAt())) {
                points.add(point(bucketStart, null, null, null, null, false, null, null));
                continue;
            }
            List<LedgerCalculationService.LedgerEvent> bounded = events.stream()
                    .filter(event -> !event.occurredAt().isAfter(bucketEnd)).toList();
            var state = calculator.replay(bounded, opening, opened, Map.of());
            var position = state.cash().get(account.getId());
            BigDecimal balance = position == null ? BigDecimal.ZERO : position.balance;
            points.add(point(bucketStart, bucketEnd, balance, null, null, false, null, null));
        }
        return points;
    }

    private List<LedgerCalculationService.LedgerEvent> cashEvents(AstCashAccount account) {
        List<LedgerCalculationService.LedgerEvent> events = new ArrayList<>();
        events.add(new LedgerCalculationService.LedgerEvent(LedgerCalculationService.LedgerEvent.OPENING,
                0L, account.getOpenedAt(), "OPENING", null, account.getId(), orZero(account.getOpeningBalance()),
                null, null, null, null, 0L));
        for (AstTrade row : tradeMapper.selectList(new QueryWrapper<AstTrade>().eq("cash_account_id", account.getId())
                .orderByAsc("traded_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent(LedgerCalculationService.LedgerEvent.TRADE,
                    row.getId(), row.getTradedAt(), row.getSide(), row.getAssetId(), row.getCashAccountId(),
                    row.getQty(), row.getPrice(), row.getFee(), row.getReverseOf(), row.getVoidedAt(), row.getId()));
        }
        for (AstCashFlow row : cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                .eq("cash_account_id", account.getId()).orderByAsc("occurred_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent(LedgerCalculationService.LedgerEvent.CASH_FLOW,
                    row.getId(), row.getOccurredAt(), row.getType(), null, row.getCashAccountId(),
                    row.getAmount(), null, null, row.getReverseOf(), row.getVoidedAt(), row.getId()));
        }
        for (AstLedgerBaseline row : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("subject_type", "CASH").eq("subject_id", account.getId()).eq("action", "CALIBRATE")
                .orderByAsc("baseline_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent(LedgerCalculationService.LedgerEvent.CASH_ANCHOR,
                    row.getId(), row.getBaselineAt(), "ANCHOR", null, row.getSubjectId(), null, null,
                    null, null, null, row.getId()));
        }
        return events;
    }

    private List<Map<String, Object>> calibrations(Long assetId, Long cashAccountId, LocalDateTime start, LocalDateTime end) {
        QueryWrapper<AstLedgerBaseline> wrapper = new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "CALIBRATE").ge("baseline_at", start).le("baseline_at", end);
        if (assetId != null) wrapper.eq("subject_type", "POSITION").eq("subject_id", assetId);
        if (cashAccountId != null) wrapper.eq("subject_type", "CASH").eq("subject_id", cashAccountId);
        // 设计 §2.3：reverted=true 的校准不渲染；REVERT 行通过 revert_of_batch_id 指回原批次。
        Set<Long> reverted = revertedBatchIds();
        List<Map<String, Object>> result = new ArrayList<>();
        for (AstLedgerBaseline row : baselineMapper.selectList(wrapper)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("batchId", row.getBatchId());
            item.put("baselineAt", row.getBaselineAt());
            item.put("subjectType", row.getSubjectType());
            item.put("subjectId", row.getSubjectId());
            item.put("reason", row.getReason());
            item.put("createdAt", row.getCreatedAt());
            item.put("reverted", reverted.contains(row.getBatchId()));
            result.add(item);
        }
        return result;
    }

    private Set<Long> revertedBatchIds() {
        Set<Long> result = new HashSet<>();
        for (AstLedgerBaseline row : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "REVERT").isNotNull("revert_of_batch_id"))) {
            result.add(row.getRevertOfBatchId());
        }
        return result;
    }

    private Map<LocalDateTime, ValValuationSnapshot> latestByBucket(List<ValValuationSnapshot> rows, String bucket) {
        Map<LocalDateTime, ValValuationSnapshot> result = new TreeMap<>();
        for (ValValuationSnapshot row : rows) result.put(bucketStart(row.getCapturedAt(), bucket), row);
        return result;
    }

    private Map<LocalDateTime, ValHoldingSnapshot> latestHoldingsByBucket(List<ValHoldingSnapshot> rows, String bucket) {
        Map<LocalDateTime, ValHoldingSnapshot> result = new TreeMap<>();
        for (ValHoldingSnapshot row : rows) result.put(bucketStart(row.getCapturedAt(), bucket), row);
        return result;
    }

    private List<ValHoldingSnapshot> holdingSnapshot(LocalDateTime start, LocalDateTime end) {
        return holdingMapper.selectList(new QueryWrapper<ValHoldingSnapshot>().eq("is_current", 1)
                .ge("captured_at", start).le("captured_at", end));
    }

    private Map<String, Object> point(LocalDateTime bucketStart, LocalDateTime capturedAt, BigDecimal value,
                                      BigDecimal dailyPnl, BigDecimal netCashFlow, boolean isEod,
                                      String currency, ValValuationSnapshot snapshot) {
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("bucketStart", bucketStart); point.put("capturedAt", capturedAt);
        point.put("value", value); point.put("dailyPnl", dailyPnl); point.put("netCashFlow", netCashFlow);
        point.put("isEod", isEod); point.put("preBaseline", false);
        if (currency != null && snapshot != null) {
            Object fx = parseFx(snapshot.getFxRatesCny(), currency);
            BigDecimal rate = fx == null ? ("CNY".equals(currency) ? BigDecimal.ONE : null)
                    : decimalRate(fx instanceof Map<?, ?> details ? details.get("rate") : fx);
            point.put("fxRateToCny", rate);
            point.put("fxRateDate", fx instanceof Map<?, ?> details ? details.get("rateDate") : null);
            point.put("valueCny", value == null || rate == null ? null : value.multiply(rate));
        }
        return point;
    }

    private Object parseFx(String json, String currency) {
        if (json == null || json.isBlank()) return null;
        try {
            Map<String, Object> parsed = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
            return parsed.get(currency.toUpperCase());
        } catch (Exception ignored) { return null; }
    }

    private BigDecimal decimalRate(Object value) {
        if (value == null) return null;
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private List<LocalDateTime> buckets(LocalDateTime start, LocalDateTime end, String bucket) {
        List<LocalDateTime> result = new ArrayList<>();
        var cursor = start;
        while (!cursor.isAfter(end)) {
            result.add(bucketStart(cursor, bucket));
            cursor = bucketEnd(bucketStart(cursor, bucket), bucket).plusNanos(1);
        }
        return result;
    }

    private LocalDateTime bucketStart(LocalDateTime at, String bucket) {
        return OperationBucket.valuationBucket(at, bucket);
    }

    private LocalDateTime bucketEnd(LocalDateTime bucketStart, String bucket) {
        return switch (bucket) {
            case "1H" -> bucketStart.plusHours(1).minusNanos(1);
            case "4H" -> bucketStart.plusHours(4).minusNanos(1);
            default -> bucketStart.plusDays(1).minusNanos(1);
        };
    }

    private ChronoUnit bucketUnit(String bucket) { return "1H".equals(bucket) ? ChronoUnit.HOURS : "4H".equals(bucket) ? ChronoUnit.HOURS : ChronoUnit.DAYS; }
    private java.time.Duration bucketSpan(String bucket) { return "1H".equals(bucket) ? java.time.Duration.ZERO : "4H".equals(bucket) ? java.time.Duration.ofHours(3) : java.time.Duration.ZERO; }
    private String defaultGranularity(String range) { return "7D".equals(range) || "30D".equals(range) ? "1H" : "DAY"; }

    private String normalize(String value, String field, Set<String> allowed) {
        if (value == null || value.isBlank()) throw new BizException(BizCode.PARAM_INVALID, field + " 必填");
        String normalized = value.toUpperCase();
        if (!allowed.contains(normalized)) throw new BizException(BizCode.PARAM_INVALID, field + " 不支持: " + value);
        return normalized;
    }

    private BigDecimal orZero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
}
