package org.chamber.app.personal.dto;

import java.util.List;

/** 107 批量添加收藏成员；重复项幂等跳过。 */
public record FavoriteItemsRequest(List<Member> items) {
    public record Member(String marketCode, String symbol, Integer sortNo) {}
    public record AddResult(int added, int skipped) {}
}
