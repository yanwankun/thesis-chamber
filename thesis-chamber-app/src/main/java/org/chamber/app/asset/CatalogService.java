package org.chamber.app.asset;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Set;
import org.chamber.app.asset.dto.CatalogOrderRequest;
import org.chamber.app.asset.dto.CatalogResponse;
import org.chamber.app.asset.dto.DictionaryViewResponse;
import org.chamber.dao.market.MktInstrument;
import org.chamber.dao.market.MktInstrumentMapper;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.app.market.PriceService;
import org.chamber.dao.market.SysAssetClass;
import org.chamber.dao.market.SysAssetClassMapper;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.asset.UsrCatalogOrderItem;
import org.chamber.dao.asset.UsrCatalogOrderItemMapper;

/** 025/026：默认目录视图与管理台只读字典视图。 */
@Service
public class CatalogService {
    private final MktInstrumentMapper instrumentMapper;
    private final MktKlineMapper klineMapper;
    private final MktMarketMapper marketMapper;
    private final SysAssetClassMapper classMapper;
    private final AstAssetMapper assetMapper;
    private final PriceService priceService;
    private final TradingSessionRegistry sessions;
    private final UsrCatalogOrderItemMapper catalogOrderMapper;

    public CatalogService(MktInstrumentMapper instrumentMapper,
                          MktKlineMapper klineMapper,
                          MktMarketMapper marketMapper,
                          SysAssetClassMapper classMapper,
                          AstAssetMapper assetMapper,
                          PriceService priceService,
                          TradingSessionRegistry sessions,
                          UsrCatalogOrderItemMapper catalogOrderMapper) {
        this.instrumentMapper = instrumentMapper;
        this.klineMapper = klineMapper;
        this.marketMapper = marketMapper;
        this.classMapper = classMapper;
        this.assetMapper = assetMapper;
        this.priceService = priceService;
        this.sessions = sessions;
        this.catalogOrderMapper = catalogOrderMapper;
    }

    public DictionaryViewResponse dictionaryView() {
        List<CatalogResponse.CatalogType> types = new ArrayList<>();
        for (SysAssetClass assetClass : classMapper.selectList(new QueryWrapper<SysAssetClass>().orderByAsc("sort_no"))) {
            List<MktMarket> markets = marketMapper.selectList(new QueryWrapper<MktMarket>()
                    .eq("class_code", assetClass.getClassCode())
                    .orderByAsc("sort_no"));
            List<CatalogResponse.CatalogMarket> marketRows = markets.stream()
                    .map(market -> toDictionaryMarket(assetClass, market))
                    .toList();
            CatalogResponse.CatalogFallback fallback = new CatalogResponse.CatalogFallback(
                    assetClass.getFallbackTimezone(), describe(assetClass.getFallbackSession(), assetClass),
                    assetClass.getFallbackSession(), fallbackSource(assetClass));
            types.add(new CatalogResponse.CatalogType(assetClass.getClassCode(), assetClass.getName(),
                    assetClass.getDefaultUnit(), assetClass.getQuoteScale(), assetClass.getQtyScale(),
                    !"PREVIEW".equals(assetClass.getState()), fallback, marketRows));
        }
        return new DictionaryViewResponse(List.copyOf(types));
    }

    public CatalogResponse defaultView(long userId, String q, String type, String state,
                                       int pageNo, int pageSize) {
        return defaultView(userId, q, type, state, null, null, pageNo, pageSize);
    }

    public CatalogResponse defaultView(long userId, String q, String type, String state,
                                       String feedStatus, int pageNo, int pageSize) {
        return defaultView(userId, q, type, state, feedStatus, null, pageNo, pageSize);
    }

    public CatalogResponse defaultView(long userId, String q, String type, String state,
                                       String feedStatus, String sessionStatus,
                                       int pageNo, int pageSize) {
        Map<String, Integer> customOrder = persistedCatalogOrder(userId);
        String normalizedType = normalizeOptional(type);
        if (normalizedType != null && sessions.assetClass(normalizedType).isEmpty()) {
            throw new BizException(BizCode.PARAM_INVALID, "type 不支持: " + type);
        }
        String normalizedState = state == null || state.isBlank() || "ALL".equalsIgnoreCase(state)
                ? "ALL" : state.toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "IN_USE", "AVAILABLE", "PREVIEW").contains(normalizedState)) {
            throw new BizException(BizCode.PARAM_INVALID, "state 只支持 ALL|IN_USE|AVAILABLE|PREVIEW");
        }
        String normalizedFeed = feedStatus == null || feedStatus.isBlank() || "ALL".equalsIgnoreCase(feedStatus)
                ? "ALL" : feedStatus.toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "ACTIVE", "PAUSED", "DISABLED").contains(normalizedFeed)) {
            throw new BizException(BizCode.PARAM_INVALID,
                    "feedStatus 只支持 ALL|ACTIVE|PAUSED|DISABLED");
        }
        String normalizedSession = sessionStatus == null || sessionStatus.isBlank()
                || "ALL".equalsIgnoreCase(sessionStatus)
                ? "ALL" : sessionStatus.toUpperCase(Locale.ROOT);
        if (!Set.of("ALL", "OPEN", "CLOSED").contains(normalizedSession)) {
            throw new BizException(BizCode.PARAM_INVALID,
                    "sessionStatus 只支持 ALL|OPEN|CLOSED");
        }
        LocalDateTime viewTime = LocalDateTime.now();

        Map<String, AstAsset> owned = new HashMap<>();
        assetMapper.selectList(new QueryWrapper<AstAsset>().eq("status", "ACTIVE"))
                .forEach(asset -> owned.put(key(asset.getMarketCode(), asset.getSymbol()), asset));

        record Row(CatalogResponse.CatalogItem item, int order, Integer sortNo, String symbol,
                   boolean sessionOpen) {}
        List<Row> rows = new ArrayList<>();

        // 目录行是默认主数据；enabled=0 不再作为候选，但活跃用户资产缺失目录时仍回显 catalogMiss。
        for (MktInstrument instrument : instrumentMapper.selectList(new QueryWrapper<MktInstrument>().orderByAsc("sort_no"))) {
            if (instrument.getEnabled() != 1) {
                continue;
            }
            MktMarket market = marketMapper.selectById(instrument.getMarketCode());
            if (market == null) {
                continue;
            }
            String derived = deriveState(owned, market, instrument.getState(), instrument.getMarketCode(), instrument.getSymbol());
            AstAsset asset = owned.get(key(instrument.getMarketCode(), instrument.getSymbol()));
            boolean sessionOpen = sessions.resolve(
                    instrument.getMarketCode(), instrument.getAssetType(), viewTime).open();
            rows.add(new Row(toItem(market, instrument, asset, derived, false), order(derived),
                    instrument.getSortNo(), instrument.getSymbol(), sessionOpen));
        }
        Set<String> catalogKeys = new HashSet<>();
        instrumentMapper.selectList(null).forEach(item -> catalogKeys.add(key(item.getMarketCode(), item.getSymbol())));
        for (AstAsset asset : owned.values()) {
            if (catalogKeys.contains(key(asset.getMarketCode(), asset.getSymbol()))) {
                continue;
            }
            MktMarket market = marketMapper.selectById(asset.getMarketCode());
            if (market == null) {
                continue;
            }
            boolean sessionOpen = sessions.resolve(
                    asset.getMarketCode(), market.getClassCode(), viewTime).open();
            rows.add(new Row(toItem(market, null, asset, "IN_USE", true), 0, Integer.MAX_VALUE,
                    asset.getSymbol(), sessionOpen));
        }

        String keyword = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<Row> scoped = rows.stream()
                .filter(row -> normalizedType == null || row.item().assetType().equals(normalizedType))
                .filter(row -> keyword.isEmpty()
                        || row.item().symbol().toLowerCase(Locale.ROOT).contains(keyword)
                        || row.item().name().toLowerCase(Locale.ROOT).contains(keyword))
                .toList();
        List<Row> filtered = scoped.stream()
                .filter(row -> "ALL".equals(normalizedState) || row.item().state().equals(normalizedState))
                .filter(row -> "ALL".equals(normalizedFeed)
                        || Objects.equals(row.item().feedStatus(), normalizedFeed))
                .filter(row -> "ALL".equals(normalizedSession)
                        || ("OPEN".equals(normalizedSession) ? row.sessionOpen() : !row.sessionOpen()))
                .sorted(Comparator
                        .comparing((Row row) -> row.sessionOpen(), Comparator.reverseOrder())
                        .thenComparing(row -> customOrder.getOrDefault(orderKey(row.item()), Integer.MAX_VALUE))
                        .thenComparingInt(Row::order)
                        .thenComparing(row -> row.sortNo(), Comparator.naturalOrder())
                        .thenComparing(row -> row.symbol()))
                .toList();

        // 三态事实条只随关键词 / 类型收窄，不随准入、采集状态和翻页变化。
        long inUse = scoped.stream().filter(row -> "IN_USE".equals(row.item().state())).count();
        long available = scoped.stream().filter(row -> "AVAILABLE".equals(row.item().state())).count();
        long preview = scoped.stream().filter(row -> "PREVIEW".equals(row.item().state())).count();
        int from = Math.min((pageNo - 1) * pageSize, filtered.size());
        int to = Math.min(from + pageSize, filtered.size());
        List<CatalogResponse.CatalogItem> items = filtered.subList(from, to).stream()
                .map(Row::item)
                .map(item -> withLatestPrice(item, viewTime))
                .toList();
        List<String> orderKeys = persistedCatalogOrderKeys(userId);
        return new CatalogResponse(dictionaryTypes(), items, filtered.size(),
                new CatalogResponse.CatalogCounts(inUse, available, preview, scoped.size()), orderKeys);
    }

    /** 覆盖保存用户目录顺序；旧记录未出现在请求中时自然移除。 */
    @Transactional
    public List<String> saveOrder(long userId, CatalogOrderRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new BizException(BizCode.PARAM_INVALID, "items 不能为空");
        }
        if (request.items().size() > 500) {
            throw new BizException(BizCode.PARAM_INVALID, "orderKeys 数量超限");
        }
        Set<String> unique = new HashSet<>();
        List<UsrCatalogOrderItem> rows = new ArrayList<>();
        for (CatalogOrderRequest.Member member : request.items()) {
            String market = member == null || member.marketCode() == null ? "" : member.marketCode().trim();
            String symbol = member == null || member.symbol() == null ? "" : member.symbol().trim();
            if (market.isEmpty() || symbol.isEmpty() || market.length() > 16 || symbol.length() > 32) {
                throw new BizException(BizCode.PARAM_INVALID, "marketCode/symbol 非法");
            }
            if (marketMapper.selectById(market) == null) {
                throw new BizException(BizCode.PARAM_INVALID, "marketCode 不存在: " + market);
            }
            if (!unique.add(orderKey(market, symbol))) {
                throw new BizException(BizCode.PARAM_INVALID, "目录顺序内标的重复");
            }
            UsrCatalogOrderItem row = new UsrCatalogOrderItem();
            row.setUserId(userId);
            row.setMarketCode(market);
            row.setSymbol(symbol);
            row.setSortNo(rows.size());
            row.setCreatedAt(LocalDateTime.now());
            row.setUpdatedAt(LocalDateTime.now());
            rows.add(row);
        }
        catalogOrderMapper.delete(new QueryWrapper<UsrCatalogOrderItem>().eq("user_id", userId));
        rows.forEach(catalogOrderMapper::insert);
        return rows.stream().map(row -> orderKey(row.getMarketCode(), row.getSymbol())).toList();
    }

    private Map<String, Integer> persistedCatalogOrder(long userId) {
        List<String> keys = persistedCatalogOrderKeys(userId);
        Map<String, Integer> result = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            result.put(keys.get(i), i);
        }
        return result;
    }

    private List<String> persistedCatalogOrderKeys(long userId) {
        return catalogOrderMapper.selectList(new QueryWrapper<UsrCatalogOrderItem>()
                        .eq("user_id", userId)
                        .orderByAsc("sort_no", "id")).stream()
                .map(row -> orderKey(row.getMarketCode(), row.getSymbol()))
                .toList();
    }

    private String orderKey(CatalogResponse.CatalogItem item) {
        return orderKey(item.marketCode(), item.symbol());
    }

    private String orderKey(String marketCode, String symbol) {
        return marketCode + "/" + symbol;
    }
    private List<CatalogResponse.CatalogType> dictionaryTypes() {
        return dictionaryView().types();
    }

    private CatalogResponse.CatalogItem toItem(MktMarket market, MktInstrument instrument,
                                               AstAsset asset, String state, boolean catalogMiss) {
        boolean fromInstrument = instrument != null;
        String assetType = fromInstrument ? instrument.getAssetType() : market.getClassCode();
        String displayType = fromInstrument ? instrument.getDisplayType() : assetType;
        String symbol = fromInstrument ? instrument.getSymbol() : asset.getSymbol();
        String name = fromInstrument ? instrument.getName() : asset.getName();
        String currency = fromInstrument ? instrument.getCurrency() : asset.getCurrency();
        String provider = fromInstrument && instrument.getProvider() != null
                ? instrument.getProvider() : market.getProvider();
        String unit = fromInstrument && instrument.getUnit() != null ? instrument.getUnit()
                : market.getUnit() != null ? market.getUnit() : defaultUnit(market.getClassCode());
        Integer priceScale = market.getPriceScale() != null ? market.getPriceScale()
                : sessions.assetClass(market.getClassCode()).map(SysAssetClass::getQuoteScale).orElse(2);
        return new CatalogResponse.CatalogItem(
                market.getMarketCode(), market.getName(), symbol, name, assetType, displayType,
                icon(assetType, market.getMarketCode()), currency, unit, provider, state,
                asset == null ? null : asset.getId(), asset == null ? null : asset.getQuantity().toPlainString(),
                asset == null ? null : asset.getFeedStatus(), priceScale, catalogMiss,
                fromInstrument ? instrument.getNote() : "目录行缺失，展示回退值",
                null, null, null, null, null, null, null);
    }

    /** 只对当前页补最近有效价；allowFetch=false，缺价不阻塞目录；实时价由前端批量接口异步刷新。 */
    private CatalogResponse.CatalogItem withLatestPrice(CatalogResponse.CatalogItem item,
                                                         LocalDateTime now) {
        boolean sessionOpen = sessions.resolve(
                item.marketCode(), item.assetType(), now).open();
        String lastPrice = null;
        String priceAt = null;
        Boolean priceStale = null;
        BigDecimal latestPrice = null;
        try {
            PriceService.ResolvedPrice price = priceService.resolve(
                    item.marketCode(), item.assetType(), item.symbol(),
                    item.currency(), now, false);
            int scale = item.priceScale() == null ? 2 : item.priceScale();
            latestPrice = price.price();
            lastPrice = latestPrice.setScale(scale, RoundingMode.HALF_UP).toPlainString();
            priceAt = price.capturedAt() == null ? null : price.capturedAt().toString();
            priceStale = price.stale();
        } catch (BizException missing) {
            // 保持 null，前端显示 —；交易时段状态仍返回。
        }

        // 涨跌幅固定用上一日已收盘日 K 的 close 作为基准；缺失时前端显示 —，不用旧价冒充。
        String prevClose = null;
        String prevCloseAt = null;
        String priceChangeRate = null;
        MktKline previousDay = previousDailyClose(item, now);
        if (previousDay != null) {
            int scale = item.priceScale() == null ? 2 : item.priceScale();
            prevClose = previousDay.getClose().setScale(scale, RoundingMode.HALF_UP).toPlainString();
            prevCloseAt = previousDay.getBucketStart().toString();
            if (latestPrice != null && previousDay.getClose().signum() > 0) {
                priceChangeRate = latestPrice.subtract(previousDay.getClose())
                        .divide(previousDay.getClose(), 6, RoundingMode.HALF_UP)
                        .movePointRight(2)
                        .setScale(2, RoundingMode.HALF_UP)
                        .toPlainString();
            }
        }

        return new CatalogResponse.CatalogItem(
                item.marketCode(), item.marketName(), item.symbol(), item.name(),
                item.assetType(), item.displayType(), item.icon(), item.currency(),
                item.unit(), item.provider(), item.state(), item.assetId(),
                item.quantity(), item.feedStatus(), item.priceScale(),
                item.catalogMiss(), item.note(),
                lastPrice, priceAt, priceStale, sessionOpen,
                prevClose, prevCloseAt, priceChangeRate);
    }

    /**
     * 取基准日之前的最近已收盘 1D K 线；股票市场可覆盖周末与节假日。
     */
    private MktKline previousDailyClose(CatalogResponse.CatalogItem item, LocalDateTime at) {
        LocalDateTime upper = at.toLocalDate().atStartOfDay();
        return klineMapper.selectOne(new QueryWrapper<MktKline>()
                .eq("market_code", item.marketCode())
                .eq("symbol", item.symbol())
                .eq("interval_code", "1D")
                .eq("currency", item.currency())
                .eq("closed", 1)
                .lt("bucket_start", upper)
                .orderByDesc("bucket_start")
                .last("LIMIT 1"));
    }
    private CatalogResponse.CatalogMarket toDictionaryMarket(SysAssetClass assetClass, MktMarket market) {
        TradingSessionRegistry.ResolvedSession resolved;
        try {
            resolved = sessions.resolve(market.getMarketCode(), market.getClassCode(), java.time.Instant.now());
        } catch (RuntimeException e) {
            throw e;
        }
        String source = switch (resolved.source()) {
            case MARKET -> "MARKET";
            case ASSET_CLASS_FALLBACK -> "ASSET_CLASS";
            case FAIL_OPEN -> "FAIL_OPEN";
        };
        String display = resolved.source() == TradingSessionRegistry.Source.FAIL_OPEN
                ? resolved.description() : resolved.description();
        return new CatalogResponse.CatalogMarket(market.getMarketCode(), market.getName(),
                market.getSymbolPattern(), market.getSymbolExample(), market.getCurrency(),
                market.getProvider(), market.getTimezone(), display, market.getTradingSession(), source,
                market.getState());
    }

    private String describe(String json, SysAssetClass fallback) {
        if (json == null || json.isBlank()) {
            return "未配置时段（fail-open）";
        }
        try {
            return sessions.resolve("__unknown__", fallback.getClassCode(), java.time.Instant.now()).description();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    private String fallbackSource(SysAssetClass assetClass) {
        return assetClass.getFallbackSession() == null || assetClass.getFallbackSession().isBlank()
                ? "FAIL_OPEN" : "ASSET_CLASS";
    }

    private String defaultUnit(String classCode) {
        return sessions.assetClass(classCode).map(SysAssetClass::getDefaultUnit).orElse("份");
    }

    private String deriveState(Map<String, AstAsset> owned, MktMarket market,
                               String instrumentState, String marketCode, String symbol) {
        if (owned.containsKey(key(marketCode, symbol))) {
            return "IN_USE";
        }
        if ("PREVIEW".equals(market.getState()) || "PREVIEW".equals(instrumentState)
                || market.getEnabled() != 1) {
            return "PREVIEW";
        }
        return "AVAILABLE";
    }

    private static int order(String state) {
        return switch (state) {
            case "IN_USE" -> 0;
            case "AVAILABLE" -> 1;
            default -> 2;
        };
    }

    private static String icon(String type, String market) {
        String normalizedMarket = market.toLowerCase(Locale.ROOT).replace('_', '-');
        return type.toLowerCase(Locale.ROOT) + "-" + normalizedMarket;
    }

    private static String key(String marketCode, String symbol) {
        return marketCode + "|" + symbol;
    }

    private static String normalizeOptional(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }
}

