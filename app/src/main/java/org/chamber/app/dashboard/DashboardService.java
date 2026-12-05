package org.chamber.app.dashboard;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.chamber.app.asset.*;
import org.chamber.app.ledger.*;
import org.chamber.app.market.*;
import org.chamber.app.valuation.*;
import org.chamber.portfolio.shared.context.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 080：看板汇总；原币分组展示，CNY 只用于 KPI/排序，不覆盖缺价行。 */
@Service
public class DashboardService {
    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstLedgerBatchMapper batchMapper;
    private final ValValuationSnapshotMapper valuationMapper;
    private final ValHoldingSnapshotMapper holdingMapper;
    private final MktPriceSnapshotMapper priceSnapshotMapper;

    public DashboardService(AstAssetMapper assetMapper, AstCashAccountMapper accountMapper,
                            AstCashFlowMapper cashFlowMapper, AstLedgerBatchMapper batchMapper,
                            ValValuationSnapshotMapper valuationMapper,
                            ValHoldingSnapshotMapper holdingMapper,
                            MktPriceSnapshotMapper priceSnapshotMapper) {
        this.assetMapper = assetMapper; this.accountMapper = accountMapper;
        this.cashFlowMapper = cashFlowMapper; this.batchMapper = batchMapper;
        this.valuationMapper = valuationMapper; this.holdingMapper = holdingMapper;
        this.priceSnapshotMapper = priceSnapshotMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        LocalDateTime now = LocalDateTime.now();
        List<AstAsset> assets = assetMapper.selectList(new QueryWrapper<AstAsset>().eq("status", "ACTIVE").orderByAsc("id"));
        List<AstCashAccount> allAccounts = accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                .orderByAsc("currency").orderByAsc("id"));
        // 普通模式下完全排除 hidden 账户；锁定账户参与总额但单独汇总展示。
        boolean privacyMode = TenantContext.privacyMode();
        List<AstCashAccount> accounts = new ArrayList<>();
        BigDecimal lockedCny = BigDecimal.ZERO;
        List<Map<String, Object>> lockedAccounts = new ArrayList<>();
        for (AstCashAccount row : allAccounts) {
            if (Boolean.TRUE.equals(row.getHidden()) && !privacyMode) continue;
            accounts.add(row);
            if (Boolean.TRUE.equals(row.getLocked())) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", row.getId());
                item.put("accountName", row.getAccountName());
                item.put("currency", row.getCurrency());
                item.put("balance", money(row.getBalance(), 2));
                lockedAccounts.add(item);
            }
        }
        ValValuationSnapshot latest = valuationMapper.selectOne(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).orderByDesc("captured_at").orderByDesc("id").last("LIMIT 1"));
        List<ValHoldingSnapshot> holdings = latest == null ? List.of() : holdingMapper.selectList(
                new QueryWrapper<ValHoldingSnapshot>().eq("is_current", 1).eq("captured_at", latest.getCapturedAt()).orderByAsc("asset_id"));
        LocalDateTime asOf = latest == null ? now : latest.getCapturedAt();
        Map<String, BigDecimal> fxCny = parseFxCny(latest == null ? null : latest.getFxRatesCny());
        LocalDate businessDate = latest == null ? now.toLocalDate() : latest.getBusinessDate();

        // 锁定账户折 CNY 汇总（放在 fxCny 解析之后）。
        for (AstCashAccount row : accounts) {
            if (!Boolean.TRUE.equals(row.getLocked())) continue;
            java.math.BigDecimal rate = "CNY".equalsIgnoreCase(row.getCurrency())
                    ? java.math.BigDecimal.ONE : fxCny.get(row.getCurrency().toUpperCase());
            if (rate != null) lockedCny = lockedCny.add(orZero(row.getBalance()).multiply(rate));
        }

        Map<String, BigDecimal> cash = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, BigDecimal> mv = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, BigDecimal> mvCny = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, Boolean> complete = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (AstCashAccount account : accounts) cash.merge(account.getCurrency(), orZero(account.getBalance()), BigDecimal::add);

        List<String> staleAssets = new ArrayList<>();
        int succeeded = 0, carried = 0, failed = 0;
        BigDecimal holdingPnl = BigDecimal.ZERO;
        for (AstAsset asset : assets) {
            if (asset.getQuantity().signum() <= 0) continue;
            var holding = holdings.stream().filter(row -> asset.getId().equals(row.getAssetId())).findFirst().orElse(null);
            BigDecimal price = holding == null ? storedPrice(asset, asOf) : holding.getPrice();
            BigDecimal fx = holding == null ? fxToCny(fxCny, asset.getCurrency()) : orZero(holding.getFxRate());
            if (fx == null) { complete.put(asset.getCurrency(), false); continue; }
            if (price == null) { complete.put(asset.getCurrency(), false); failed++; continue; }
            boolean stale = holding != null && holding.getStale() != null && holding.getStale() == 1;
            if (stale) { carried++; staleAssets.add(asset.getMarketCode() + ":" + asset.getSymbol()); } else succeeded++;
            BigDecimal marketValue = asset.getQuantity().multiply(price);
            mv.merge(asset.getCurrency(), marketValue, BigDecimal::add);
            mvCny.merge(asset.getCurrency(), marketValue.multiply(fx), BigDecimal::add);
            complete.putIfAbsent(asset.getCurrency(), true);
            holdingPnl = holdingPnl.add(orZero(holding == null ? null : holding.getFloatingPnl()))
                    .add(orZero(asset.getRealizedPnl()).multiply(fx));
        }

        Set<String> currencies = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        currencies.addAll(cash.keySet()); currencies.addAll(mv.keySet()); currencies.addAll(complete.keySet());
        List<Map<String, Object>> values = new ArrayList<>();
        for (String currency : currencies) {
            BigDecimal cashValue = cash.getOrDefault(currency, BigDecimal.ZERO);
            BigDecimal marketValue = mv.getOrDefault(currency, BigDecimal.ZERO);
            boolean rowComplete = complete.getOrDefault(currency, Boolean.TRUE);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("currency", currency); row.put("cash", money(cashValue, 2));
            row.put("holdingValue", rowComplete ? money(marketValue, 2) : null);
            row.put("totalValue", rowComplete ? money(cashValue.add(marketValue), 2) : null);
            row.put("coverage", rowComplete ? "COMPLETE" : "INCOMPLETE");
            row.put("sortValueCny", mvCny.getOrDefault(currency, BigDecimal.ZERO));
            values.add(row);
        }
        values.sort(Comparator.comparing((Map<String, Object> row) -> (BigDecimal) row.get("sortValueCny")).reversed()
                .thenComparing(row -> String.valueOf(row.get("currency")), String.CASE_INSENSITIVE_ORDER));
values.forEach(row -> row.remove("sortValueCny"));
        boolean totalComplete = complete.values().stream().allMatch(Boolean::booleanValue);
        BigDecimal totalValueCny = BigDecimal.ZERO;
        for (BigDecimal value : mvCny.values()) totalValueCny = totalValueCny.add(value);
        for (Map.Entry<String, BigDecimal> entry : cash.entrySet()) {
            BigDecimal rate = fxToCny(fxCny, entry.getKey());
            if (rate == null) { totalComplete = false; break; }
            totalValueCny = totalValueCny.add(entry.getValue().multiply(rate));
        }
        String totalCny = totalComplete ? money(totalValueCny, 2) : null;
        BigDecimal netCashFlowToday = netCashFlow(businessDate.atStartOfDay(), asOf, accounts, fxCny);
        // 看板当日盈亏必须与收益归因 / 当日盈亏拆解同源：上一 EOD 以来的累计值，
        // 不能直接用最新快照的单区间切片（那只是相邻两个估值时点之间的盈亏）。
        DayPnl dayPnl = cumulativeDayPnl(latest, asOf, businessDate);
        BigDecimal dailyPnl = dayPnl.value();
        BigDecimal dailyPnlRate = null;
        if (dailyPnl != null && totalComplete) {
            BigDecimal beginAsset = totalValueCny.subtract(dailyPnl)
                    .subtract(netCashFlow(dayPnl.boundaryAt() == null ? businessDate.atStartOfDay() : dayPnl.boundaryAt(), asOf, accounts, fxCny));
            if (beginAsset.signum() != 0) {
                dailyPnlRate = dailyPnl.divide(beginAsset, MathContext.DECIMAL64)
                        .setScale(6, RoundingMode.HALF_UP);
            }
        }
        Map<String, Object> valuation = valuationStatus(latest, succeeded, carried, failed, assets.size());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("asOf", asOf); data.put("businessDate", businessDate); data.put("ledgerVersion", ledgerVersion());
        data.put("valuesByCurrency", values); data.put("netCashFlowToday", money(netCashFlowToday, 2));
        data.put("totalValueCny", totalCny);
        data.put("lockedCashCny", money(lockedCny, 2));
        data.put("lockedAccounts", lockedAccounts);
        data.put("dailyPnl", dailyPnl == null ? null : money(dailyPnl, 2));
        data.put("dailyPnlRate", dailyPnlRate == null ? null : money(dailyPnlRate, 6));
        data.put("holdingPnl", money(holdingPnl, 2)); data.put("holdingPnlRate", holdingPnlRate(holdingPnl, holdings));
        data.put("stale", !staleAssets.isEmpty()); data.put("staleAssets", staleAssets);
        data.put("reconcileStatus", latest == null ? "PASS" : latest.getReconcileStatus());
        data.put("valuation", valuation); data.put("disclaimer", "研究性输出，不构成投资建议");
        return data;
    }

    /** 快照 fx_rates_cny 为扁平 JSON（{CUR: rate}）；解析失败或缺失的币种不在结果中。 */
    private Map<String, BigDecimal> parseFxCny(String json) {
        Map<String, BigDecimal> rates = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (json == null || json.isBlank()) return rates;
        try {
            Map<?, ?> parsed = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, Map.class);
            for (Map.Entry<?, ?> entry : parsed.entrySet()) {
                try { rates.put(String.valueOf(entry.getKey()).toUpperCase(), new BigDecimal(String.valueOf(entry.getValue()))); }
                catch (NumberFormatException ignored) { }
            }
        } catch (Exception ignored) { }
        return rates;
    }

    /** 币种折 CNY 汇率：CNY 恒为 1；外币缺失返回 null，由调用方按缺价处理。 */
    private BigDecimal fxToCny(Map<String, BigDecimal> rates, String currency) {
        if (currency == null) return null;
        if ("CNY".equalsIgnoreCase(currency)) return BigDecimal.ONE;
        return rates.get(currency.toUpperCase());
    }

    private Map<String, Object> valuationStatus(ValValuationSnapshot latest, int succeeded, int carried, int failed, int expected) {
        int pending = Math.max(0, expected - succeeded - carried - failed);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("succeeded", succeeded); status.put("failed", failed); status.put("pending", pending); status.put("carried", carried);
        status.put("lastRunAt", latest == null ? null : latest.getCapturedAt());
        status.put("costMs", latest == null ? null : latest.getCostMs());
        status.put("nextValuationAt", latest == null ? null : latest.getCapturedAt().plusHours(1).truncatedTo(java.time.temporal.ChronoUnit.HOURS));
        status.put("catchupStatus", latest == null ? "IDLE" : "DONE");
        int denominator = latest == null ? expected : orZeroInt(latest.getExpectedCount());
        int actual = latest == null ? 0 : orZeroInt(latest.getValuedCount());
        BigDecimal rate = denominator == 0 ? BigDecimal.ONE : BigDecimal.valueOf(actual).divide(BigDecimal.valueOf(denominator), MathContext.DECIMAL64);
        status.put("coverage", Map.of("expected", denominator, "actual", actual, "rate", money(rate, 6)));
        return status;
    }

    private BigDecimal netCashFlow(LocalDateTime from, LocalDateTime to,
                                  List<AstCashAccount> accounts, Map<String, BigDecimal> fxCny) {
        BigDecimal result = BigDecimal.ZERO;
        for (AstCashFlow flow : cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                .ge("occurred_at", from).le("occurred_at", to)
                .isNull("voided_at").isNull("reverse_of"))) {
            result = result.add(("DEPOSIT".equals(flow.getType()) ? flow.getAmount() : flow.getAmount().negate())
                    .multiply(orZero(flow.getFxRate())));
        }
        // 账户开户注资也是外部资金流入，不属于投资收益。
        for (AstCashAccount account : accounts) {
            if (account.getOpenedAt() == null || account.getOpenedAt().isBefore(from)
                    || account.getOpenedAt().isAfter(to)) continue;
            BigDecimal rate = fxToCny(fxCny, account.getCurrency());
            if (rate == null) continue;
            result = result.add(orZero(account.getOpeningBalance()).multiply(rate));
        }
        return result;
    }

    private record DayPnl(BigDecimal value, LocalDateTime boundaryAt) { }

    /**
     * 当日盈亏 = 上一用户级 EOD 快照之后、截至当前快照的所有区间盈亏之和。
     * 快照本身的 dailyPnl 是相邻两个估值时点的切片，直接当“今日收益”会与归因拆解冲突。
     */
    private DayPnl cumulativeDayPnl(ValValuationSnapshot latest, LocalDateTime asOf, LocalDate businessDate) {
        if (latest == null) return new DayPnl(null, null);
        LocalDateTime boundaryAt = null;
        List<ValValuationSnapshot> eods = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).eq("is_eod", 1).le("captured_at", asOf)
                .orderByDesc("captured_at").orderByDesc("id").last("LIMIT 2"));
        if (!eods.isEmpty()) {
            boolean latestIsEod = latest.getIsEod() != null && latest.getIsEod() == 1;
            ValValuationSnapshot boundary = latestIsEod && eods.size() > 1 ? eods.get(1) : eods.get(0);
            boundaryAt = boundary.getCapturedAt();
        }
        QueryWrapper<ValValuationSnapshot> query = new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).le("captured_at", asOf);
        if (boundaryAt == null) query.eq("business_date", businessDate);
        else query.gt("captured_at", boundaryAt);
        BigDecimal sum = BigDecimal.ZERO;
        boolean hasValue = false;
        for (ValValuationSnapshot row : valuationMapper.selectList(query.orderByAsc("captured_at").orderByAsc("id"))) {
            if (row.getDailyPnl() == null) continue;
            sum = sum.add(row.getDailyPnl());
            hasValue = true;
        }
        if (!hasValue) return new DayPnl(latest.getDailyPnl(), boundaryAt);
        return new DayPnl(sum, boundaryAt);
    }

    private BigDecimal storedPrice(AstAsset asset, LocalDateTime asOf) {
        MktPriceSnapshot latest = priceSnapshotMapper.selectOne(new QueryWrapper<MktPriceSnapshot>()
                .eq("market_code", asset.getMarketCode()).eq("symbol", asset.getSymbol()).le("captured_at", asOf)
                .orderByDesc("captured_at").orderByDesc("id").last("LIMIT 1"));
        return latest == null ? null : latest.getPrice();
    }

    private String ledgerVersion() {
        AstLedgerBatch latest = batchMapper.selectOne(new QueryWrapper<AstLedgerBatch>()
                .isNotNull("published_version").orderByDesc("published_version").orderByDesc("id").last("LIMIT 1"));
        return latest == null ? "0" : String.valueOf(latest.getPublishedVersion());
    }

    private String holdingPnlRate(BigDecimal holdingPnl, List<ValHoldingSnapshot> holdings) {
        BigDecimal cost = holdings.stream().map(row -> orZero(row.getCostBasis())).reduce(BigDecimal.ZERO, BigDecimal::add);
        return cost.signum() == 0 ? null : holdingPnl.divide(cost, MathContext.DECIMAL64).setScale(6, RoundingMode.HALF_UP).toPlainString();
    }

    private static int orZeroInt(Integer value) { return value == null ? 0 : value; }
    private static BigDecimal orZero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
    private static String money(BigDecimal value, int scale) { return value.setScale(scale, RoundingMode.HALF_UP).toPlainString(); }
}
