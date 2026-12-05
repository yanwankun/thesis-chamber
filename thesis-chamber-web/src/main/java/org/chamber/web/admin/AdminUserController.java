package org.chamber.web.admin;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.chamber.app.admin.dto.*;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.chamber.app.admin.AdminUserService;

/**
 * 管理员管控入口（技术方案 §4.2-A）：
 * 用户列表 / 审批 / 拒绝 / 冻结 / 解冻 / 停用 / 解封。
 */
@RestController
@RequestMapping("/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserController {

    private final AdminUserService adminUserService;

    public AdminUserController(AdminUserService adminUserService) {
        this.adminUserService = adminUserService;
    }

    /** 016 用户列表（仅 role=USER，支持状态筛选和分页）。 */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<UserListResponse> list(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.min(Math.max(1, pageSize), 200);
        return ok(adminUserService.listUsers(status, safePage, safeSize));
    }

    /** 017 审批通过。 */
    @PostMapping("/{id}/approve")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> approve(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.approve(operator(), id, safeRequest(request), httpRequest));
    }

    /** 017 拒绝。 */
    @PostMapping("/{id}/reject")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> reject(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.reject(operator(), id, safeRequest(request), httpRequest));
    }

    /** 018 冻结（可带 until 自动恢复）。 */
    @PostMapping("/{id}/freeze")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> freeze(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.freeze(operator(), id, safeRequest(request), httpRequest));
    }

    /** 018 解冻。 */
    @PostMapping("/{id}/unfreeze")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> unfreeze(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.unfreeze(operator(), id, safeRequest(request), httpRequest));
    }

    /** 解除登录失败锁定（locked_until / failed_attempts）。 */
    @PostMapping("/{id}/unlock")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> unlock(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.unlock(operator(), id, safeRequest(request), httpRequest));
    }

    /** 019 停用。 */
    @PostMapping("/{id}/disable")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> disable(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.disable(operator(), id, safeRequest(request), httpRequest));
    }

    /** 019 解封。 */
    @PostMapping("/{id}/enable")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<AdminActionResponse> enable(
            @PathVariable long id,
            @Valid @RequestBody(required = false) AdminActionRequest request,
            HttpServletRequest httpRequest) {
        return ok(adminUserService.enable(operator(), id, safeRequest(request), httpRequest));
    }

    // ---- 内部 ----

    private AuthenticatedUser operator() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new IllegalStateException("未认证请求不应到达管控层");
        }
        return principal;
    }

    /** 请求体可省略时转为空对象，避免 NPE。 */
    private static AdminActionRequest safeRequest(AdminActionRequest request) {
        return request != null ? request : new AdminActionRequest(null, null);
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
