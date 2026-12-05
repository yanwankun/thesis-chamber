package org.chamber.infra.security;

import java.io.IOException;

import org.chamber.domain.shared.context.TenantContext;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import org.chamber.infra.security.JwtProperties;

/**
 * 私密模式过滤器：解析 X-Privacy-Token（短时 JWT），将结果写入 TenantContext.privacyMode。
 * 无 token / 无效 / 过期 / userId 不匹配 → 一律按普通模式处理，不阻断请求。
 */
@Component
public class PrivacyTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Privacy-Token";
    /** 私密模式有效期（秒），与签发时保持一致。 */
    public static final long PRIVACY_TTL_SECONDS = 30 * 60;

    private final SecretKey key;

    public PrivacyTokenFilter(JwtProperties props) {
        this.key = Keys.hmacShaKeyFor(props.getSecret().getBytes(StandardCharsets.UTF_8));
    }

    /** 用主 JWT 同源密钥签发私密模式 token；sub=userId，mode=private。 */
    public String createPrivacyToken(long userId) {
        var now = java.time.Instant.now();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("mode", "private")
                .issuedAt(java.util.Date.from(now))
                .expiration(java.util.Date.from(now.plusSeconds(PRIVACY_TTL_SECONDS)))
                .signWith(key)
                .compact();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        boolean privacy = false;
        String token = request.getHeader(HEADER);
        if (token != null && !token.isBlank()) {
            try {
                Claims claims = Jwts.parser().verifyWith(key).build()
                        .parseSignedClaims(token).getPayload();
                if ("private".equals(claims.get("mode", String.class))) {
                    long tokenUserId = Long.parseLong(claims.getSubject());
                    Long currentUserId = TenantContext.currentUserIdOrNull();
                    // userId 必须匹配当前登录用户，防止拿别人的 token 越权。
                    privacy = currentUserId != null && currentUserId == tokenUserId;
                }
            } catch (JwtException | IllegalArgumentException ignored) {
                // 无效 token 一律按普通模式处理。
            }
        }
        TenantContext.setPrivacyMode(privacy);
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContext.setPrivacyMode(false);
        }
    }
}
