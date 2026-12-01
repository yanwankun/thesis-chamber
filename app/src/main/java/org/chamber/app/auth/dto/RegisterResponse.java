package org.chamber.app.auth.dto;

/** POST /auth/register 响应体。 */
public record RegisterResponse(long id, String username, String role, String status) { }
