package org.chamber.app.personal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/** 104～107 收藏分组契约。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FavoriteListResponse(List<Group> items, long total) {
    public record Group(long id, String name, Integer sortNo, long itemCount,
                        LocalDateTime createdAt, LocalDateTime updatedAt) {}
}
