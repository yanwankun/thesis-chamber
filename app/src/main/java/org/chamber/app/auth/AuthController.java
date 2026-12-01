package org.chamber.app.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.chamber.app.auth.dto.*;
import org.chamber.app.security.AuthenticatedUser;
import org.chamber.app.user.SysUser;
import org.chamber.app.user.SysUserMapper;
import org.chamber.app.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.app.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

/**
 * 认证入口（技术方案 §4.2-A）：
 * 引导状态 / 首位管理员 / 注册 / 登录 / 退出 / 会话 / 修改口令。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final SysUserMapper userMapper;

    public AuthController(AuthService authService, SysUserMapper userMapper) {
        this.authService = authService;
        this.userMapper = userMapper;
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
        return ok(authService.me(requireUser()));
    }

    /** 014 退出会话。 */
    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest httpRequest) {
        authService.logout(requireUser(), httpRequest);
        return ok(null);
    }

    /** 015 修改口令（首登强制改密走此端点）。 */
    @PostMapping("/password")
    public ApiResponse<Void> changePassword(
            @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest) {
        authService.changePassword(requireUser(), request, httpRequest);
        return ok(null);
    }

    // ---- 内部 ----

    /** 从 SecurityContext 获取已认证主体，再从 DB 加载最新行。 */
    private SysUser requireUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        SysUser user = userMapper.selectById(principal.userId());
        if (user == null) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        return user;
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
