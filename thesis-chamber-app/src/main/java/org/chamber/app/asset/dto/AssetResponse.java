package org.chamber.app.asset.dto;

import org.chamber.dao.asset.AstAsset;
import java.math.BigDecimal;

/** 资产身份/维护状态响应；金额与数量序列化为字符串。 */
public record AssetResponse(
        Long id, String marketCode, String marketName, String type, String symbol, String name,
        String currency, String unit, String provider, String quantity, String avgCost,
        String status, String feedStatus, boolean priceAvailable, boolean klineBackfillScheduled) {

    public static AssetResponse emptyIdentity(Long id, AstAsset asset, String unit, String provider,
                                              boolean priceAvailable, boolean klineBackfillScheduled) {
        return new AssetResponse(id, asset.getMarketCode(), null, asset.getType(), asset.getSymbol(),
                asset.getName(), asset.getCurrency(), unit, provider, scale6(asset.getQuantity()),
                scale6(asset.getAvgCost()), asset.getStatus(), asset.getFeedStatus(),
                priceAvailable, klineBackfillScheduled);
    }

    private static String scale6(BigDecimal value) {
        return value == null ? null : value.setScale(6).toPlainString();
    }
}
