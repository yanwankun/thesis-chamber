package org.chamber.web.admin;

import jakarta.servlet.http.HttpServletRequest;
import org.chamber.app.admin.dto.AdminCurrencyListResponse;
import org.chamber.app.admin.dto.AdminCurrencyUpsertRequest;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.chamber.domain.shared.value.Currency;
import org.chamber.app.admin.AdminCurrencyService;

/** 100～103 管理台币种字典入口。 */
@RestController
@RequestMapping("/admin/fx-currencies")
@PreAuthorize("hasRole('ADMIN')")
public class AdminCurrencyController {
    private final AdminCurrencyService service;

    public AdminCurrencyController(AdminCurrencyService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<AdminCurrencyListResponse> list() {
        return ok(service.list());
    }

    @PostMapping
    public ApiResponse<AdminCurrencyListResponse.Currency> create(
            @RequestBody AdminCurrencyUpsertRequest request,
            HttpServletRequest httpRequest) {
        return ok(service.create(request, operator().userId(), ip(httpRequest)));
    }

    @PutMapping("/{code}")
    public ApiResponse<AdminCurrencyListResponse.Currency> update(
            @PathVariable String code,
            @RequestBody AdminCurrencyUpsertRequest request,
            HttpServletRequest httpRequest) {
        return ok(service.update(code, request, operator().userId(), ip(httpRequest)));
    }

    @DeleteMapping("/{code}")
    public ApiResponse<Void> delete(@PathVariable String code, HttpServletRequest httpRequest) {
        service.delete(code, operator().userId(), ip(httpRequest));
        return ok(null);
    }

    private AuthenticatedUser operator() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new IllegalStateException("未认证请求不应到达管控层");
        }
        return principal;
    }

    private String ip(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        return forwarded == null || forwarded.isBlank() ? request.getRemoteAddr() : forwarded.split(",")[0].trim();
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
