package org.chamber.infra.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import org.chamber.infra.security.JwtProperties;

/**
 * JWT 签发与解析（技术方案 §4.2-A）。
 * 载荷：sub=userId, role, ver=token_version；过期即 401 TOKEN_STALE。
 */
@Component
public class JwtTokenProvider {

    private final SecretKey key;
    private final long expirationSeconds;

    public JwtTokenProvider(JwtProperties props) {
        this.key = Keys.hmacShaKeyFor(props.getSecret().getBytes(StandardCharsets.UTF_8));
        this.expirationSeconds = props.getExpirationSeconds();
    }

    /** 签发新 token；ver 取当前 DB token_version。 */
    public String createToken(long userId, String role, int tokenVersion) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("role", role)
                .claim("ver", tokenVersion)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(expirationSeconds)))
                .signWith(key)
                .compact();
    }

    public long expirationSeconds() {
        return expirationSeconds;
    }

    /**
     * 解析并校验签名和有效期。
     * @return 已验证的载荷；无效或过期抛出 TokenValidationException
     */
    public ParsedToken parse(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build()
                    .parseSignedClaims(token).getPayload();
            long userId = Long.parseLong(claims.getSubject());
            String role = claims.get("role", String.class);
            int ver = claims.get("ver", Integer.class);
            return new ParsedToken(userId, role, ver);
        } catch (ExpiredJwtException e) {
            throw new TokenValidationException("token expired");
        } catch (JwtException | IllegalArgumentException e) {
            throw new TokenValidationException("token invalid");
        }
    }

    public record ParsedToken(long userId, String role, int tokenVersion) { }

    public static class TokenValidationException extends RuntimeException {
        public TokenValidationException(String message) { super(message); }
    }
}
