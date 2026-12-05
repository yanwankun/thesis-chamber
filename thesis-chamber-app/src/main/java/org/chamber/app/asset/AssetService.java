package org.chamber.app.asset;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.chamber.app.asset.dto.AssetCreateRequest;
import org.chamber.app.asset.dto.AssetResponse;
import org.chamber.app.asset.dto.AssetUpdateRequest;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;
import org.chamber.app.market.AssetKlineBackfillRequested;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktInstrument;
import org.chamber.dao.market.MktInstrumentMapper;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.domain.shared.context.TenantContext;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;

/**
 * 023/024 资产维护：市场字典是准入唯一规则源；数量/均价不在这里写入。
 */
@Service
public class AssetService {
    private static final Logger log = LoggerFactory.getLogger(AssetService.class);
    private static final Set<String> FEED_STATUSES = Set.of("ACTIVE", "PAUSED", "DISABLED");

    private static final int CATALOG_NAME_MAX_LENGTH = 64;
    private static final String AUTO_CATALOG_NOTE = "用户录入时自动补充";

    private final AstAssetMapper assetMapper;
    private final MktMarketMapper marketMapper;
    private final MktInstrumentMapper instrumentMapper;
    private final MktFxCurrencyMapper currencyMapper;
    private final MarketDataProviderRouter providerRouter;
    private final TradingSessionRegistry sessionRegistry;
    private final ApplicationEventPublisher eventPublisher;
    private final boolean initialKlineSyncEnabled;

    public AssetService(AstAssetMapper assetMapper,
                        MktMarketMapper marketMapper,
                        MktInstrumentMapper instrumentMapper,
                        MktFxCurrencyMapper currencyMapper,
                        MarketDataProviderRouter providerRouter,
                        TradingSessionRegistry sessionRegistry,
                        ApplicationEventPublisher eventPublisher,
                        @Value("${market.kline.initial-sync-enabled:true}") boolean initialKlineSyncEnabled) {
        this.assetMapper = assetMapper;
        this.marketMapper = marketMapper;
        this.instrumentMapper = instrumentMapper;
        this.currencyMapper = currencyMapper;
        this.providerRouter = providerRouter;
        this.sessionRegistry = sessionRegistry;
        this.eventPublisher = eventPublisher;
        this.initialKlineSyncEnabled = initialKlineSyncEnabled;
    }

    @Transactional
    public AssetResponse create(AssetCreateRequest request) {
        long userId = TenantContext.requireUserId();
        String symbol = request.symbol().trim().toUpperCase();
        String marketCode = request.marketCode() != null && !request.marketCode().isBlank()
                ? request.marketCode().trim().toUpperCase() : inferMarket(symbol);
        MktMarket market = marketMapper.selectById(marketCode);
        if (market == null || !"ACTIVE".equals(market.getState()) || market.getEnabled() != 1) {
            throw new BizException(BizCode.SYMBOL_INVALID, "标的代码无法识别: " + marketCode);
        }
        if (!symbol.matches(market.getSymbolPattern())) {
            throw new BizException(BizCode.SYMBOL_INVALID,
                    "标的代码不符合市场规则: " + symbol + "，示例: " + market.getSymbolExample());
        }

        String currency = request.currency().trim().toUpperCase();
        MktFxCurrency configured = currencyMapper.selectById(currency);
        if (configured == null || !configured.enabled()) {
            throw new BizException(BizCode.PARAM_INVALID, "币种不支持: " + currency);
        }
        if (!currency.equals(market.getCurrency())) {
            throw new BizException(BizCode.PARAM_INVALID,
                    "币种与市场计价币种不一致，期望 " + market.getCurrency());
        }

        AstAsset existing = findOwned(userId, marketCode, symbol);
        if (existing != null) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("existingAssetId", existing.getId());
            throw new BizException(BizCode.ASSET_EXISTS, "该标的已在项目池中", detail);
        }

        AstAsset asset = new AstAsset();
        asset.setUserId(userId);
        asset.setClassCode(market.getClassCode());
        asset.setMarketCode(marketCode);
        asset.setType(market.getClassCode());
        asset.setSymbol(symbol);
        asset.setName(request.name().trim());
        asset.setCurrency(currency);
        asset.setQuantity(java.math.BigDecimal.ZERO);
        asset.setAvgCost(java.math.BigDecimal.ZERO);
        asset.setCostBasis(java.math.BigDecimal.ZERO);
        asset.setRealizedPnl(java.math.BigDecimal.ZERO);
        asset.setStatus("ACTIVE");
        asset.setFeedStatus("ACTIVE");
        try {
            assetMapper.insert(asset);
        } catch (DuplicateKeyException e) {
            AstAsset concurrent = findOwned(userId, marketCode, symbol);
            Map<String, Object> detail = new LinkedHashMap<>();
            if (concurrent != null) {
                detail.put("existingAssetId", concurrent.getId());
            }
            throw new BizException(BizCode.ASSET_EXISTS, "该标的已在项目池中", detail);
        }

        ensureInstrumentCatalog(asset, market);

        MarketDataProvider provider = providerRouter.route(market.getProvider());
        boolean priceAvailable = false;
        if (provider.capabilities().quote()) {
            try {
                priceAvailable = provider.fetchQuote(marketCode, symbol).isPresent();
            } catch (Exception e) {
                // 探测失败不阻断录入；列表/估值后续再定位行情源状态。
                log.info("asset quote probe failed, market={}, symbol={}, reason={}", marketCode, symbol, e.getMessage());
            }
        }
        boolean klineBackfillScheduled = initialKlineSyncEnabled && provider.capabilities().kline();
        if (klineBackfillScheduled) {
            eventPublisher.publishEvent(new AssetKlineBackfillRequested(asset.getId(), marketCode,
                    asset.getType(), symbol, currency));
        }
        return response(asset, market, priceAvailable, klineBackfillScheduled);
    }

    @Transactional
    public AssetResponse update(long id, AssetUpdateRequest request) {
        AstAsset asset = requireOwned(id);

        // 标的身份字段即使与原值相同也不接受：避免前端误以为可以改代码，契约保持明确。
        if ((request.marketCode() != null && !request.marketCode().isBlank())
                || (request.symbol() != null && !request.symbol().isBlank())) {
            throw new BizException(BizCode.PARAM_INVALID, "marketCode/symbol 不可修改");
        }
        if (request.feedStatus() != null && !FEED_STATUSES.contains(request.feedStatus())) {
            throw new BizException(BizCode.PARAM_INVALID, "feedStatus 只支持 ACTIVE|PAUSED|DISABLED");
        }
        if (request.status() != null && !Set.of("ACTIVE", "DISABLED").contains(request.status())) {
            throw new BizException(BizCode.PARAM_INVALID, "status 只支持 ACTIVE|DISABLED");
        }

        if (request.name() != null && !request.name().isBlank()) {
            asset.setName(request.name().trim());
        }
        if (request.currency() != null && !request.currency().isBlank()) {
            String currency = request.currency().trim().toUpperCase();
            MktFxCurrency configured = currencyMapper.selectById(currency);
            MktMarket market = requireMarket(asset.getMarketCode());
            if (configured == null || !configured.enabled()) {
                throw new BizException(BizCode.PARAM_INVALID, "币种不支持: " + currency);
            }
            if (!currency.equals(market.getCurrency())) {
                throw new BizException(BizCode.PARAM_INVALID,
                        "币种与市场计价币种不一致，期望 " + market.getCurrency());
            }
            asset.setCurrency(currency);
        }
        if (request.feedStatus() != null) {
            asset.setFeedStatus(request.feedStatus());
        }
        if (request.status() != null) {
            asset.setStatus(request.status());
        }
        assetMapper.updateById(asset);
        return response(asset, requireMarket(asset.getMarketCode()), false, false);
    }

    @Transactional
    public void disable(long id) {
        AstAsset asset = requireOwned(id);
        // 软停用保留历史流水、K 线和估值快照。
        asset.setStatus("DISABLED");
        assetMapper.updateById(asset);
    }

    public AstAsset requireOwned(long id) {
        AstAsset asset = assetMapper.selectById(id);
        if (asset == null) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        return asset;
    }

    /**
     * 家庭部署下允许用户手动录入目录外标的；这里同步补齐全局目录行，
     * 避免资产目录一直依赖 catalogMiss 回退展示。
     */
    private void ensureInstrumentCatalog(AstAsset asset, MktMarket market) {
        MktInstrument instrument = new MktInstrument();
        instrument.setAssetType(market.getClassCode());
        instrument.setMarketCode(asset.getMarketCode());
        instrument.setDisplayType(market.getClassCode());
        instrument.setSymbol(asset.getSymbol());
        instrument.setName(abbreviateForCatalog(asset.getName()));
        instrument.setCurrency(asset.getCurrency());
        instrument.setUnit(market.getUnit() != null
                ? market.getUnit() : defaultUnit(market.getClassCode()));
        instrument.setMarket(market.getName());
        instrument.setProvider(market.getProvider());
        instrument.setState("AVAILABLE");
        instrument.setEnabled(1);
        instrument.setSortNo(9000);
        instrument.setNote(AUTO_CATALOG_NOTE);

        try {
            instrumentMapper.insert(instrument);
        } catch (DuplicateKeyException ignored) {
            // 并发添加同一标的时目录行已存在；保留已有主数据，不覆盖。
        }
    }

    private String abbreviateForCatalog(String name) {
        String normalized = name.trim();
        if (normalized.codePointCount(0, normalized.length()) <= CATALOG_NAME_MAX_LENGTH) {
            return normalized;
        }
        return normalized.substring(0, normalized.offsetByCodePoints(0, CATALOG_NAME_MAX_LENGTH));
    }

    private AstAsset findOwned(long userId, String marketCode, String symbol) {
        return assetMapper.selectOne(new QueryWrapper<AstAsset>()
                .eq("user_id", userId)
                .eq("market_code", marketCode)
                .eq("symbol", symbol));
    }

    private MktMarket requireMarket(String marketCode) {
        MktMarket market = marketMapper.selectById(marketCode);
        if (market == null) {
            throw new BizException(BizCode.SYMBOL_INVALID, "资产所属市场不存在");
        }
        return market;
    }

    private String inferMarket(String symbol) {
        if (symbol.endsWith(".SH")) return "SSE";
        if (symbol.endsWith(".SZ")) return "SZSE";
        if (symbol.endsWith(".BJ")) return "BSE";
        if (symbol.endsWith(".HK")) return "HKEX";
        return null;
    }

    private AssetResponse response(AstAsset asset, MktMarket market, boolean priceAvailable,
                                   boolean klineBackfillScheduled) {
        String unit = market.getUnit() != null ? market.getUnit() : defaultUnit(market.getClassCode());
        return new AssetResponse(asset.getId(), asset.getMarketCode(), market.getName(), asset.getType(),
                asset.getSymbol(), asset.getName(), asset.getCurrency(), unit, market.getProvider(),
                asset.getQuantity().setScale(6).toPlainString(), asset.getAvgCost().setScale(6).toPlainString(),
                asset.getStatus(), asset.getFeedStatus(), priceAvailable, klineBackfillScheduled);
    }

    private String defaultUnit(String classCode) {
        return sessionRegistry.assetClass(classCode)
                .map(item -> item.getDefaultUnit())
                .orElse("份");
    }
}





