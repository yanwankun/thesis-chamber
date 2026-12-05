package org.chamber.app.ledger;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstCashAccountMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstLedgerBaseline;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.dao.ledger.AstTradeRevision;
import org.chamber.dao.ledger.AstTradeRevisionMapper;

/**
 * 061/062：统一流水查询。TRADE + CASH 合并排序 (occurredAt DESC, kindRank ASC, id DESC)，
 * 混合方向 keyset 游标分页（base64url "millis|rank|id"），列表与详情共用行映射。
 */
@Service
public class LedgerEntryQueryService {
    private static final int RANK_TRADE = 0;
    private static final int RANK_CASH = 1;
    /** 开户注资是账户期初的只读读模型，id 取负账户 ID，避免与现金流水主键冲突。 */
    private static final int RANK_OPENING = 2;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstTradeRevisionMapper revisionMapper;
    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;
    private final LedgerPublishService publishService;

    public LedgerEntryQueryService(AstTradeMapper tradeMapper,
                                   AstCashFlowMapper cashFlowMapper,
                                   AstTradeRevisionMapper revisionMapper,
                                   AstAssetMapper assetMapper,
                                   AstCashAccountMapper accountMapper,
                                   LedgerPublishService publishService) {
        this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper;
        this.revisionMapper = revisionMapper;
        this.assetMapper = assetMapper;
        this.accountMapper = accountMapper;
        this.publishService = publishService;
    }

    /** 列表行展示模型；金额为原币，amountCny 按行落库汇率折算。 */
    public record EntryRow(Long id, int rank, String source, String kind, LocalDateTime occurredAt,
                           Long assetId, String symbol, String name, String unit,
                           BigDecimal quantity, BigDecimal price, String currency,
                           BigDecimal fee, BigDecimal amount, BigDecimal amountCny, BigDecimal cashImpact, BigDecimal fxRate,
                           LocalDate fxRateDate, String fxRateMode, BigDecimal cashBalanceAfter,
                           BigDecimal realizedPnl, Long accountId, String accountName,
                           String note, boolean canAmend, boolean canVoid,
                           Long reverseOf, LocalDateTime voidedAt, Integer revisionNo, boolean balanceAfterHistorical) {

        String cursorValue() {
            long millis = occurredAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            return millis + "|" + rank + "|" + id;
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String types, Long assetId, Long accountId,
                                    LocalDate from, LocalDate to, Integer limit,
                                    String cursor, String direction) {
        long userId = TenantContext.requireUserId();
        if (assetId != null && accountId != null) {
            throw new BizException(BizCode.PARAM_INVALID, "assetId 与 accountId 不可同时传");
        }
        if (assetId != null && ownedAsset(userId, assetId) == null) {
            throw new BizException(BizCode.NOT_FOUND, "标的不存在");
        }
        if (accountId != null && ownedAccount(userId, accountId) == null) {
            throw new BizException(BizCode.NOT_FOUND, "账户不存在");
        }
        if (limit != null && (limit < 1 || limit > MAX_LIMIT)) {
            throw new BizException(BizCode.PARAM_INVALID, "limit 必须在 1～100 之间");
        }
        if (!"next".equalsIgnoreCase(direction) && !"prev".equalsIgnoreCase(direction)) {
            throw new BizException(BizCode.PARAM_INVALID, "direction 只允许 next/prev");
        }
        if ("prev".equalsIgnoreCase(direction) && (cursor == null || cursor.isBlank())) {
            throw new BizException(BizCode.PARAM_INVALID, "上一页需要 cursor");
        }
        int pageSize = limit == null ? DEFAULT_LIMIT : limit;
        Set<String> kindFilter = parseTypes(types);
        LocalDate safeTo = to == null ? LocalDate.now() : to;
        LocalDate safeFrom = from == null ? safeTo.minusDays(365) : from;
        if (safeFrom.isAfter(safeTo)) {
            throw new BizException(BizCode.PARAM_INVALID, "from 不可晚于 to");
        }
        LocalDateTime lower = safeFrom.atStartOfDay();
        LocalDateTime upper = safeTo.plusDays(1).atStartOfDay();

        Cursor decoded = cursor == null || cursor.isBlank() ? null : Cursor.decode(cursor);
        boolean prev = "prev".equalsIgnoreCase(direction);
        List<EntryRow> trades = accountId == null
                ? queryTrades(kindFilter, userId, assetId, lower, upper, decoded, prev, pageSize + 1) : List.of();
        List<EntryRow> flows = assetId == null
                ? queryFlows(kindFilter, userId, accountId, lower, upper, decoded, prev, pageSize + 1) : List.of();
        List<EntryRow> openings = assetId == null
                ? queryOpenings(kindFilter, userId, accountId, lower, upper, decoded, prev, pageSize + 1) : List.of();

        Set<Long> hidden = hiddenAccountIds(userId);
        List<EntryRow> merged = new ArrayList<>(filterHidden(trades, hidden));
        merged.addAll(filterHidden(flows, hidden));
        merged.addAll(filterHidden(openings, hidden));
        if (prev) {
            // prev 抓取方向为升序，展示前恢复 DESC。
            merged.sort(rowOrder());
            if (merged.size() > pageSize) {
                merged = new ArrayList<>(merged.subList(merged.size() - pageSize, merged.size()));
            }
        } else {
            merged.sort(rowOrder());
            if (merged.size() > pageSize) {
                merged = new ArrayList<>(merged.subList(0, pageSize));
            }
        }
        int fetchedCount = trades.size() + flows.size() + openings.size();
        boolean hasMoreAbove = prev && fetchedCount > pageSize;
        boolean hasMore = prev ? !merged.isEmpty() : fetchedCount > pageSize;

        List<Map<String, Object>> items = new ArrayList<>();
        for (EntryRow row : merged) {
            items.add(toItem(row));
        }
        // 统一游标规则：prevCursor=页内首行（更上方边界），nextCursor=页内末行（更下方边界）。
        String nextCursor = merged.isEmpty() ? null
                : Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(merged.get(merged.size() - 1).cursorValue()
                                .getBytes(StandardCharsets.UTF_8));
        String prevCursor = (prev ? !hasMoreAbove : decoded == null) || merged.isEmpty() ? null
                : Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(merged.get(0).cursorValue().getBytes(StandardCharsets.UTF_8));
        if (!prev && merged.size() < pageSize) {
            // 不满页说明没有更多数据。
            hasMore = false;
        }

        Map<String, Object> summary = summarize(kindFilter, userId, assetId, accountId, lower, upper);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("prevCursor", prevCursor);
        data.put("nextCursor", nextCursor);
        data.put("hasMore", hasMore);
        data.put("summary", summary);
        return data;
    }

    private Comparator<EntryRow> rowOrder() {
        return Comparator.comparing((EntryRow row) -> row.occurredAt()).reversed()
                .thenComparing(EntryRow::rank)
                .thenComparing(EntryRow::id, Comparator.reverseOrder());
    }

    private AstAsset ownedAsset(long userId, Long assetId) {
        return assetMapper.selectOne(new QueryWrapper<AstAsset>()
                .eq("id", assetId).eq("user_id", userId));
    }

    private AstCashAccount ownedAccount(long userId, Long accountId) {
        return accountMapper.selectOne(new QueryWrapper<AstCashAccount>()
                .eq("id", accountId).eq("user_id", userId));
    }

    /** 普通模式下返回 hidden=true 账户 id 集合，用于过滤流水查询；私密模式下返回空集合。 */
    private Set<Long> hiddenAccountIds(long userId) {
        if (TenantContext.privacyMode()) {
            return Set.of();
        }
        Set<Long> result = new java.util.HashSet<>();
        for (AstCashAccount item : accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                .eq("user_id", userId).eq("hidden", 1))) {
            result.add(item.getId());
        }
        return result;
    }

    /** 过滤 EntryRow 中的隐藏账户记录。 */
    private List<EntryRow> filterHidden(List<EntryRow> rows, Set<Long> hidden) {
        if (hidden.isEmpty()) return rows;
        List<EntryRow> visible = new ArrayList<>();
        for (EntryRow row : rows) {
            if (row.accountId() != null && hidden.contains(row.accountId())) continue;
            visible.add(row);
        }
        return visible;
    }

    private Set<String> parseTypes(String types) {
        if (types == null || types.isBlank()) {
            return Set.of("BUY", "SELL", "OPEN", "REVERSE", "DEPOSIT", "WITHDRAW", "OPENING");
        }
        Set<String> result = new HashSet<>();
        for (String item : types.split(",")) {
            String kind = item.trim().toUpperCase();
            if (!kind.isEmpty()) {
                if (!Set.of("BUY", "SELL", "OPEN", "REVERSE", "DEPOSIT", "WITHDRAW", "OPENING").contains(kind)) {
                    throw new BizException(BizCode.PARAM_INVALID, "types 不支持: " + kind);
                }
                result.add(kind);
            }
        }
        return result;
    }

    private List<EntryRow> queryTrades(Set<String> kinds, long userId, Long assetId, LocalDateTime lower,
                                       LocalDateTime upper, Cursor cursor, boolean prev, int limit) {
        boolean wantBuy = kinds.contains("BUY");
        boolean wantSell = kinds.contains("SELL");
        boolean wantOpen = kinds.contains("OPEN");
        boolean wantReverse = kinds.contains("REVERSE");
        if (!wantBuy && !wantSell && !wantOpen && !wantReverse) {
            return List.of();
        }
        QueryWrapper<AstTrade> wrapper = new QueryWrapper<AstTrade>()
                .eq("user_id", userId)
                .ge("traded_at", lower).lt("traded_at", upper);
        if (assetId != null) {
            wrapper.eq("asset_id", assetId);
        }
        wrapper.and(w -> {
            boolean any = false;
            if (wantBuy) {
                w.or(inner -> inner.eq("side", "BUY").isNull("reverse_of"));
                any = true;
            }
            if (wantSell) {
                w.or(inner -> inner.eq("side", "SELL").isNull("reverse_of"));
                any = true;
            }
            if (wantReverse) {
                w.or(inner -> inner.isNotNull("reverse_of"));
                any = true;
            }
            if (!any) {
                w.apply("1 = 0");
            }
        });
        if (cursor != null) {
            if (prev) {
                // K(row) > K(cursor)：occurredAt > t OR (=t AND rank < k) OR (=t AND rank=k AND id > i)
                wrapper.and(w -> w
                        .gt("traded_at", cursor.localDateTime())
                        .or(inner -> inner.eq("traded_at", cursor.localDateTime())
                                .and(inner2 -> inner2
                                        .and(x -> x.lt("0", String.valueOf(cursor.rank())))
                                        .or(x -> x.eq("0", String.valueOf(cursor.rank()))
                                                .gt("id", cursor.id())))));
            } else {
                // K(row) < K(cursor)：occurredAt < t OR (=t AND rank > k) OR (=t AND rank=k AND id < i)
                wrapper.and(w -> w
                        .lt("traded_at", cursor.localDateTime())
                        .or(inner -> inner.eq("traded_at", cursor.localDateTime())
                                .and(inner2 -> inner2
                                        .and(x -> x.gt("0", String.valueOf(cursor.rank())))
                                        .or(x -> x.eq("0", String.valueOf(cursor.rank()))
                                                .lt("id", cursor.id())))));
            }
        }
        if (prev) {
            wrapper.orderByAsc("traded_at").orderByAsc("id");
        } else {
            wrapper.orderByDesc("traded_at").orderByDesc("id");
        }
        wrapper.last("LIMIT " + limit);
        List<AstTrade> rows = tradeMapper.selectList(wrapper);
        return mapTrades(rows);
    }

    private List<EntryRow> queryFlows(Set<String> kinds, long userId, Long accountId, LocalDateTime lower,
                                      LocalDateTime upper, Cursor cursor, boolean prev, int limit) {
        boolean wantDeposit = kinds.contains("DEPOSIT");
        boolean wantWithdraw = kinds.contains("WITHDRAW");
        boolean wantReverse = kinds.contains("REVERSE");
        if (!wantDeposit && !wantWithdraw && !wantReverse) {
            return List.of();
        }
        QueryWrapper<AstCashFlow> wrapper = new QueryWrapper<AstCashFlow>()
                .eq("user_id", userId)
                .ge("occurred_at", lower).lt("occurred_at", upper);
        if (accountId != null) {
            wrapper.eq("cash_account_id", accountId);
        }
        wrapper.and(w -> {
            boolean any = false;
            if (wantDeposit) {
                w.or(inner -> inner.eq("type", "DEPOSIT").isNull("reverse_of"));
                any = true;
            }
            if (wantWithdraw) {
                w.or(inner -> inner.eq("type", "WITHDRAW").isNull("reverse_of"));
                any = true;
            }
            if (wantReverse) {
                w.or(inner -> inner.isNotNull("reverse_of"));
                any = true;
            }
            if (!any) {
                w.apply("1 = 0");
            }
        });
        if (cursor != null) {
            LocalDateTime t = cursor.localDateTime();
            if (prev) {
                // CASH rank=1：occurredAt > t OR (=t AND k=1 AND id > i)
                wrapper.and(w -> w
                        .gt("occurred_at", t)
                        .or(inner -> inner.eq("occurred_at", t)
                                .and(x -> x.eq("1", String.valueOf(cursor.rank())).gt("id", cursor.id()))));
            } else {
                // CASH rank=1：occurredAt < t OR (=t AND rank>k) OR (=t AND rank=k AND id < i)
                wrapper.and(w -> w
                        .lt("occurred_at", t)
                        .or(inner -> inner.eq("occurred_at", t)
                                .and(x -> x.gt("1", String.valueOf(cursor.rank()))))
                        .or(inner -> inner.eq("occurred_at", t)
                                .and(x -> x.eq("1", String.valueOf(cursor.rank())).lt("id", cursor.id()))));
            }
        }
        if (prev) {
            wrapper.orderByAsc("occurred_at").orderByAsc("id");
        } else {
            wrapper.orderByDesc("occurred_at").orderByDesc("id");
        }
        wrapper.last("LIMIT " + limit);
        List<AstCashFlow> rows = cashFlowMapper.selectList(wrapper);
        return mapFlows(rows);
    }

    /** 开户注资行只做展示；金额与汇率来自账户期初字段，不改 ast_cash_flow。 */
    private List<EntryRow> queryOpenings(Set<String> kinds, long userId, Long accountId, LocalDateTime lower,
                                         LocalDateTime upper, Cursor cursor, boolean prev, int limit) {
        if (!kinds.contains("OPENING")) {
            return List.of();
        }
        QueryWrapper<AstCashAccount> wrapper = new QueryWrapper<AstCashAccount>()
                .eq("user_id", userId)
                .gt("opening_balance", BigDecimal.ZERO)
                .ge("opened_at", lower).lt("opened_at", upper);
        if (accountId != null) {
            wrapper.eq("id", accountId);
        }
        if (cursor != null) {
            LocalDateTime t = cursor.localDateTime();
            if (prev) {
                wrapper.and(w -> w
                        .gt("opened_at", t)
                        .or(inner -> inner.eq("opened_at", t).lt("id", -cursor.id())));
            } else {
                wrapper.and(w -> w
                        .lt("opened_at", t)
                        .or(inner -> inner.eq("opened_at", t).gt("id", -cursor.id())));
            }
        }
        if (prev) {
            wrapper.orderByAsc("opened_at").orderByAsc("id");
        } else {
            wrapper.orderByDesc("opened_at").orderByDesc("id");
        }
        wrapper.last("LIMIT " + limit);
        return mapOpeningAccounts(accountMapper.selectList(wrapper));
    }

    private List<EntryRow> mapOpeningAccounts(List<AstCashAccount> rows) {
        List<EntryRow> result = new ArrayList<>();
        for (AstCashAccount row : rows) {
            BigDecimal amount = orZero(row.getOpeningBalance());
            if (amount.signum() <= 0) {
                continue;
            }
            BigDecimal fxRate = "CNY".equalsIgnoreCase(row.getCurrency())
                    ? BigDecimal.ONE : row.getOpeningFxRate();
            BigDecimal amountCny = fxRate == null ? null
                    : amount.multiply(fxRate).setScale(2, RoundingMode.HALF_UP);
            result.add(new EntryRow(-row.getId(), RANK_OPENING, "CASH", "OPENING", row.getOpenedAt(),
                    null, "CASH", row.getAccountName(), null,
                    null, null, row.getCurrency(), null, amount, amountCny,
                    amount.setScale(2, RoundingMode.HALF_UP), fxRate, row.getOpeningFxDate(), fxRate == null ? null : "EXACT",
                    amount, null, row.getId(), row.getAccountName(), "开户注资",
                    false, false, null, null, 0, false));
        }
        return result;
    }

    private List<EntryRow> mapTrades(List<AstTrade> rows) {
        // 批量取反向行，判断 canVoid；unit/accountName 一次取齐。
        Map<Long, AstAsset> assets = new LinkedHashMap<>();
        Map<Long, AstCashAccount> accounts = new LinkedHashMap<>();
        for (AstTrade row : rows) {
            assets.computeIfAbsent(row.getAssetId(), assetMapper::selectById);
            accounts.computeIfAbsent(row.getCashAccountId(), accountMapper::selectById);
        }
        List<Long> effectiveIds = rows.stream()
                .filter(row -> row.getVoidedAt() == null && row.getReverseOf() == null)
                .map(AstTrade::getId).toList();
        Set<Long> reversedIds = effectiveIds.isEmpty() ? Set.of()
                : tradeMapper.selectList(new QueryWrapper<AstTrade>().in("reverse_of", effectiveIds))
                        .stream().map(AstTrade::getReverseOf).collect(java.util.stream.Collectors.toSet());

        List<EntryRow> result = new ArrayList<>();
        for (AstTrade row : rows) {
            AstAsset asset = assets.get(row.getAssetId());
            AstCashAccount account = accounts.get(row.getCashAccountId());
            boolean effective = row.getVoidedAt() == null && row.getReverseOf() == null;
            boolean reverse = row.getReverseOf() != null;
            String kind = reverse ? "REVERSE" : row.getSide();
            BigDecimal amount = row.getAmount();
            BigDecimal cashImpact = computeTradeCashImpact(row);
            boolean canVoid = effective && !reversedIds.contains(row.getId())
                    && row.getTradedAt().isAfter(LocalDateTime.now().minusDays(30));
            boolean canAmend = canVoid;
            result.add(new EntryRow(row.getId(), RANK_TRADE, "TRADE", kind, row.getTradedAt(),
                    row.getAssetId(), asset == null ? null : asset.getSymbol(),
                    asset == null ? null : asset.getName(),
                    asset == null ? null : unitOf(asset),
                    row.getQty(), row.getPrice(), account == null ? "CNY" : account.getCurrency(),
                    row.getFee(), amount, amount.multiply(row.getFxRate()).setScale(2, RoundingMode.HALF_UP),
                    cashImpact, row.getFxRate(), row.getFxRateDate(), row.getFxRateMode(),
                    row.getCashBalanceAfter(), row.getRealizedPnl(), row.getCashAccountId(),
                    account == null ? null : account.getAccountName(),
                    row.getRemark(), canAmend, canVoid, row.getReverseOf(),
                    row.getVoidedAt(), row.getRevisionNo(),
                    row.getVoidedAt() != null || reverse));
        }
        return result;
    }

    private List<EntryRow> mapFlows(List<AstCashFlow> rows) {
        Map<Long, AstCashAccount> accounts = new LinkedHashMap<>();
        for (AstCashFlow row : rows) {
            accounts.computeIfAbsent(row.getCashAccountId(), accountMapper::selectById);
        }
        List<EntryRow> result = new ArrayList<>();
        for (AstCashFlow row : rows) {
            AstCashAccount account = accounts.get(row.getCashAccountId());
            boolean effective = row.getVoidedAt() == null && row.getReverseOf() == null;
            boolean reverse = row.getReverseOf() != null;
            String kind = reverse ? "REVERSE" : row.getType();
            BigDecimal cashImpact = computeFlowCashImpact(row);
            boolean canVoid = effective && row.getOccurredAt().isAfter(LocalDateTime.now().minusDays(30));
            boolean canAmend = canVoid;
            result.add(new EntryRow(row.getId(), RANK_CASH, "CASH", kind, row.getOccurredAt(),
                    null, "CASH", account == null ? null : account.getAccountName(), null,
                    null, null, row.getCurrency(), null, row.getAmount(),
                    row.getAmount().multiply(row.getFxRate()).setScale(2, RoundingMode.HALF_UP),
                    cashImpact, row.getFxRate(), row.getFxRateDate(), row.getFxRateMode(),
                    row.getCashBalanceAfter(), null, row.getCashAccountId(),
                    account == null ? null : account.getAccountName(),
                    row.getRemark(), canAmend, canVoid, row.getReverseOf(),
                    row.getVoidedAt(), row.getRevisionNo(),
                    row.getVoidedAt() != null || reverse));
        }
        return result;
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /** cashImpact：买入/出金为负，卖出/入金为正，红冲取被冲行的相反数。 */
    private BigDecimal computeTradeCashImpact(AstTrade row) {
        if (row.getReverseOf() != null) {
            AstTrade original = tradeMapper.selectById(row.getReverseOf());
            return original == null ? null : computeTradeCashImpact(original).negate();
        }
        if ("OPEN".equals(row.getSide())) return BigDecimal.ZERO;
        BigDecimal sign = "BUY".equals(row.getSide()) ? BigDecimal.ONE.negate() : BigDecimal.ONE;
        BigDecimal net = "BUY".equals(row.getSide())
                ? row.getAmount().add(row.getFee()) : row.getAmount().subtract(row.getFee());
        return sign.multiply(net).setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal computeFlowCashImpact(AstCashFlow row) {
        if (row.getReverseOf() != null) {
            AstCashFlow original = cashFlowMapper.selectById(row.getReverseOf());
            return original == null ? null : computeFlowCashImpact(original).negate();
        }
        BigDecimal sign = "DEPOSIT".equals(row.getType()) ? BigDecimal.ONE : BigDecimal.ONE.negate();
        return sign.multiply(row.getAmount()).setScale(2, RoundingMode.HALF_UP);
    }

    /** 汇总由数据库计算，避免翻页时重新装载并映射整个时间窗口。 */
    private Map<String, Object> summarize(Set<String> kinds, long userId, Long assetId, Long accountId,
                                          LocalDateTime lower, LocalDateTime upper) {
        long count = 0;
        BigDecimal net = BigDecimal.ZERO;
        if (accountId == null) {
            boolean buy = kinds.contains("BUY");
            boolean sell = kinds.contains("SELL");
            boolean open = kinds.contains("OPEN");
            boolean reverse = kinds.contains("REVERSE");
            if (buy || sell || open || reverse) {
                QueryWrapper<AstTrade> query = new QueryWrapper<AstTrade>()
                        .eq("user_id", userId)
                        .select("COUNT(*) AS row_count",
                                "COALESCE(SUM(CASE WHEN voided_at IS NULL AND reverse_of IS NULL "
                                        + "THEN ROUND((CASE WHEN side = 'BUY' THEN -(amount + fee) "
                                        + "WHEN side = 'OPEN' THEN 0 ELSE amount - fee END) "
                                        + "* fx_rate, 2) ELSE 0 END), 0) AS net_impact")
                        .ge("traded_at", lower).lt("traded_at", upper);
                if (assetId != null) query.eq("asset_id", assetId);
                query.and(w -> {
                    if (buy) w.or(x -> x.eq("side", "BUY").isNull("reverse_of"));
                    if (sell) w.or(x -> x.eq("side", "SELL").isNull("reverse_of"));
                    if (open) w.or(x -> x.eq("side", "OPEN").isNull("reverse_of"));
                    if (reverse) w.or(x -> x.isNotNull("reverse_of"));
                });
                Map<String, Object> row = tradeMapper.selectMaps(query).get(0);
                count += ((Number) column(row, "row_count")).longValue();
                net = net.add(new BigDecimal(column(row, "net_impact").toString()));
            }
        }
        if (assetId == null) {
            boolean deposit = kinds.contains("DEPOSIT");
            boolean withdraw = kinds.contains("WITHDRAW");
            boolean reverse = kinds.contains("REVERSE");
            if (deposit || withdraw || reverse) {
                QueryWrapper<AstCashFlow> query = new QueryWrapper<AstCashFlow>()
                        .eq("user_id", userId)
                        .select("COUNT(*) AS row_count",
                                "COALESCE(SUM(CASE WHEN voided_at IS NULL AND reverse_of IS NULL "
                                        + "THEN ROUND((CASE WHEN type = 'DEPOSIT' THEN amount ELSE -amount END) "
                                        + "* fx_rate, 2) ELSE 0 END), 0) AS net_impact")
                        .ge("occurred_at", lower).lt("occurred_at", upper);
                if (accountId != null) query.eq("cash_account_id", accountId);
                query.and(w -> {
                    if (deposit) w.or(x -> x.eq("type", "DEPOSIT").isNull("reverse_of"));
                    if (withdraw) w.or(x -> x.eq("type", "WITHDRAW").isNull("reverse_of"));
                    if (reverse) w.or(x -> x.isNotNull("reverse_of"));
                });
                Map<String, Object> row = cashFlowMapper.selectMaps(query).get(0);
                count += ((Number) column(row, "row_count")).longValue();
                net = net.add(new BigDecimal(column(row, "net_impact").toString()));
            }
        }
        if (assetId == null && kinds.contains("OPENING")) {
            QueryWrapper<AstCashAccount> query = new QueryWrapper<AstCashAccount>()
                    .eq("user_id", userId)
                        .select("COUNT(*) AS row_count",
                            "COALESCE(SUM(CASE WHEN currency = 'CNY' THEN ROUND(opening_balance, 2) "
                                    + "WHEN opening_fx_rate IS NOT NULL "
                                    + "THEN ROUND(opening_balance * opening_fx_rate, 2) ELSE 0 END), 0) AS net_impact")
                    .gt("opening_balance", BigDecimal.ZERO)
                    .ge("opened_at", lower).lt("opened_at", upper);
            if (accountId != null) query.eq("id", accountId);
            Map<String, Object> row = accountMapper.selectMaps(query).get(0);
            count += ((Number) column(row, "row_count")).longValue();
            net = net.add(new BigDecimal(column(row, "net_impact").toString()));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("count", count);
        summary.put("netCashImpact", net.setScale(2, RoundingMode.HALF_UP).toPlainString());
        return summary;
    }

    private Object column(Map<String, Object> row, String name) {
        return row.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .findFirst().orElseThrow().getValue();
    }

    private Map<String, Object> toItem(EntryRow row) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", row.id());
        item.put("source", row.source());
        item.put("kind", row.kind());
        item.put("occurredAt", row.occurredAt());
        item.put("assetId", row.assetId());
        item.put("symbol", row.symbol());
        item.put("name", row.name());
        item.put("unit", row.unit());
        item.put("quantity", row.quantity() == null ? null : row.quantity().setScale(6, RoundingMode.HALF_UP).toPlainString());
        item.put("price", row.price() == null ? null : row.price().setScale(6, RoundingMode.HALF_UP).toPlainString());
        item.put("currency", row.currency());
        item.put("fee", row.fee() == null ? null : row.fee().setScale(2, RoundingMode.HALF_UP).toPlainString());
        item.put("amount", row.amount() == null ? null : row.amount().setScale(2, RoundingMode.HALF_UP).toPlainString());
        item.put("amountCny", row.amountCny() == null ? null : row.amountCny().toPlainString());
        item.put("cashImpact", row.cashImpact() == null ? null : row.cashImpact().toPlainString());
        item.put("fxRateDate", row.fxRateDate());
        item.put("fxRateMode", row.fxRateMode());
        item.put("cashBalanceAfter", row.cashBalanceAfter() == null ? null : row.cashBalanceAfter().toPlainString());
        item.put("balanceAfterHistorical", row.balanceAfterHistorical());
        item.put("realizedPnl", row.realizedPnl() == null ? null : row.realizedPnl().setScale(2, RoundingMode.HALF_UP).toPlainString());
        item.put("accountId", row.accountId());
        item.put("accountName", row.accountName());
        item.put("note", row.note());
        item.put("revisionNo", row.revisionNo());
        item.put("preBaseline", beforeAnchor(row));
        item.put("canAmend", row.canAmend());
        item.put("canVoid", row.canVoid());
        item.put("reverseOf", row.reverseOf());
        item.put("voided", row.voidedAt() != null);
        item.put("voidedAt", row.voidedAt());
        item.put("reverseSide", row.reverseOf() == null ? null :
                ("TRADE".equals(row.source()) ? (row.cashImpact().signum() > 0 ? "BUY" : "SELL")
                        : (row.cashImpact().signum() > 0 ? "WITHDRAW" : "DEPOSIT")));
        return item;
    }

    /** 062：统一流水详情。 */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(String source, long id) {
        long userId = TenantContext.requireUserId();
        if (!"TRADE".equals(source) && !"CASH".equals(source)) {
            throw new BizException(BizCode.PARAM_INVALID, "source 只允许 TRADE/CASH");
        }
        EntryRow row;
        List<Map<String, Object>> revisions = new ArrayList<>();
        if ("TRADE".equals(source)) {
            AstTrade trade = tradeMapper.selectById(id);
            if (trade == null || trade.getUserId() == null || trade.getUserId() != userId) {
                throw new BizException(BizCode.NOT_FOUND, "流水不存在");
            }
            row = mapTrades(List.of(trade)).get(0);
            for (AstTradeRevision revision : revisionMapper.selectList(new QueryWrapper<AstTradeRevision>()
                    .eq("subject_type", "TRADE").eq("subject_id", id).orderByAsc("revision_no"))) {
                revisions.add(revisionView(revision));
            }
        } else if (id < 0) {
            long accountId = -id;
            AstCashAccount account = accountMapper.selectById(accountId);
            if (account == null || account.getUserId() == null || account.getUserId() != userId
                    || orZero(account.getOpeningBalance()).signum() <= 0) {
                throw new BizException(BizCode.NOT_FOUND, "流水不存在");
            }
            row = mapOpeningAccounts(List.of(account)).get(0);
        } else {
            AstCashFlow flow = cashFlowMapper.selectById(id);
            if (flow == null || flow.getUserId() == null || flow.getUserId() != userId) {
                throw new BizException(BizCode.NOT_FOUND, "流水不存在");
            }
            row = mapFlows(List.of(flow)).get(0);
            for (AstTradeRevision revision : revisionMapper.selectList(new QueryWrapper<AstTradeRevision>()
                    .eq("subject_type", "CASH_FLOW").eq("subject_id", id).orderByAsc("revision_no"))) {
                revisions.add(revisionView(revision));
            }
        }
        Map<String, Object> data = toItem(row);
        data.put("revisionNo", row.revisionNo());
        data.put("preBaseline", beforeAnchor(row));
        data.put("balanceAfterHistorical", row.balanceAfterHistorical());
        data.put("revisions", revisions);
        return data;
    }

    private Map<String, Object> revisionView(AstTradeRevision revision) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("revisionNo", revision.getRevisionNo());
        view.put("action", revision.getAction());
        view.put("changedFields", revision.getChangedFields());
        view.put("reason", revision.getReason());
        view.put("batchId", revision.getBatchId());
        view.put("createdAt", revision.getCreatedAt());
        return view;
    }

    private boolean beforeAnchor(EntryRow row) {
        if (row.assetId() != null) {
            LocalDateTime anchor = latestAnchor("POSITION", row.assetId());
            if (anchor != null && row.occurredAt().isBefore(anchor)) {
                return true;
            }
        }
        if (row.accountId() != null) {
            LocalDateTime anchor = latestAnchor("CASH", row.accountId());
            return anchor != null && row.occurredAt().isBefore(anchor);
        }
        return false;
    }

    private LocalDateTime latestAnchor(String subjectType, Long subjectId) {
        List<AstLedgerBaseline> anchors = publishService.effectiveBaselines().stream()
                .filter(item -> subjectType.equals(item.getSubjectType()) && subjectId.equals(item.getSubjectId()))
                .toList();
        return anchors.isEmpty() ? null : anchors.get(anchors.size() - 1).getBaselineAt();
    }

    private String unitOf(AstAsset asset) {
        return switch (asset.getType() == null ? "" : asset.getType()) {
            case "STOCK" -> "股";
            case "GOLD" -> "克";
            case "CRYPTO" -> "个";
            default -> "份";
        };
    }

    private String encode(long millis, int rank, long id) {
        String raw = millis + "|" + rank + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    record Cursor(long millis, int rank, long id) {
        static Cursor decode(String value) {
            String raw;
            try {
                raw = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                throw new BizException(BizCode.PARAM_INVALID, "cursor 不合法");
            }
            String[] parts = raw.split("\\|");
            if (parts.length != 3) {
                throw new BizException(BizCode.PARAM_INVALID, "cursor 不合法");
            }
            try {
                Cursor cursor = new Cursor(Long.parseLong(parts[0]), Integer.parseInt(parts[1]),
                        Long.parseLong(parts[2]));
                boolean validId = cursor.id() > 0
                        || (cursor.rank() == RANK_OPENING && cursor.id() < 0);
                if (cursor.rank() < RANK_TRADE || cursor.rank() > RANK_OPENING || !validId) {
                    throw new BizException(BizCode.PARAM_INVALID, "cursor 不合法");
                }
                return cursor;
            } catch (NumberFormatException e) {
                throw new BizException(BizCode.PARAM_INVALID, "cursor 不合法");
            }
        }

        LocalDateTime localDateTime() {
            try {
                return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), ZoneId.systemDefault());
            } catch (java.time.DateTimeException e) {
                throw new BizException(BizCode.PARAM_INVALID, "cursor 不合法");
            }
        }
    }
}

