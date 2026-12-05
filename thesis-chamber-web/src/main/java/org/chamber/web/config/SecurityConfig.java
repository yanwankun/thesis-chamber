package org.chamber.web.config;

import org.chamber.infra.security.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Spring Security 6 配置（技术方案 §4.2-A）：
 * - 无状态 JWT + 两级角色；
 * - 公开端点：引导状态 / 引导 / 注册 / 登录 / actuator；
 * - 其余一律须携带有效 Bearer token；
 * - security.permit-all-paths 供测试 profile 追加放行路径。
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final String[] BASE_PERMIT = {
            "/auth/bootstrap/status",
            "/auth/bootstrap/admin",
            "/auth/register",
            "/auth/login",
            "/actuator/**"
    };

    private final JwtAuthenticationFilter jwtFilter;

    @Value("${security.permit-all-paths:}")
    private String extraPermitPaths;

    public SecurityConfig(JwtAuthenticationFilter jwtFilter) {
        this.jwtFilter = jwtFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private String[] permitAllPatterns() {
        List<String> paths = new ArrayList<>(List.of(BASE_PERMIT));
        if (extraPermitPaths != null && !extraPermitPaths.isBlank()) {
            Arrays.stream(extraPermitPaths.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .forEach(paths::add);
        }
        return paths.toArray(String[]::new);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(permitAllPatterns()).permitAll()
                        .anyRequest().authenticated()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, e) -> {
                            response.setStatus(HttpStatus.UNAUTHORIZED.value());
                            response.setContentType("application/json;charset=UTF-8");
                            response.getWriter().write(
                                    "{\"code\":2003,\"message\":\"凭证过期或版本陈旧\",\"data\":null,\"traceId\":\"\"}");
                        })
                        .accessDeniedHandler((request, response, e) -> {
                            response.setStatus(HttpStatus.FORBIDDEN.value());
                            response.setContentType("application/json;charset=UTF-8");
                            response.getWriter().write(
                                    "{\"code\":3001,\"message\":\"无权限\",\"data\":null,\"traceId\":\"\"}");
                        })
                )
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
