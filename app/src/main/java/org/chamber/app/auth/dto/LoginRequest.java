package org.chamber.app.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** POST /auth/login 请求体。 */
public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password
) { }
