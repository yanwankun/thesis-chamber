package org.chamber.infra.security;

/** SecurityContext 中的已认证主体。 */
public record AuthenticatedUser(long userId, String username, String role, int tokenVersion) {
}
