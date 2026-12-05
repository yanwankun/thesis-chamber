package org.chamber.infra.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chamber.dao.user.SysUser;
import org.chamber.dao.user.SysUserMapper;
import org.chamber.domain.shared.context.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.infra.security.JwtTokenProvider;

/**
 * JWT 认证过滤器（技术方案 §4.2-A）：
 * - 解析 Bearer token → 惰性解冻 → 比对 DB token_version → 校验状态 ACTIVE → 注入 TenantContext；
 * - 任何一步失败不阻断链路（由 SecurityConfig 统一返回 401）；
 * - 请求结束清理 TenantContext 防串号。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtTokenProvider tokenProvider;
    private final SysUserMapper userMapper;

    public JwtAuthenticationFilter(JwtTokenProvider tokenProvider, SysUserMapper userMapper) {
        this.tokenProvider = tokenProvider;
        this.userMapper = userMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            chain.doFilter(request, response);
            return;
        }

        String token = header.substring(7).trim();
        try {
            JwtTokenProvider.ParsedToken parsed = tokenProvider.parse(token);
            SysUser user = userMapper.selectById(parsed.userId());

            // 先做惰性解冻（FROZEN 到期 → ACTIVE），再做最终状态校验
            if (user != null && "FROZEN".equals(user.getStatus()) && user.getFrozenUntil() != null
                    && user.getFrozenUntil().isBefore(LocalDateTime.now())) {
                user.setStatus("ACTIVE");
                user.setFrozenUntil(null);
                userMapper.updateById(user);
            }

            if (user == null
                    || !"ACTIVE".equals(user.getStatus())
                    || user.getTokenVersion() != parsed.tokenVersion()) {
                log.debug("JWT 校验不通过 userId={} ver={}", parsed.userId(), parsed.tokenVersion());
                chain.doFilter(request, response);
                return;
            }

            AuthenticatedUser principal = new AuthenticatedUser(
                    user.getId(), user.getUsername(), user.getRole(), user.getTokenVersion());
            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                    principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole())));
            SecurityContextHolder.getContext().setAuthentication(auth);

            TenantContext.set(user.getId());
            chain.doFilter(request, response);
        } catch (JwtTokenProvider.TokenValidationException e) {
            log.debug("JWT 解析失败: {}", e.getMessage());
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            SecurityContextHolder.clearContext();
        }
    }
}
