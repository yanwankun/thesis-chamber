package org.chamber.app.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;

/** GET /admin/users 列表元素（不含密码哈希等内部字段）。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminUserSummary(
        long id,
        String username,
        String status,
        String statusReason,
        LocalDateTime frozenUntil,
        LocalDateTime createdAt,
        LocalDateTime lastLoginAt,
        LocalDateTime lockedUntil
) { }
