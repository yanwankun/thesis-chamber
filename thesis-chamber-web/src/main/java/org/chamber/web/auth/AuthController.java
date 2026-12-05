package org.chamber.web.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.chamber.app.auth.dto.*;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.chamber.app.auth.AuthService;

/**
 * 认证入口（技术方案 §4.2-A）：
 * 引导状态 / 首位管理员 / 注册 / 登录 / 退出 / 会话 / 修改口令。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** 009 读取引导状态。 */
    @GetMapping("/bootstrap/status")
    public ApiResponse<BootstrapStatusResponse> bootstrapStatus() {
        return ok(authService.bootstrapStatus());
    }

    /** 010 创建首位管理员（仅系统无管理员时公开）。 */
    @PostMapping("/bootstrap/admin")
    public ApiResponse<BootstrapAdminResponse> bootstrapAdmin(
            @Valid @RequestBody BootstrapAdminRequest request, HttpServletRequest httpRequest) {
        return ok(authService.bootstrapAdmin(request, httpRequest));
    }

    /** 011 注册普通用户。 */
    @PostMapping("/register")
    public ApiResponse<RegisterResponse> register(
            @Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        return ok(authService.register(request, httpRequest));
    }

    /** 012 登录。 */
    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(
            @Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        return ok(authService.login(request, httpRequest));
    }

    /** 013 会话身份。 */
    @GetMapping("/me")
    public ApiResponse<UserView> me() {
        return ok(authService.me(authService.requireUser(currentPrincipal())));
    }

    /** 014 退出会话。 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest httpRequest) {
        authService.logout(authService.requireUser(currentPrincipal()), httpRequest);
        return ok(null);
    }

    /** 015 修改口令（首登强制改密走此端点）。 */
    @PostMapping("/password")
    public ApiResponse<Void> changePassword(
            @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest) {
        authService.changePassword(authService.requireUser(currentPrincipal()), request, httpRequest);
        return ok(null);
    }

    // ---- 内部 ----

    /** 从 SecurityContext 提取已认证主体；加载与校验在 app 层完成。 */
    private AuthenticatedUser currentPrincipal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        return principal;
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
