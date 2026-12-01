package org.chamber.app.personal.dto;

import java.util.List;

/** 108 常看标的读取/覆盖保存。 */
public record WatchItemsResponse(List<Item> items, long total, int limit) {
    public record Item(long id, String marketCode, String symbol, Integer sortNo,
                       Long assetId, boolean resolved) {}
}
