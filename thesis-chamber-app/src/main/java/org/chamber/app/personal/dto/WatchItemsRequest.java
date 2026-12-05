package org.chamber.app.personal.dto;

import java.util.List;

/** 108 PUT /watch-items 请求。 */
public record WatchItemsRequest(List<Member> items) {
    public record Member(String marketCode, String symbol) {}
}
