package org.chamber.app.asset.dto;

import java.util.List;

/** GET /catalog 默认视图。 */
public record CatalogResponse(List<CatalogType> types, List<CatalogItem> items,
                             long total, CatalogCounts counts, List<String> orderKeys) {
    public record CatalogCounts(long inUse, long available, long preview, long total) {}
    public record CatalogFallback(String timezone, String session, String sessionConfig, String sessionSource) {}
    public record CatalogMarket(String marketCode, String name, String symbolRule, String example,
                                String currency, String provider, String timezone, String session,
                                String sessionConfig, String sessionSource, String state) {}
    public record CatalogType(String code, String name, String unit, Integer priceScale, Integer qtyScale,
                              boolean inV1, CatalogFallback fallback, List<CatalogMarket> markets) {}
    public record CatalogItem(String marketCode, String marketName, String symbol, String name,
                              String assetType, String displayType, String icon, String currency,
                              String unit, String provider, String state, Long assetId,
                              String quantity, String feedStatus, Integer priceScale,
                              boolean catalogMiss, String note,
                              String lastPrice, String priceAt, Boolean priceStale,
                              Boolean sessionOpen,
                              String prevClose, String prevCloseAt,
                              String priceChangeRate) {}
}

