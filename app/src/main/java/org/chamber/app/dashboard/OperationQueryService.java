package org.chamber.app.dashboard;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import org.chamber.app.asset.AstAsset;
import org.chamber.app.asset.AstAssetMapper;
import org.chamber.app.asset.AstCashAccount;
import org.chamber.app.asset.AstCashAccountMapper;
import org.chamber.app.ledger.AstCashFlow;
import org.chamber.app.ledger.AstCashFlowMapper;
import org.chamber.app.ledger.AstTrade;
import org.chamber.app.ledger.AstTradeMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 082/083：曲线和今日账目的有效操作标记，默认屏蔽红冲，最多最近 500 条。 */
@Service
public class OperationQueryService {
    private static final int MAX_ITEMS = 500;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;

    public OperationQueryService(AstTradeMapper tradeMapper, AstCashFlowMapper cashFlowMapper,
                                 AstAssetMapper assetMapper, AstCashAccountMapper accountMapper) {
        this.tradeMapper = tradeMapper; this.cashFlowMapper = cashFlowMapper;
        this.assetMapper = assetMapper; this.accountMapper = accountMapper;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> query(LocalDate from, LocalDate to, String granularity, Long assetId,
                                     String bucketMode, String interval, String types, Long accountId) {
        LocalDateTime upper = (to == null ? LocalDate.now() : to).plusDays(1).atStartOfDay();
        LocalDateTime lower = (from == null ? LocalDate.now().minusDays(30) : from).atStartOfDay();
        if (lower.isAfter(upper)) throw new BizException(BizCode.PARAM_INVALID, "from 不可晚于 to");
        boolean kline = "KLINE".equals(bucketMode == null ? "VALUATION" : bucketMode.toUpperCase());
        String normalizedGranularity = kline ? null : normalizeGranularity(granularity);
        String normalizedInterval = kline ? normalizeInterval(interval) : null;
        if (kline && assetId == null) throw new BizException(BizCode.PARAM_INVALID, "bucketMode=KLINE 必传 assetId");
        Set<String> kinds = parseTypes(types, kline);
        List<Map<String, Object>> all = new ArrayList<>();
        boolean includeTrade = kinds.contains("BUY") || kinds.contains("SELL") || kinds.contains("OPEN") || kinds.contains("REVERSE");
        if (includeTrade) for (AstTrade row : trades(assetId, accountId, lower, upper)) all.add(tradeItem(row, kline, normalizedGranularity, normalizedInterval));
        boolean includeFlow = kinds.contains("DEPOSIT") || kinds.contains("WITHDRAW");
        if (includeFlow && assetId == null) for (AstCashFlow row : flows(accountId, lower, upper)) all.add(flowItem(row, kline, normalizedGranularity));
        all.sort(Comparator.comparing((Map<String, Object> row) -> (LocalDateTime) row.get("occurredAt")).reversed()
                .thenComparing(row -> String.valueOf(row.get("entryId")), Comparator.reverseOrder()));
        boolean truncated = all.size() > MAX_ITEMS;
        List<Map<String, Object>> items = truncated ? all.subList(0, MAX_ITEMS) : all;
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("items", items); response.put("total", all.size()); response.put("truncated", truncated);
        return response;
    }

    private List<AstTrade> trades(Long assetId, Long accountId, LocalDateTime lower, LocalDateTime upper) {
        QueryWrapper<AstTrade> wrapper = new QueryWrapper<AstTrade>()
                .ge("traded_at", lower).lt("traded_at", upper)
                .isNull("voided_at").isNull("reverse_of").orderByDesc("traded_at").orderByDesc("id");
        if (assetId != null) wrapper.eq("asset_id", assetId);
        if (accountId != null) wrapper.eq("cash_account_id", accountId);
        return tradeMapper.selectList(wrapper);
    }

    private List<AstCashFlow> flows(Long accountId, LocalDateTime lower, LocalDateTime upper) {
        QueryWrapper<AstCashFlow> wrapper = new QueryWrapper<AstCashFlow>()
                .ge("occurred_at", lower).lt("occurred_at", upper)
                .isNull("voided_at").isNull("reverse_of").orderByDesc("occurred_at").orderByDesc("id");
        if (accountId != null) wrapper.eq("cash_account_id", accountId);
        return cashFlowMapper.selectList(wrapper);
    }

    private Map<String, Object> tradeItem(AstTrade row, boolean kline, String granularity, String interval) {
        AstAsset asset = assetMapper.selectById(row.getAssetId());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", "T" + row.getId()); item.put("entryId", row.getId()); item.put("source", "TRADE");
        item.put("kind", row.getSide()); item.put("occurredAt", row.getTradedAt());
        item.put("bucketStart", kline && asset != null
                ? OperationBucket.klineBucket(row.getTradedAt(), interval)
                : OperationBucket.valuationBucket(row.getTradedAt(), granularity));
        item.put("assetId", row.getAssetId()); item.put("symbol", asset == null ? null : asset.getSymbol());
        item.put("name", asset == null ? null : asset.getName()); item.put("unit", asset == null ? null : unit(asset));
        item.put("qty", text(row.getQty(), 6)); item.put("price", text(row.getPrice(), 6));
        item.put("amount", text(row.getAmount(), 2)); item.put("fee", text(row.getFee(), 2));
        boolean buy = "BUY".equals(row.getSide());
        item.put("cashImpact", text(buy ? row.getAmount().add(row.getFee()).negate()
                : row.getAmount().subtract(row.getFee()), 2));
        item.put("currency", asset == null ? null : asset.getCurrency());
        item.put("amountCny", text(row.getAmount().multiply(row.getFxRate()), 2));
        item.put("note", row.getRemark());
        return item;
    }

    private Map<String, Object> flowItem(AstCashFlow row, boolean kline, String granularity) {
        AstCashAccount account = accountMapper.selectById(row.getCashAccountId());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", "F" + row.getId()); item.put("entryId", row.getId()); item.put("source", "CASH");
        item.put("kind", row.getType()); item.put("occurredAt", row.getOccurredAt());
        item.put("bucketStart", OperationBucket.valuationBucket(row.getOccurredAt(), granularity));
        item.put("assetId", null); item.put("symbol", row.getCurrency()); item.put("name", account == null ? null : account.getAccountName());
        item.put("unit", null); item.put("accountId", row.getCashAccountId());
        item.put("accountName", account == null ? null : account.getAccountName());
        item.put("qty", null); item.put("price", null);
        item.put("amount", text(row.getAmount(), 2)); item.put("fee", null);
        item.put("cashImpact", text("DEPOSIT".equals(row.getType()) ? row.getAmount() : row.getAmount().negate(), 2));
        item.put("currency", row.getCurrency()); item.put("amountCny", text(row.getAmount().multiply(row.getFxRate()), 2));
        item.put("note", row.getRemark());
        return item;
    }

    private Set<String> parseTypes(String types, boolean kline) {
        String raw = types == null || types.isBlank()
                ? (kline ? "BUY,SELL,OPEN" : "BUY,SELL,OPEN,DEPOSIT,WITHDRAW") : types;
        Set<String> result = new LinkedHashSet<>();
        for (String value : raw.split(",")) {
            String kind = value.trim().toUpperCase();
            if (!kind.isEmpty() && !Set.of("BUY", "SELL", "OPEN", "REVERSE", "DEPOSIT", "WITHDRAW").contains(kind))
                throw new BizException(BizCode.PARAM_INVALID, "types 不支持: " + kind);
            if (!kind.isEmpty()) result.add(kind);
        }
        return result;
    }

    private String normalizeGranularity(String value) {
        String granularity = value == null || value.isBlank() ? "DAY" : value.toUpperCase();
        return List.of("1H", "4H", "DAY").contains(granularity) ? granularity
                : value != null && "DAY".equalsIgnoreCase(value) ? "DAY" : granularity;
    }

    private String normalizeInterval(String value) {
        String interval = value == null || value.isBlank() ? "1D" : value.toUpperCase();
        return List.of("5M", "1H", "4H", "1D", "1M", "1Y").contains(interval) ? interval : interval;
    }

    private String unit(AstAsset asset) {
        return switch (asset.getType() == null ? "" : asset.getType()) {
            case "STOCK" -> "股"; case "GOLD" -> "克"; case "CRYPTO" -> "个"; default -> "份";
        };
    }

    private static String text(BigDecimal value, int scale) {
        return value == null ? null : value.setScale(scale, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
