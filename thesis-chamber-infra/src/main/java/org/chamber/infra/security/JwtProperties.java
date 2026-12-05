package org.chamber.infra.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** JWT 配置：生产部署必须通过环境变量注入足够长度的密钥。 */
@ConfigurationProperties(prefix = "jwt")
public class JwtProperties {

    /** HS256 密钥，≥32 字节。 */
    private String secret = "local-dev-secret-must-be-at-least-32-bytes!!";
    /** 有效期（秒），默认 24h。 */
    private long expirationSeconds = 86_400;

    public String getSecret() { return secret; }
    public void setSecret(String secret) { this.secret = secret; }
    public long getExpirationSeconds() { return expirationSeconds; }
    public void setExpirationSeconds(long expirationSeconds) { this.expirationSeconds = expirationSeconds; }
}
