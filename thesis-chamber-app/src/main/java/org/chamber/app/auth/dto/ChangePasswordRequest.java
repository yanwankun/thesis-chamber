package org.chamber.app.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** POST /auth/password 请求体（首登强制改密走此端点）。 */
public record ChangePasswordRequest(
        @NotBlank String oldPassword,
        @NotBlank
        @Size(min = 8, max = 128, message = "新口令长度须为 8-128 位")
        String newPassword
) { }
