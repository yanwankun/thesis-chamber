package org.chamber.app.asset;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.chamber.app.dashboard.PnlDetailService;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.app.fx.FxRateService;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.app.market.PriceService;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;

/**
 * 067/068：持仓列表与详情。
 * 零仓位关注资产仍返回可用报价；有价与缺价状态可区分（lastPrice=null）；
 * 缺 K 线历史时 changeRate=null，不用快照顶替昨收。
 */
@Service
public class AssetQueryService {

    private final AstAssetMapper assetMapper;
    private final MktMarketMapper marketMapper;
    private final PriceService priceService;
    private final FxRateService fxRateService;
    private final PnlDetailService pnlDetailService;
    private final AstTradeMapper tradeMapper;
    private final MktKlineMapper klineMapper;
    private final TradingSessionRegistry sessions;

    public AssetQueryService(AstAssetMapper assetMapper,
                             MktMarketMapper marketMapper,
                             PriceService priceService,
                             FxRateService fxRateService,
                             PnlDetailService pnlDetailService,
                             AstTradeMapper tradeMapper,
                             MktKlineMapper klineMapper,
                             TradingSessionRegistry sessions) {
        this.assetMapper = assetMapper;
        this.marketMapper = marketMapper;
        this.priceService = priceService;
        this.fxRateService = fxRateService;
        this.pnlDetailService = pnlDetailService;
        this.tradeMapper = tradeMapper;
        this.klineMapper = klineMapper;
        this.sessions = sessions;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String keyword, String type, String holding, String status,
                                    String sort, int pageNo, int pageSize) {
        return list(keyword, type, holding, status, sort, pageNo, pageSize, null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String keyword, String type, String holding, String status,
                                    String sort, int pageNo, int pageSize, String include) {
        List<AstAsset> assets = assetMapper.selectList(new QueryWrapper<AstAsset>().orderByAsc("id"));
        LocalDateTime asOf = LocalDateTime.now();
        List<PositionView> views = new ArrayList<>();
        Set<Long> tradedAssetIds = "RELATED".equalsIgnoreCase(holding) ? tradedAssetIds() : Set.of();
        for (AstAsset asset : assets) {
            if (!matchesStatus(asset, status) || !matchesType(asset, type)
                    || !matchesHolding(asset, holding, tradedAssetIds.contains(asset.getId()))) {
                continue;
            }
            if (keyword != null && !keyword.isBlank()) {
                String needle = keyword.trim().toLowerCase(Locale.ROOT);
                boolean hit = (asset.getName() != null && asset.getName().toLowerCase(Locale.ROOT).contains(needle))
                        || asset.getSymbol().toLowerCase(Locale.ROOT).contains(needle);
                if (!hit) {
                    continue;
                }
            }
            PositionView view = view(asset, asOf);
            if ("HOLDING".equalsIgnoreCase(holding)
                    && (view.quantity().signum() <= 0
                    || (view.marketValueCny() != null && view.marketValueCny().signum() == 0))) {
                continue;
            }
            views.add(view);
        }
        sortViews(views, sort);

        BigDecimal totalFloating = views.stream()
                .map(PositionView::floatingPnlCny)
                .filter(value -> value != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalRealized = views.stream()
                .map(PositionView::realizedPnlCny)
                .filter(value -> value != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        long holdingCount = views.stream().filter(item -> item.quantity().signum() > 0).count();
        long watchCount = views.size() - holdingCount;
        long staleCount = views.stream().filter(PositionView::stale).count();

        int total = views.size();
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.min(Math.max(1, pageSize), 100);
        int fromIndex = Math.min((safePage - 1) * safeSize, total);
        int toIndex = Math.min(fromIndex + safeSize, total);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalFloatingPnlCny", money(totalFloating));
        summary.put("totalRealizedPnlCny", money(totalRealized));
        summary.put("holdingCount", holdingCount);
        summary.put("watchCount", watchCount);
        summary.put("staleCount", staleCount);
        summary.put("asOf", asOf);

        List<Map<String, Object>> items = new ArrayList<>();
        for (PositionView item : views.subList(fromIndex, toIndex)) {
            items.add(toItem(item));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("summary", summary);
        if (include != null && java.util.Arrays.asList(include.split(",")).contains("distribution")) {
            data.put("distribution", distribution(views, todayPnlByAsset()));
        }
        data.put("items", items);
        data.put("total", total);
        data.put("pageNo", safePage);
        data.put("pageSize", safeSize);
        return data;
    }

    /** 068：持仓详情（契约 §4.3.16-A）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(long id) {
        AstAsset asset = assetMapper.selectById(id);
        if (asset == null) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        PositionView view = view(asset, LocalDateTime.now());
        Map<String, Object> data = toItem(view);
        data.put("feedStatus", asset.getFeedStatus());
        data.put("klineAvailable", false);
        applyDailyChange(data, view);
        Map<String, Object> recentEntries = new LinkedHashMap<>();
        recentEntries.put("nextCursor", null);
        recentEntries.put("hasMore", false);
        data.put("recentEntries", recentEntries);
        return data;
    }

    private record PositionView(AstAsset asset, BigDecimal lastPrice, LocalDateTime priceAt, boolean stale,
                                BigDecimal marketValueCny, BigDecimal floatingPnlCny, BigDecimal floatingPnlRate,
                                BigDecimal realizedPnlCny) {
        BigDecimal quantity() { return asset.getQuantity() == null ? BigDecimal.ZERO : asset.getQuantity(); }
    }

    private PositionView view(AstAsset asset, LocalDateTime asOf) {
        PriceService.ResolvedPrice price = null;
        try {
            price = priceService.resolve(asset.getMarketCode(), asset.getClassCode(), asset.getSymbol(),
                    asset.getCurrency(), asOf, false);
        } catch (BizException missing) {
            // 缺价：lastPrice=null，有价与缺价状态可区分。
        }
        BigDecimal fx = resolveFx(asset);
        BigDecimal qty = asset.getQuantity() == null ? BigDecimal.ZERO : asset.getQuantity();
        BigDecimal avgCost = asset.getAvgCost() == null ? BigDecimal.ZERO : asset.getAvgCost();
        BigDecimal marketValue = null;
        BigDecimal floating = null;
        BigDecimal floatingRate = null;
        BigDecimal realizedCny = asset.getRealizedPnl() == null ? BigDecimal.ZERO
                : asset.getRealizedPnl().multiply(fx == null ? BigDecimal.ONE : fx);
        if (price != null && fx != null) {
            marketValue = price.price().multiply(qty).multiply(fx).setScale(2, RoundingMode.HALF_UP);
            floating = price.price().subtract(avgCost).multiply(qty).multiply(fx)
                    .setScale(2, RoundingMode.HALF_UP);
            if (avgCost.signum() > 0 && qty.signum() > 0) {
                floatingRate = price.price().divide(avgCost, 6, RoundingMode.HALF_UP)
                        .subtract(BigDecimal.ONE).setScale(6, RoundingMode.HALF_UP);
            }
        }
        return new PositionView(asset,
                price == null ? null : price.price(),
                price == null ? null : price.capturedAt(),
                price != null && price.stale(),
                marketValue, floating, floatingRate,
                realizedCny.setScale(2, RoundingMode.HALF_UP));
    }

    /** 081：聚合全量持仓后取前 8，其余稳定归入 OTHERS；分页不影响结果。 */
    private List<Map<String, Object>> distribution(List<PositionView> views, Map<Long, BigDecimal> todayPnl) {
        List<PositionView> holding = views.stream()
                .filter(item -> item.quantity().signum() > 0)
                // 缺价（marketValueCny=null）排在有价之后，避免 nullsLast().reversed() 把缺价排到首位。
                .sorted(Comparator.comparing(PositionView::marketValueCny,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        BigDecimal denominator = holding.stream().map(PositionView::marketValueCny)
                .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<Map<String, Object>> result = new ArrayList<>();
        int limit = Math.min(8, holding.size());
        for (PositionView item : holding.subList(0, limit)) {
            result.add(distributionItem(item, denominator, todayPnl));
        }
        if (holding.size() > limit) {
            List<PositionView> tail = holding.subList(limit, holding.size());
            BigDecimal othersMv = tail.stream().map(PositionView::marketValueCny)
                    .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal othersFloating = tail.stream().map(PositionView::floatingPnlCny)
                    .filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal othersToday = tail.stream()
                    .map(item -> todayPnl.getOrDefault(item.asset().getId(), BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("kind", "OTHERS");
            row.put("label", "其余 " + tail.size() + " 只");
            row.put("marketValueCny", othersMv.toPlainString());
            row.put("weight", denominator.signum() == 0 ? null
                    : othersMv.divide(denominator, 6, RoundingMode.HALF_UP).toPlainString());
            row.put("floatingPnlCny", othersFloating.toPlainString());
            row.put("todayPnlCny", money(othersToday));
            row.put("count", (long) tail.size());
            result.add(row);
        }
        return result;
    }

    /** 当日分项盈亏（dashboard/pnl-detail 同一口径）；估值异常时不阻塞持仓列表，前端今日列显示 —。 */
    private Map<Long, BigDecimal> todayPnlByAsset() {
        try {
            Map<String, Object> detail = pnlDetailService.detail(LocalDate.now());
            if (!(detail.get("buckets") instanceof List<?> buckets) || buckets.isEmpty()
                    || !(buckets.get(0) instanceof Map<?, ?> bucket)
                    || !(bucket.get("items") instanceof List<?> rows)) {
                return Map.of();
            }
            Map<Long, BigDecimal> result = new HashMap<>();
            for (Object entry : rows) {
                if (!(entry instanceof Map<?, ?> item) || !(item.get("assetId") instanceof Number id)
                        || item.get("pnl") == null) {
                    continue;
                }
                result.put(id.longValue(), new BigDecimal(String.valueOf(item.get("pnl"))));
            }
            return result;
        } catch (Exception unavailable) {
            return Map.of();
        }
    }

    private Map<String, Object> distributionItem(PositionView item, BigDecimal denominator, Map<Long, BigDecimal> todayPnl) {
        AstAsset asset = item.asset();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("kind", "ASSET"); row.put("assetId", asset.getId()); row.put("symbol", asset.getSymbol());
        row.put("name", asset.getName()); row.put("marketValueCny", item.marketValueCny() == null ? null : item.marketValueCny().toPlainString());
        row.put("weight", denominator.signum() == 0 || item.marketValueCny() == null ? null
                : item.marketValueCny().divide(denominator, 6, RoundingMode.HALF_UP).toPlainString());
        row.put("floatingPnlCny", item.floatingPnlCny() == null ? null : item.floatingPnlCny().toPlainString());
        BigDecimal today = todayPnl.get(asset.getId());
        row.put("todayPnlCny", today == null ? null : money(today));
        row.put("count", 1L);
        return row;
    }

    /** 总览标的候选口径：当前持仓，或存在未作废交易流水的标的。 */
    private Set<Long> tradedAssetIds() {
        return tradeMapper.selectList(new QueryWrapper<AstTrade>()
                        .select("DISTINCT asset_id")
                        .isNull("voided_at")).stream()
                .map(AstTrade::getAssetId)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
    }

    private BigDecimal resolveFx(AstAsset asset) {
        try {
            if ("CNY".equalsIgnoreCase(asset.getCurrency())) {
                return BigDecimal.ONE;
            }
            return fxRateService.resolve(asset.getCurrency(), LocalDate.now()).rate();
        } catch (BizException missing) {
            return null;
        }
    }

    private boolean matchesStatus(AstAsset asset, String status) {
        if (status == null || status.isBlank() || "ACTIVE".equalsIgnoreCase(status)) {
            return "ACTIVE".equals(asset.getStatus());
        }
        if ("ALL".equalsIgnoreCase(status)) {
            return true;
        }
        return asset.getStatus().equalsIgnoreCase(status);
    }

    private boolean matchesType(AstAsset asset, String type) {
        return type == null || type.isBlank() || asset.getType().equalsIgnoreCase(type);
    }

    private boolean matchesHolding(AstAsset asset, String holding, boolean traded) {
        BigDecimal qty = asset.getQuantity() == null ? BigDecimal.ZERO : asset.getQuantity();
        if (holding == null || holding.isBlank() || "ALL".equalsIgnoreCase(holding)) {
            return true;
        }
        if ("HOLDING".equalsIgnoreCase(holding)) {
            return qty.signum() > 0;
        }
        if ("RELATED".equalsIgnoreCase(holding)) {
            return qty.signum() > 0 || traded;
        }
        if ("WATCH".equalsIgnoreCase(holding)) {
            return qty.signum() == 0;
        }
        throw new BizException(BizCode.PARAM_INVALID, "holding 只支持 ALL|HOLDING|WATCH|RELATED");
    }

    private void sortViews(List<PositionView> views, String sort) {
        Comparator<PositionView> comparator;
        String key = sort == null || sort.isBlank() ? "marketValue_desc" : sort;
        comparator = switch (key) {
            case "marketValue_desc" -> Comparator.comparing(PositionView::marketValueCny,
                    Comparator.nullsLast(Comparator.reverseOrder()));
            case "pnlRate_desc" -> Comparator.comparing(PositionView::floatingPnlRate,
                    Comparator.nullsLast(Comparator.reverseOrder()));
            case "updatedAt_desc" -> Comparator.comparing((PositionView item) -> item.asset().getUpdatedAt(),
                    Comparator.nullsLast(Comparator.naturalOrder())).reversed();
            case "name_asc" -> Comparator.comparing(item -> item.asset().getName() == null
                    ? "" : item.asset().getName());
            default -> throw new BizException(BizCode.PARAM_INVALID, "sort 不支持: " + key);
        };
        views.sort(comparator);
    }

    private Map<String, Object> toItem(PositionView view) {
        AstAsset asset = view.asset();
        MktMarket market = marketMapper.selectById(asset.getMarketCode());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", asset.getId());
        item.put("type", asset.getType());
        item.put("symbol", asset.getSymbol());
        item.put("name", asset.getName());
        item.put("currency", asset.getCurrency());
        item.put("quantity", money6(asset.getQuantity()));
        item.put("avgCost", money6(asset.getAvgCost()));
        item.put("lastPrice", view.lastPrice() == null ? null : money6(view.lastPrice()));
        item.put("priceAt", view.priceAt());
        item.put("changeRate", null);
        item.put("marketValueCny", view.marketValueCny() == null ? null : view.marketValueCny().toPlainString());
        item.put("unit", unitOf(asset, market));
        item.put("realizedPnlCny", view.realizedPnlCny().toPlainString());
        item.put("floatingPnlCny", view.floatingPnlCny() == null ? null : view.floatingPnlCny().toPlainString());
        item.put("floatingPnlRate", view.floatingPnlRate() == null ? null : view.floatingPnlRate().toPlainString());
        item.put("stale", view.stale());
        item.put("status", asset.getStatus());
        item.put("sessionOpen", resolveSessionOpen(asset));
        item.put("status", asset.getStatus());
        return item;
    }

    /**
     * 日涨跌幅：与目录/收藏口径一致，基准为今天之前的最近已收盘 1D K 线 close。
     * 缺 K 线历史时 changeRate 保持 null，不用旧快照顶替昨收。
     */
    private void applyDailyChange(Map<String, Object> data, PositionView view) {
        AstAsset asset = view.asset();
        MktKline previousDay = previousDailyClose(asset);
        if (previousDay == null) {
            return;
        }
        data.put("prevClose", money6(previousDay.getClose()));
        data.put("prevCloseAt", previousDay.getBucketStart());
        if (view.lastPrice() != null && previousDay.getClose().signum() > 0) {
            data.put("changeRate", view.lastPrice().subtract(previousDay.getClose())
                    .divide(previousDay.getClose(), 6, RoundingMode.HALF_UP)
                    .movePointRight(2)
                    .setScale(2, RoundingMode.HALF_UP)
                    .toPlainString());
        }
    }

    private MktKline previousDailyClose(AstAsset asset) {
        LocalDateTime upper = LocalDate.now().atStartOfDay();
        return klineMapper.selectOne(new QueryWrapper<MktKline>()
                .eq("market_code", asset.getMarketCode())
                .eq("symbol", asset.getSymbol())
                .eq("interval_code", "1D")
                .eq("currency", asset.getCurrency())
                .eq("closed", 1)
                .lt("bucket_start", upper)
                .orderByDesc("bucket_start")
                .last("LIMIT 1"));
    }

    private boolean resolveSessionOpen(AstAsset asset) {
        return sessions.resolve(asset.getMarketCode(), asset.getClassCode(), LocalDateTime.now()).open();
    }

    private String unitOf(AstAsset asset, MktMarket market) {
        if (market != null && market.getUnit() != null) {
            return market.getUnit();
        }
        return switch (asset.getType() == null ? "" : asset.getType()) {
            case "STOCK" -> "股";
            case "GOLD" -> "克";
            case "CRYPTO" -> "个";
            default -> "份";
        };
    }

    private static String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String money6(BigDecimal value) {
        return value == null ? "0.000000" : value.setScale(6, RoundingMode.HALF_UP).toPlainString();
    }
}




