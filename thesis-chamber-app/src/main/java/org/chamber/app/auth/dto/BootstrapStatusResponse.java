package org.chamber.app.auth.dto;

/** GET /auth/bootstrap/status 响应体。 */
public record BootstrapStatusResponse(boolean bootstrapRequired) { }
