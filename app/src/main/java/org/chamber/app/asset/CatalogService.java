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
import java.time.LocalDateTime;
import java.util.Set;
import org.chamber.app.asset.dto.CatalogResponse;
import org.chamber.app.asset.dto.DictionaryViewResponse;
import org.chamber.app.market.MktInstrument;
import org.chamber.app.market.MktInstrumentMapper;
import org.chamber.app.market.MktMarket;
import org.chamber.app.market.MktMarketMapper;
import org.chamber.app.market.PriceService;
import org.chamber.app.market.SysAssetClass;
import org.chamber.app.market.SysAssetClassMapper;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;

/** 025/026：默认目录视图与管理台只读字典视图。 */
@Service
public class CatalogService {
    private final MktInstrumentMapper instrumentMapper;
    private final MktMarketMapper marketMapper;
    private final SysAssetClassMapper classMapper;
    private final AstAssetMapper assetMapper;
    private final PriceService priceService;
    private final TradingSessionRegistry sessions;

    public CatalogService(MktInstrumentMapper instrumentMapper,
                          MktMarketMapper marketMapper,
                          SysAssetClassMapper classMapper,
                          AstAssetMapper assetMapper,
                          PriceService priceService,
                          TradingSessionRegistry sessions) {
        this.instrumentMapper = instrumentMapper;
        this.marketMapper = marketMapper;
        this.classMapper = classMapper;
        this.assetMapper = assetMapper;
        this.priceService = priceService;
        this.sessions = sessions;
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
        return defaultView(userId, q, type, state, null, pageNo, pageSize);
    }

    public CatalogResponse defaultView(long userId, String q, String type, String state,
                                       String feedStatus, int pageNo, int pageSize) {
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

        Map<String, AstAsset> owned = new HashMap<>();
        assetMapper.selectList(new QueryWrapper<AstAsset>().eq("status", "ACTIVE"))
                .forEach(asset -> owned.put(key(asset.getMarketCode(), asset.getSymbol()), asset));

        record Row(CatalogResponse.CatalogItem item, int order, Integer sortNo, String symbol) {}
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
            rows.add(new Row(toItem(market, instrument, asset, derived, false), order(derived),
                    instrument.getSortNo(), instrument.getSymbol()));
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
            rows.add(new Row(toItem(market, null, asset, "IN_USE", true), 0, Integer.MAX_VALUE, asset.getSymbol()));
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
                .sorted(Comparator.<Row>comparingInt(Row::order).thenComparing(row -> row.sortNo())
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
                .map(this::withLatestPrice)
                .toList();
        return new CatalogResponse(dictionaryTypes(), items, filtered.size(),
                new CatalogResponse.CatalogCounts(inUse, available, preview, scoped.size()));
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
                null, null, null, null);
    }

    /** 只对当前页补最近有效价；allowFetch=false，缺价不阻塞目录，也不会触发外部取价。 */
    private CatalogResponse.CatalogItem withLatestPrice(CatalogResponse.CatalogItem item) {
        boolean sessionOpen = sessions.resolve(
                item.marketCode(), item.assetType(), LocalDateTime.now()).open();
        String lastPrice = null;
        String priceAt = null;
        Boolean priceStale = null;
        try {
            PriceService.ResolvedPrice price = priceService.resolve(
                    item.marketCode(), item.assetType(), item.symbol(),
                    item.currency(), LocalDateTime.now(), false);
            int scale = item.priceScale() == null ? 2 : item.priceScale();
            lastPrice = price.price().setScale(scale, RoundingMode.HALF_UP).toPlainString();
            priceAt = price.capturedAt() == null ? null : price.capturedAt().toString();
            priceStale = price.stale();
        } catch (BizException missing) {
            // 保持 null，前端显示 —；交易时段状态仍返回。
        }
        return new CatalogResponse.CatalogItem(
                item.marketCode(), item.marketName(), item.symbol(), item.name(),
                item.assetType(), item.displayType(), item.icon(), item.currency(),
                item.unit(), item.provider(), item.state(), item.assetId(),
                item.quantity(), item.feedStatus(), item.priceScale(),
                item.catalogMiss(), item.note(),
                lastPrice, priceAt, priceStale, sessionOpen);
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


