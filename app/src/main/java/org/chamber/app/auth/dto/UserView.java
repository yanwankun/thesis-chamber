package org.chamber.app.auth.dto;

/** 用户公开信息（不含密码哈希等内部字段）。 */
public record UserView(
        long id,
        String username,
        String role,
        String status,
        boolean mustChangePwd
) { }
