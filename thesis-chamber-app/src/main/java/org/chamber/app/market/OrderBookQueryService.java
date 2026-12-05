package org.chamber.app.market;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;

/** 072：盘口三态 supported/session.open/available；休市和取数失败都是 200。 */
@Service
public class OrderBookQueryService {
    private final AstAssetMapper assetMapper;
    private final MktMarketMapper marketMapper;
    private final MarketDataProviderRouter router;
    private final TradingSessionRegistry sessionRegistry;
    private final OrderBookRateLimiter rateLimiter;

    public OrderBookQueryService(AstAssetMapper assetMapper,
                                 MktMarketMapper marketMapper,
                                 MarketDataProviderRouter router,
                                 TradingSessionRegistry sessionRegistry,
                                 OrderBookRateLimiter rateLimiter) {
        this.assetMapper = assetMapper;
        this.marketMapper = marketMapper;
        this.router = router;
        this.sessionRegistry = sessionRegistry;
        this.rateLimiter = rateLimiter;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> query(long userId, long assetId, int requestedDepth) {
        OrderBookRateLimiter.requireAcquired(rateLimiter.tryAcquire(userId));
        AstAsset asset = assetMapper.selectById(assetId);
        if (asset == null) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        MktMarket market = marketMapper.selectById(asset.getMarketCode());
        MarketDataProvider provider = router.route(market == null ? null : market.getProvider());
        boolean supported = provider.capabilities().orderBook();
        var session = sessionRegistry.resolve(asset.getMarketCode(), asset.getClassCode(), LocalDateTime.now());
        boolean sessionOpen = session.open();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("assetId", asset.getId());
        response.put("symbol", asset.getSymbol());
        response.put("name", asset.getName());
        response.put("type", asset.getType());
        response.put("currency", asset.getCurrency());
        response.put("supported", supported);
        response.put("available", false);
        response.put("asOf", LocalDateTime.now());
        response.put("source", provider.getClass().getSimpleName());
        response.put("stale", false);
        Map<String, Object> sessionView = new LinkedHashMap<>();
        sessionView.put("open", sessionOpen);
        sessionView.put("key", session.source().name());
        sessionView.put("label", session.description());
        sessionView.put("nextOpenAt", null);
        response.put("session", sessionView);
        if (!supported || !sessionOpen) {
            response.put("last", null);
            response.put("asks", List.of());
            response.put("bids", List.of());
            response.put("imbalance", null);
            return response;
        }

        int depth = normalizeDepth(requestedDepth);
        response.put("depth", depth);
        try {
            var fetched = provider.fetchOrderBook(asset.getMarketCode(), asset.getSymbol(), depth);
            if (fetched.isEmpty() || fetched.get().isEmpty()) {
                response.put("last", null);
                response.put("asks", List.of());
                response.put("bids", List.of());
                response.put("imbalance", null);
                return response;
            }
            MarketDataProvider.OrderBook book = fetched.get();
            List<MarketDataProvider.OrderBookLevel> asks = book.asks().stream()
                    .sorted(java.util.Comparator.comparing(MarketDataProvider.OrderBookLevel::price))
                    .limit(depth).toList();
            List<MarketDataProvider.OrderBookLevel> bids = book.bids().stream()
                    .sorted(java.util.Comparator.comparing(MarketDataProvider.OrderBookLevel::price).reversed())
                    .limit(depth).toList();
            response.put("available", !asks.isEmpty() && !bids.isEmpty());
            response.put("last", text(book.last(), asset.getType()));
            response.put("asks", levels(asks, false));
            response.put("bids", levels(bids, true));
            response.put("imbalance", imbalance(bids, asks));
            return response;
        } catch (Exception failure) {
            response.put("available", false);
            response.put("last", null);
            response.put("asks", List.of());
            response.put("bids", List.of());
            response.put("imbalance", null);
            response.put("stale", false);
            return response;
        }
    }

    private int normalizeDepth(int requested) {
        if (requested < 1 || requested > 10) {
            throw new BizException(BizCode.PARAM_INVALID, "depth 必须在 1..10");
        }
        return requested;
    }

    private List<Map<String, Object>> levels(List<MarketDataProvider.OrderBookLevel> rows, boolean bids) {
        List<Map<String, Object>> result = new ArrayList<>();
        int size = rows.size();
        for (int i = 0; i < size; i++) {
            var row = rows.get(i);
            int level = bids ? i + 1 : size - i;
            result.add(Map.of("level", level, "price", text(row.price(), "STOCK"),
                    "volume", row.quantity().stripTrailingZeros().toPlainString()));
        }
        return result;
    }

    private BigDecimal imbalance(List<MarketDataProvider.OrderBookLevel> bids,
                                 List<MarketDataProvider.OrderBookLevel> asks) {
        BigDecimal bidVolume = bids.stream().map(MarketDataProvider.OrderBookLevel::quantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal askVolume = asks.stream().map(MarketDataProvider.OrderBookLevel::quantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal denominator = bidVolume.add(askVolume);
        if (denominator.signum() == 0) {
            return null;
        }
        return bidVolume.subtract(askVolume).divide(denominator, 4, RoundingMode.HALF_UP);
    }

    private String text(BigDecimal value, String type) {
        int scale = "FUND".equals(type) ? 3 : "STOCK".equals(type) ? 2 : 6;
        return value.setScale(scale, RoundingMode.HALF_UP).toPlainString();
    }
}

