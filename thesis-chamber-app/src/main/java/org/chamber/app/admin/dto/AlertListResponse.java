package org.chamber.app.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/** 099 统一告警响应。id 可为数字/字符串，便于区分估值和补偿事件。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AlertListResponse(List<Item> items, long total, int pageNo, int pageSize) {
    public record Item(String id, String type, String level, LocalDateTime occurredAt,
                       Long userId, String message, boolean resolved, LocalDateTime resolvedAt) {}
}
