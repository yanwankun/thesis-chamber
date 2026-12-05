package org.chamber.app.personal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/** 105 收藏详情：分组元信息稳定，成员分页后实时解析。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FavoriteDetailResponse(long id, String name, Integer sortNo, List<Item> items,
                                     long total, int pageNo, int pageSize) {
    public record Item(long itemId, String marketCode, String assetType, String symbol,
                       Long assetId, String name, String unit, String currency, String provider,
                       String state, boolean resolved, boolean catalogMiss, Integer sortNo,
                       String lastPrice,
                       String prevClose, String prevCloseAt,
                       String priceChangeRate, String quantity) {}
}

