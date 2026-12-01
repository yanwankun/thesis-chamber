package org.chamber.app.auth.dto;

/** POST /auth/bootstrap/admin 响应体。 */
public record BootstrapAdminResponse(long id, String role, String status) { }
