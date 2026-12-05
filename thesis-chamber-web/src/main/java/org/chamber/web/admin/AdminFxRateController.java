package org.chamber.web.admin;

import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import org.chamber.app.admin.dto.AdminFxRateManualRequest;
import org.chamber.app.admin.dto.AdminFxRateResponse;
import org.chamber.app.admin.dto.AdminFxRateSyncRequest;
import org.chamber.app.admin.dto.AdminFxRateSyncResponse;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.admin.AdminFxRateService;

/** 管理台汇率同步与人工补录入口。 */
@RestController
@RequestMapping("/admin/fx-rates")
@PreAuthorize("hasRole('ADMIN')")
public class AdminFxRateController {
    private final AdminFxRateService service;

    public AdminFxRateController(AdminFxRateService service) {
        this.service = service;
    }

    @PostMapping("/sync")
    public ApiResponse<AdminFxRateSyncResponse> sync(
            @RequestBody AdminFxRateSyncRequest request,
            HttpServletRequest httpRequest) {
        return ok(service.sync(request, operator().userId(), ip(httpRequest)));
    }

    @PutMapping("/{currency}/{date}")
    public ApiResponse<AdminFxRateResponse> upsertManual(
            @PathVariable String currency,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestBody AdminFxRateManualRequest request,
            HttpServletRequest httpRequest) {
        return ok(service.upsertManual(currency, date, request, operator().userId(), ip(httpRequest)));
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
        return forwarded == null || forwarded.isBlank()
                ? request.getRemoteAddr() : forwarded.split(",")[0].trim();
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
