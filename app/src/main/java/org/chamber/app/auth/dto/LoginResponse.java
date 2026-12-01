package org.chamber.app.auth.dto;

/** POST /auth/login 响应体。 */
public record LoginResponse(String token, long expiresIn, UserView user) { }
