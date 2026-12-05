package org.chamber.app.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/** 093 管理台审计日志响应；用户名服务端关联，不暴露 token/哈希。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditLogListResponse(List<Item> items, long total, int pageNo, int pageSize) {
    public record Item(long id, LocalDateTime occurredAt, Actor operator, Actor target,
                       String action, String result, String reason, String ip,
                       String beforeValue, String afterValue) {}
    public record Actor(Long id, String username, String role) {}
}
