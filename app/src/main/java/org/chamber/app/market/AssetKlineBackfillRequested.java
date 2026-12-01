package org.chamber.app.market;

/** 资产创建事务提交后触发的首轮 K 线回补请求。 */
public record AssetKlineBackfillRequested(
        long assetId,
        String marketCode,
        String assetType,
        String symbol,
        String currency) {
}
