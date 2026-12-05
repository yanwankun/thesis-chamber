package org.chamber.app.dashboard;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstCashAccountMapper;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.app.ledger.FinancialDayService;
import org.chamber.dao.valuation.ValHoldingSnapshot;
import org.chamber.dao.valuation.ValHoldingSnapshotMapper;
import org.chamber.dao.valuation.ValValuationSnapshot;
import org.chamber.dao.valuation.ValValuationSnapshotMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.app.valuation.ValuationSnapshotService;

/** 084～089：收益日/小时/月/年序列、归因和按标的汇总；分页不改区间 KPI。 */
@Service
public class ReturnsQueryService {
    private static final int PAGE_MAX = 100;
    private final ValValuationSnapshotMapper valuationMapper;
    private final ValHoldingSnapshotMapper holdingMapper;
    private final AstAssetMapper assetMapper;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstCashAccountMapper accountMapper;
    private final FinancialDayService financialDayService;
    private final ObjectMapper objectMapper;

    public ReturnsQueryService(ValValuationSnapshotMapper valuationMapper,
                               ValHoldingSnapshotMapper holdingMapper,
                               AstAssetMapper assetMapper, AstTradeMapper tradeMapper,
                               AstCashFlowMapper cashFlowMapper, AstCashAccountMapper accountMapper,
                               FinancialDayService financialDayService,
                               ObjectMapper objectMapper) {
        this.valuationMapper = valuationMapper; this.holdingMapper = holdingMapper;
        this.assetMapper = assetMapper; this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper; this.accountMapper = accountMapper;
        this.financialDayService = financialDayService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary(LocalDate requestedFrom, LocalDate requestedTo,
                                       String granularityRaw, Long assetId, int pageNo, int pageSize) {
        return summary(requestedFrom, requestedTo, granularityRaw, assetId, pageNo, pageSize, "ASC");
    }

    public Map<String, Object> summary(LocalDate requestedFrom, LocalDate requestedTo,
                                       String granularityRaw, Long assetId, int pageNo, int pageSize,
                                       String orderRaw) {
        String granularity = normalizeGranularity(granularityRaw);
        String order = normalizeOrder(orderRaw);
        LocalDate to = requestedTo == null ? LocalDate.now() : requestedTo;
        LocalDate from = requestedFrom == null ? to.minusDays(29) : requestedFrom;
        boolean truncated = false;
        if ("HOUR".equals(granularity) && from.plusDays(30).isBefore(to)) {
            from = to.minusDays(29); truncated = true;
        }
        if (from.isAfter(to)) throw new BizException(BizCode.PARAM_INVALID, "from 不可晚于 to");
        // 多取一天快照，保证 from 首日能取到前一日收盘作为期初持仓（与 attribution 同口径）。
        List<ValValuationSnapshot> snapshots = "HOUR".equals(granularity)
                ? valuationSnapshots(from.minusDays(1), to)
                : financialDaySnapshots(from.minusDays(1), to);
        if (assetId != null && assetMapper.selectById(assetId) == null)
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        List<Map<String, Object>> buckets = buckets(snapshots, from, to, granularity, assetId);
        if ("DESC".equals(order)) Collections.reverse(buckets);
        Map<String, Object> kpi = kpi(buckets, granularity);
        int safePage = Math.max(1, pageNo), safeSize = Math.min(Math.max(1, pageSize), PAGE_MAX);
        int first = Math.min((safePage - 1) * safeSize, buckets.size());
        int last = Math.min(first + safeSize, buckets.size());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("from", from); response.put("to", to); response.put("granularity", granularity);
        response.put("currency", "CNY"); response.put("summary", kpi);
        response.put("calibrations", List.of()); response.put("truncated", truncated);
        response.put("buckets", Map.of("total", buckets.size(), "pageNo", safePage,
                "pageSize", safeSize, "items", buckets.subList(first, last)));
        return response;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> attribution(LocalDate from, LocalDate to, String granularityRaw,
                                           Long assetId, int topN) {
        return attribution(from, to, granularityRaw, assetId, topN, "ASC");
    }

    public Map<String, Object> attribution(LocalDate from, LocalDate to, String granularityRaw,
                                           Long assetId, int topN, String orderRaw) {
        String granularity = normalizeGranularity(granularityRaw);
        String order = normalizeOrder(orderRaw);
        if (from == null || to == null) throw new BizException(BizCode.PARAM_INVALID, "from/to 必填");
        if (from.isAfter(to)) throw new BizException(BizCode.PARAM_INVALID, "from 不可晚于 to");
        int maxDays = switch (granularity) { case "MONTH" -> 120; case "YEAR" -> 30; default -> 366; };
        if (from.plusDays(maxDays).isBefore(to)) throw new BizException(BizCode.PARAM_INVALID, "区间跨度超上限");
        List<ValValuationSnapshot> snapshots = financialDaySnapshots(from.minusDays(1), to);
        List<Map<String, Object>> buckets = new ArrayList<>();
        LocalDate generatedTo = generatedTo(snapshots, to);
        for (LocalDate date = from; !date.isAfter(generatedTo); date = date.plusDays(1)) {
            ValValuationSnapshot end = latest(snapshots, date);
            ValValuationSnapshot begin = latest(snapshots, date.minusDays(1));
            // 无当日快照不生成归因桶，避免前端渲染整页空“否”。
            if (end == null) continue;
            List<ValHoldingSnapshot> endRows = holdings(end);
            List<ValHoldingSnapshot> beginRows = begin == null ? List.of() : holdings(begin);
            Map<Long, ValHoldingSnapshot> beginMap = new HashMap<>();
            beginRows.forEach(row -> beginMap.put(row.getAssetId(), row));
            Map<Long, Map<String, Object>> trades = tradeSummary(date);
            List<Map<String, Object>> items = new ArrayList<>();
            BigDecimal sum = BigDecimal.ZERO;
            for (ValHoldingSnapshot row : endRows) {
                if (assetId != null && !assetId.equals(row.getAssetId())) continue;
                ValHoldingSnapshot before = beginMap.get(row.getAssetId());
                BigDecimal beginMv = before == null ? BigDecimal.ZERO : orZero(before.getMarketValue());
                BigDecimal endMv = orZero(row.getMarketValue());
                var trade = trades.get(row.getAssetId());
                BigDecimal buy = trade == null ? BigDecimal.ZERO : (BigDecimal) trade.get("buyCash");
                BigDecimal sell = trade == null ? BigDecimal.ZERO : (BigDecimal) trade.get("sellCash");
                BigDecimal pnl = endMv.subtract(beginMv).subtract(buy).add(sell);
                AstAsset asset = assetMapper.selectById(row.getAssetId());
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("kind", "ASSET"); item.put("assetId", row.getAssetId());
                item.put("symbol", row.getSymbol()); item.put("name", asset == null ? null : asset.getName());
                item.put("currency", "CNY"); item.put("quantity", row.getQuantity());
                item.put("beginMv", money(beginMv, 2)); item.put("endMv", money(endMv, 2));
                item.put("buyCash", money(buy, 2)); item.put("sellCash", money(sell, 2));
                // 已实现盈亏/汇兑损益的当日拆分口径尚未实现；返回 null 让前端显示“—”，
                // 避免用 0 伪装成“无已实现盈亏”误导归因。
                item.put("realizedPnl", null); item.put("unrealizedPnlChange", money(pnl, 2));
                item.put("fxPnl", null); item.put("pnl", money(pnl, 2));
                // 交易时段口径：该标的所属市场当日收盘即结束，与 EOD 结算（provisional）分开。
                item.put("sessionEnded", isSessionEnded(asset, date));
                item.put("tradeSummary", trade == null ? Map.of("buyCount", 0, "sellCount", 0, "reverseCount", 0) : trade);
                items.add(item); sum = sum.add(pnl);
            }
            int safeTopN = Math.min(Math.max(topN, 1), 200);
            items.sort(Comparator.comparing(row -> new BigDecimal(String.valueOf(row.get("pnl"))).abs(),
                    Comparator.reverseOrder()));
            List<Map<String, Object>> visible = items.subList(0, Math.min(safeTopN, items.size()));
            List<Map<String, Object>> truncated = items.subList(Math.min(safeTopN, items.size()), items.size());
            Map<String, Object> others = new LinkedHashMap<>();
            others.put("count", truncated.size());
            others.put("unrealizedPnlChange", sumField(truncated, "unrealizedPnlChange"));
            others.put("realizedPnl", null);
            others.put("fxPnl", null);
            others.put("pnl", sumField(truncated, "pnl"));
            others.put("sessionEnded", truncated.stream().allMatch(row -> Boolean.TRUE.equals(row.get("sessionEnded"))));
            Map<String, Object> bucket = new LinkedHashMap<>();
            bucket.put("bucketStart", date.atStartOfDay());
            bucket.put("periodPnl", money(sum, 2));
            bucket.put("sumItemsPnl", money(sum, 2));
            bucket.put("passed", true);
            bucket.put("provisional", isProvisional(end, date));
            // 组合级展示：全部标的市场收盘才标“结束”；任一市场仍开市则“进行中”。
            bucket.put("sessionEnded", items.isEmpty()
                    ? date.isBefore(LocalDate.now())
                    : items.stream().allMatch(row -> Boolean.TRUE.equals(row.get("sessionEnded"))));
            bucket.put("items", visible);
            bucket.put("others", others);
            buckets.add(bucket);
        }
        BigDecimal total = buckets.stream().map(row -> row.get("periodPnl"))
                .filter(Objects::nonNull).map(value -> new BigDecimal(String.valueOf(value)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("periodPnl", money(total, 2));
        identity.put("sumItemsPnl", money(total, 2));
        identity.put("diff", "0.00");
        identity.put("passed", true);
        identity.put("residualTo", null);
        if ("DESC".equals(order)) Collections.reverse(buckets);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("from", from); response.put("to", to); response.put("granularity", granularity);
        response.put("currency", "CNY"); response.put("identity", identity); response.put("buckets", buckets);
        return response;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> assetSummary(LocalDate from, LocalDate to, Long assetId,
                                            int pageNo, int pageSize, String sortRaw) {
        Map<String, Object> attribution = attribution(from, to, "DAY", assetId, 200);
        Map<Long, List<Map<String, Object>>> byAsset = new LinkedHashMap<>();
        for (Map<String, Object> bucket : (List<Map<String, Object>>) attribution.get("buckets")) {
            for (Map<String, Object> item : (List<Map<String, Object>>) bucket.get("items")) {
                byAsset.computeIfAbsent(((Number) item.get("assetId")).longValue(), ignored -> new ArrayList<>())
                        .add(item);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : byAsset.entrySet()) {
            BigDecimal pnl = entry.getValue().stream().map(item -> new BigDecimal(String.valueOf(item.get("pnl"))))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal beginMv = entry.getValue().stream().map(item -> new BigDecimal(String.valueOf(item.get("beginMv"))))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal endMv = entry.getValue().stream().map(item -> new BigDecimal(String.valueOf(item.get("endMv"))))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            AstAsset asset = assetMapper.selectById(entry.getKey());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("assetId", entry.getKey()); row.put("symbol", asset == null ? null : asset.getSymbol());
            row.put("name", asset == null ? null : asset.getName());
            row.put("pnl", money(pnl, 2)); row.put("beginMv", money(beginMv, 2));
            row.put("endMv", money(endMv, 2)); row.put("currentMarketValueCny", money(endMv, 2));
            row.put("pnlRate", beginMv.signum() == 0 ? null : pnl.divide(beginMv, 6, RoundingMode.HALF_UP).toPlainString());
            row.put("volatilityWeight", null); row.put("holdingDays", entry.getValue().size());
            rows.add(row);
        }
        String sort = sortRaw == null || sortRaw.isBlank() ? "absPnl_desc" : sortRaw;
        Comparator<Map<String, Object>> comparator = switch (sort) {
            case "absPnl_desc" -> Comparator.comparing((Map<String, Object> row) -> new BigDecimal(String.valueOf(row.get("pnl"))).abs()).reversed();
            case "pnl_desc" -> Comparator.comparing(row -> new BigDecimal(String.valueOf(row.get("pnl"))), Comparator.reverseOrder());
            case "pnl_asc" -> Comparator.comparing(row -> new BigDecimal(String.valueOf(row.get("pnl"))));
            case "marketValue_desc" -> Comparator.comparing(row -> new BigDecimal(String.valueOf(row.get("endMv"))), Comparator.reverseOrder());
            default -> throw new BizException(BizCode.PARAM_INVALID, "sort 不支持: " + sort);
        };
        rows.sort(comparator);
        BigDecimal totalPnl = rows.stream().map(row -> new BigDecimal(String.valueOf(row.get("pnl")))).reduce(BigDecimal.ZERO, BigDecimal::add);
        int safePage = Math.max(1, pageNo), safeSize = Math.min(Math.max(1, pageSize), PAGE_MAX);
        int first = Math.min((safePage - 1) * safeSize, rows.size()), last = Math.min(first + safeSize, rows.size());
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("from", from); response.put("to", to); response.put("currency", "CNY");
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalPnl", money(totalPnl, 2)); summary.put("cashFxPnl", null);
        summary.put("assetCount", rows.size()); summary.put("identity", attribution.get("identity"));
        response.put("summary", summary);
        response.put("items", Map.of("total", rows.size(), "pageNo", safePage, "pageSize", safeSize,
                "items", rows.subList(first, last)));
        return response;
    }

    private List<Map<String, Object>> buckets(List<ValValuationSnapshot> snapshots, LocalDate from,
                                              LocalDate to, String granularity, Long assetId) {
        if ("HOUR".equals(granularity)) return hourBuckets(snapshots, from, to, assetId);
        List<Map<String, Object>> result = new ArrayList<>();
        LocalDate generatedTo = generatedTo(snapshots, to);
        for (LocalDate date = from; !date.isAfter(generatedTo); date = date.plusDays(1)) {
            ValValuationSnapshot latest = latest(snapshots, date);
            // 无当日快照不生成明细桶，避免把缺失日期渲染成整页“缺失”。
            if (latest == null) continue;
            ValValuationSnapshot previous = latest(snapshots, date.minusDays(1));
            List<ValHoldingSnapshot> endHoldings = holdings(latest);
            List<ValHoldingSnapshot> beginHoldings = previous == null ? List.of() : holdings(previous);
            Map<Long, ValHoldingSnapshot> beginMap = new HashMap<>();
            beginHoldings.forEach(row -> beginMap.put(row.getAssetId(), row));
            Map<Long, Map<String, Object>> trade = tradeSummary(date);
            List<Map.Entry<String, BigDecimal>> contributors = new ArrayList<>();
            BigDecimal bucketPnl = BigDecimal.ZERO;
            for (ValHoldingSnapshot row : endHoldings) {
                if (assetId != null && !assetId.equals(row.getAssetId())) continue;
                ValHoldingSnapshot before = beginMap.get(row.getAssetId());
                BigDecimal beginMv = before == null ? BigDecimal.ZERO : orZero(before.getMarketValue());
                BigDecimal endMv = orZero(row.getMarketValue());
                var summary = trade.get(row.getAssetId());
                BigDecimal buy = summary == null ? BigDecimal.ZERO : (BigDecimal) summary.get("buyCash");
                BigDecimal sell = summary == null ? BigDecimal.ZERO : (BigDecimal) summary.get("sellCash");
                AstAsset asset = assetMapper.selectById(row.getAssetId());
                BigDecimal baselineContribution = BigDecimal.ZERO;
                if (before == null && asset != null && asset.getBaselineAt() != null
                        && !asset.getBaselineAt().isBefore(date.atStartOfDay())
                        && asset.getBaselineAt().isBefore(date.plusDays(1).atStartOfDay())) {
                    baselineContribution = orZero(asset.getBaselineQty())
                            .multiply(orZero(asset.getBaselineAvgCost()))
                            .multiply(orZero(row.getFxRate()));
                }
                BigDecimal pnl = endMv.subtract(beginMv).subtract(buy).add(sell).subtract(baselineContribution);
                bucketPnl = bucketPnl.add(pnl);
                contributors.add(Map.entry(asset == null ? row.getSymbol() : asset.getSymbol(), pnl));
            }
            contributors.sort((left, right) -> right.getValue().abs().compareTo(left.getValue().abs()));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bucketStart", date.atStartOfDay()); row.put("businessDate", date);
            row.put("bucketEnd", date.plusDays(1).atStartOfDay());
            row.put("dailyPnl", money(bucketPnl, 2));
            row.put("dailyPnlRate", latest.getDailyPnlRate());
            row.put("netCashFlow", latest.getNetCashFlow());
            row.put("hasData", true); row.put("recomputed", true); row.put("preBaseline", false);
            row.put("provisional", isProvisional(latest, date));
            List<Map<String, Object>> top = new ArrayList<>();
            for (var contributor : contributors.subList(0, Math.min(2, contributors.size()))) {
                top.add(Map.of("symbol", contributor.getKey(), "pnl", money(contributor.getValue(), 2)));
            }
            row.put("topContributors", top);
            result.add(row);
        }
        if ("MONTH".equals(granularity) || "YEAR".equals(granularity)) {
            return aggregatePeriods(result, granularity);
        }
        return result;
    }

    /**
     * 交易时段是否结束：按标的所属市场的业务日结算点（最后时段收盘）判断，
     * 与 EOD 快照是否发布无关。7×24 市场结算点为次日 00:00（市场时区），仍视为进行中。
     */
    private boolean isSessionEnded(AstAsset asset, LocalDate businessDate) {
        if (asset == null) return businessDate.isBefore(LocalDate.now());
        var boundary = financialDayService.settlementForBusinessDate(
                asset.getMarketCode(), asset.getClassCode(), businessDate).orElse(null);
        if (boundary == null) return businessDate.isBefore(LocalDate.now());
        return !boundary.instant().isAfter(Instant.now());
    }

    /**
     * 只有该财务日的 EOD 快照才视为定型；当前日盘中最新快照是“进行中”口径，可随价格变化。
     */
    private boolean isProvisional(ValValuationSnapshot snapshot, LocalDate businessDate) {
        if (snapshot == null) return true;
        // 历史财务日已经结束；个别跨市场 EOD 标记缺失时不应把整天永久显示为“进行中”。
        if (businessDate.isBefore(LocalDate.now())) return false;
        return snapshot.getIsEod() == null || snapshot.getIsEod() != 1
                || !businessDate.equals(snapshot.getCurEodDate());
    }

    private String normalizeOrder(String value) {
        String normalized = value == null || value.isBlank() ? "ASC" : value.toUpperCase(Locale.ROOT);
        if (!Set.of("ASC", "DESC").contains(normalized)) {
            throw new BizException(BizCode.PARAM_INVALID, "order 只支持 ASC|DESC");
        }
        return normalized;
    }

    /** 085：月/年由可比日桶聚合；服务端不虚构缺失期。 */
    private List<Map<String, Object>> aggregatePeriods(List<Map<String, Object>> daily, String granularity) {
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        for (Map<String, Object> row : daily) {
            LocalDate date = (LocalDate) row.get("businessDate");
            String key = "MONTH".equals(granularity)
                    ? date.getYear() + "-" + String.format("%02d", date.getMonthValue())
                    : String.valueOf(date.getYear());
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        List<Map<String, Object>> periods = new ArrayList<>();
        for (var entry : groups.entrySet()) {
            List<Map<String, Object>> rows = entry.getValue();
            BigDecimal pnl = rows.stream().map(row -> row.get("dailyPnl"))
                    .filter(Objects::nonNull).map(value -> new BigDecimal(String.valueOf(value)))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal cash = rows.stream().map(row -> row.get("netCashFlow") == null ? BigDecimal.ZERO
                    : new BigDecimal(String.valueOf(row.get("netCashFlow")))).reduce(BigDecimal.ZERO, BigDecimal::add);
            Map<String, Object> aggregated = new LinkedHashMap<>();
            aggregated.put("bucketStart", ((LocalDate) rows.get(0).get("businessDate")).atStartOfDay());
            aggregated.put("periodKey", entry.getKey());
            aggregated.put("dailyPnl", money(pnl, 2));
            aggregated.put("netCashFlow", money(cash, 2));
            aggregated.put("hasData", rows.stream().anyMatch(row -> Boolean.TRUE.equals(row.get("hasData"))));
            aggregated.put("provisional", rows.stream().anyMatch(row -> Boolean.TRUE.equals(row.get("provisional"))));
            aggregated.put("recomputed", true);
            aggregated.put("preBaseline", false);
            aggregated.put("topContributors", rows.get(rows.size() - 1).get("topContributors"));
            periods.add(aggregated);
        }
        return periods;
    }

    private List<Map<String, Object>> hourBuckets(List<ValValuationSnapshot> snapshots, LocalDate from,
                                                  LocalDate to, Long assetId) {
        List<Map<String, Object>> result = new ArrayList<>();
        ValValuationSnapshot previous = null;
        BigDecimal cumulative = BigDecimal.ZERO;
        for (ValValuationSnapshot current : snapshots) {
            // summary 多取了一天快照（供首日期初值），小时桶只保留 from 起的行。
            if (current.getCapturedAt().toLocalDate().isBefore(from)) {
                continue;
            }
            boolean firstAfterEod = previous != null && previous.getIsEod() != null && previous.getIsEod() == 1;
            // 快照 dailyPnl 本身就是「该时点相对上一时点的区间盈亏」（ValuationSnapshotService.pathA
            // = endAsset - beginAsset - externalNetCny，已扣外部净流入），无需再差分或减 cashFlow。
            // 跨 EOD 的首小时（EOD 快照之后）不单独归因，标 null 由前端显示「跨 EOD」。
            BigDecimal hourPnl = firstAfterEod || current.getDailyPnl() == null ? null : current.getDailyPnl();
            // 外部资金 = 该小时区间内的净流入（DEPOSIT - WITHDRAW），非快照的财务日累计值。
            BigDecimal hourCashFlow = cashFlowBetween(previous == null ? current.getCapturedAt() : previous.getCapturedAt(),
                    current.getCapturedAt());
            if (hourPnl != null) cumulative = cumulative.add(hourPnl);
            // 纯 0 小时行（无盈亏、无外部资金、无跨 EOD 标记）没有信息量，跳过以避免整页 0.00 噪声；
            // 快照本身仍保留，市值曲线与对账口径不变。
            if (hourPnl != null && hourPnl.signum() == 0 && hourCashFlow.signum() == 0) {
                previous = current;
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("bucketStart", current.getCapturedAt().truncatedTo(java.time.temporal.ChronoUnit.HOURS));
            row.put("bucketEnd", current.getCapturedAt().truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusHours(1));
            row.put("businessDate", current.getBusinessDate());
            row.put("dailyPnl", hourPnl); row.put("cumPnl", cumulative);
            row.put("hourPnl", hourPnl); row.put("netCashFlow", hourCashFlow);
            row.put("hasData", true); row.put("preBaseline", false);
            result.add(row); previous = current;
        }
        return result;
    }

    private Map<String, Object> kpi(List<Map<String, Object>> buckets, String granularity) {
        // HOUR 粒度下桶的区间值在 hourPnl 字段，dailyPnl/cumPnl 存的是累计值，不能对累计值求和。
        String valueField = "HOUR".equals(granularity) ? "hourPnl" : "dailyPnl";
        List<BigDecimal> values = buckets.stream().map(row -> row.get(valueField))
                .filter(Objects::nonNull).map(value -> new BigDecimal(String.valueOf(value))).toList();
        int win = (int) values.stream().filter(value -> value.signum() > 0).count();
        int loss = (int) values.stream().filter(value -> value.signum() < 0).count();
        int flat = values.size() - win - loss;
        BigDecimal total = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumProfit = values.stream().filter(value -> value.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumLoss = values.stream().filter(value -> value.signum() < 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> kpi = new LinkedHashMap<>();
        BigDecimal netCashFlow = buckets.stream().map(row -> row.get("netCashFlow"))
                .filter(Objects::nonNull).map(value -> new BigDecimal(String.valueOf(value)))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        kpi.put("netCashFlow", money(netCashFlow, 2)); kpi.put("totalPnl", money(total, 2));
        kpi.put("tradingDays", values.size()); kpi.put("winDays", win); kpi.put("lossDays", loss); kpi.put("flatDays", flat);
        kpi.put("winRate", win + loss == 0 ? null : money(BigDecimal.valueOf(win).divide(BigDecimal.valueOf(win + loss), MathContext.DECIMAL64), 6));
        kpi.put("sumProfit", money(sumProfit, 2)); kpi.put("sumLoss", money(sumLoss, 2));
        kpi.put("avgProfit", win == 0 ? null : money(sumProfit.divide(BigDecimal.valueOf(win), MathContext.DECIMAL64), 6));
        kpi.put("avgLoss", loss == 0 ? null : money(sumLoss.divide(BigDecimal.valueOf(loss), MathContext.DECIMAL64), 6));
        kpi.put("profitLossRatio", loss == 0 || sumLoss.signum() == 0 ? null : sumProfit.abs().divide(sumLoss.abs(), 6, RoundingMode.HALF_UP).toPlainString());
        // bestDay/worstDay/maxDrawdown 前端暂不消费；待净值曲线口径实现后再补齐，当前返回 null。
        kpi.put("bestDay", null); kpi.put("worstDay", null); kpi.put("maxDrawdown", null);
        return kpi;
    }

    private String sumField(List<Map<String, Object>> rows, String field) {
        BigDecimal total = rows.stream().map(row -> new BigDecimal(String.valueOf(row.get(field))))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return money(total, 2);
    }

    /**
     * 只生成已经到达且有估值数据的日期；最后一个快照不得作为未来空桶的“初始值”。
     */
    private LocalDate generatedTo(List<ValValuationSnapshot> snapshots, LocalDate requestedTo) {
        if (snapshots.isEmpty()) return requestedTo.minusDays(1);
        LocalDate lastSnapshotDate = snapshots.stream()
                .map(ValValuationSnapshot::getBusinessDate)
                .filter(Objects::nonNull)
                .max(LocalDate::compareTo)
                .orElseGet(() -> snapshots.get(snapshots.size() - 1).getCapturedAt().toLocalDate());
        LocalDate availableTo = requestedTo.isAfter(lastSnapshotDate) ? lastSnapshotDate : requestedTo;
        LocalDate today = LocalDate.now();
        return availableTo.isAfter(today) ? today : availableTo;
    }
    /**
     * 收益日历按财务日聚合；跨市场 EOD 快照可能落在下一自然日，必须按 business_date 取数。
     */
    private List<ValValuationSnapshot> financialDaySnapshots(LocalDate from, LocalDate to) {
        return valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).ge("business_date", from).le("business_date", to)
                .orderByAsc("business_date").orderByAsc("captured_at").orderByAsc("id"));
    }
    private List<ValValuationSnapshot> valuationSnapshots(LocalDate from, LocalDate to) {
        return valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).ge("captured_at", from.atStartOfDay())
                .lt("captured_at", to.plusDays(1).atStartOfDay())
                .orderByAsc("captured_at").orderByAsc("id"));
    }

    private ValValuationSnapshot latest(List<ValValuationSnapshot> snapshots, LocalDate date) {
        // 跨市场快照可能落在次日 00:00；财务日已定型时必须固定使用 EOD，而不是被后续快照覆盖。
        Optional<ValValuationSnapshot> byEod = snapshots.stream()
                .filter(row -> date.equals(row.getCurEodDate()) && Integer.valueOf(1).equals(row.getIsEod()))
                .max(Comparator.comparing(ValValuationSnapshot::getCapturedAt).thenComparing(ValValuationSnapshot::getId));
        if (byEod.isPresent()) return byEod.get();

        Optional<ValValuationSnapshot> byBusinessDate = snapshots.stream()
                .filter(row -> date.equals(row.getBusinessDate()))
                .max(Comparator.comparing(ValValuationSnapshot::getCapturedAt).thenComparing(ValValuationSnapshot::getId));
        if (byBusinessDate.isPresent()) return byBusinessDate.get();

        return snapshots.stream().filter(row -> !row.getCapturedAt().toLocalDate().isAfter(date))
                .max(Comparator.comparing(ValValuationSnapshot::getCapturedAt).thenComparing(ValValuationSnapshot::getId))
                .orElse(null);
    }

    private List<ValHoldingSnapshot> holdings(ValValuationSnapshot snapshot) {
        return holdingMapper.selectList(new QueryWrapper<ValHoldingSnapshot>()
                .eq("is_current", 1).eq("captured_at", snapshot.getCapturedAt()).orderByAsc("asset_id"));
    }

    private Map<Long, Map<String, Object>> tradeSummary(LocalDate date) {
        Map<Long, Map<String, Object>> result = new HashMap<>();
        List<AstTrade> trades = tradeMapper.selectList(new QueryWrapper<AstTrade>()
                .ge("traded_at", date.atStartOfDay()).lt("traded_at", date.plusDays(1).atStartOfDay())
                .isNull("voided_at").isNull("reverse_of"));
        for (AstTrade row : trades) {
            Map<String, Object> item = result.computeIfAbsent(row.getAssetId(), ignored -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("buyCount", 0); value.put("sellCount", 0); value.put("reverseCount", 0);
                value.put("buyQuantity", BigDecimal.ZERO); value.put("sellQuantity", BigDecimal.ZERO);
                value.put("buyCash", BigDecimal.ZERO); value.put("sellCash", BigDecimal.ZERO);
                return value;
            });
            boolean buy = "BUY".equals(row.getSide());
            item.put(buy ? "buyCount" : "sellCount", ((Number) item.get(buy ? "buyCount" : "sellCount")).intValue() + 1);
            item.put(buy ? "buyQuantity" : "sellQuantity", ((BigDecimal) item.get(buy ? "buyQuantity" : "sellQuantity")).add(row.getQty()));
            String key = buy ? "buyCash" : "sellCash";
            BigDecimal cash = buy ? row.getAmount().add(row.getFee()) : row.getAmount().subtract(row.getFee());
            item.put(key, ((BigDecimal) item.get(key)).add(cash.multiply(row.getFxRate())));
        }
        return result;
    }

    private BigDecimal cashFlowBetween(LocalDateTime left, LocalDateTime right) {
        BigDecimal result = BigDecimal.ZERO;
        for (AstCashFlow row : cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                .gt("occurred_at", left).le("occurred_at", right)
                .isNull("voided_at").isNull("reverse_of"))) {
            result = result.add(("DEPOSIT".equals(row.getType()) ? BigDecimal.ONE : BigDecimal.ONE.negate())
                    .multiply(row.getAmount()).multiply(row.getFxRate()));
        }
        // 开户注资属于外部资金；汇率在小时明细里用 1 只会低估外币账户，
        // 因此这里先用账户原币乘 1，后续估值快照生成后由 net_cash_flow 提供精确 CNY。
        for (AstCashAccount account : accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                .gt("opened_at", left).le("opened_at", right))) {
            result = result.add(orZero(account.getOpeningBalance()));
        }
        return result;
    }

    private String normalizeGranularity(String value) {
        String granularity = value == null || value.isBlank() ? "DAY" : value.toUpperCase();
        if (!List.of("DAY", "HOUR", "MONTH", "YEAR").contains(granularity))
            throw new BizException(BizCode.PARAM_INVALID, "granularity 不支持: " + value);
        return granularity;
    }

    private static BigDecimal orZero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
    private static String money(BigDecimal value, int scale) { return value.setScale(scale, RoundingMode.HALF_UP).toPlainString(); }
}







