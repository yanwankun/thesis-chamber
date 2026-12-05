package org.chamber.app.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** POST /auth/bootstrap/admin 请求体（引导态，公开）。 */
public record BootstrapAdminRequest(
        @NotBlank
        @Pattern(regexp = "^[a-zA-Z][a-zA-Z0-9_]{2,63}$", message = "用户名须以字母开头，3-64 位字母/数字/下划线")
        String username,
        @NotBlank
        @Size(min = 8, max = 128, message = "口令长度须为 8-128 位")
        String password
) { }
