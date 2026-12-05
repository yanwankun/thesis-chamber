package org.chamber.app.market;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;

/**
 * K 线页实时报价：
 * - 交易中 allowFetch=true 拉取最新价并落快照，供页面尾部实时点使用；
 * - 休市回退最近有效价，不触发外呼；
 * - 缺价不阻塞页面，price 保持 null。
 */
@Service
public class LiveQuoteQueryService {
    private final AstAssetMapper assetMapper;
    private final MktMarketMapper marketMapper;
    private final PriceService priceService;
    private final TradingSessionRegistry sessionRegistry;

    public LiveQuoteQueryService(AstAssetMapper assetMapper,
                                 MktMarketMapper marketMapper,
                                 PriceService priceService,
                                 TradingSessionRegistry sessionRegistry) {
        this.assetMapper = assetMapper;
        this.marketMapper = marketMapper;
        this.priceService = priceService;
        this.sessionRegistry = sessionRegistry;
    }

    @Transactional(noRollbackFor = BizException.class)
    public Map<String, Object> query(long assetId) {
        AstAsset asset = assetMapper.selectById(assetId);
        if (asset == null) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        MktMarket market = marketMapper.selectById(asset.getMarketCode());
        var session = sessionRegistry.resolve(asset.getMarketCode(), asset.getClassCode(), LocalDateTime.now());
        String price = null;
        String capturedAt = null;
        Boolean stale = null;
        try {
            PriceService.ResolvedPrice resolved = priceService.resolveLive(
                    asset.getMarketCode(), asset.getClassCode(), asset.getSymbol(),
                    asset.getCurrency(), LocalDateTime.now(), session.open());
            price = text(resolved.price(), asset.getType());
            capturedAt = resolved.capturedAt() == null ? null : resolved.capturedAt().toString();
            stale = resolved.stale();
        } catch (BizException missing) {
            // 保持 null；前端实时点隐藏，主图继续用已落库 K 线。
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("assetId", asset.getId());
        response.put("symbol", asset.getSymbol());
        response.put("currency", asset.getCurrency());
        response.put("sessionOpen", session.open());
        response.put("sessionLabel", session.description());
        response.put("provider", market == null ? null : market.getProvider());
        response.put("price", price);
        response.put("capturedAt", capturedAt);
        response.put("stale", stale);
        return response;
    }

    private static String text(BigDecimal value, String type) {
        int scale = "FUND".equals(type) ? 3 : "STOCK".equals(type) ? 2 : 6;
        return value.setScale(scale, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
