package org.chamber.web.admin;

import jakarta.servlet.http.HttpServletRequest;
import org.chamber.app.admin.dto.AlertListResponse;
import org.chamber.app.admin.dto.AuditLogListResponse;
import org.chamber.app.admin.dto.DataSourceConfigResponse;
import org.chamber.app.admin.dto.DataSourceUpdateRequest;
import org.chamber.app.admin.dto.RegistrationConfigResponse;
import org.chamber.app.admin.dto.ValuationRecalculateRequest;
import org.chamber.app.admin.dto.ValuationRecalculateResponse;
import org.chamber.app.admin.dto.ValuationStatusResponse;
import org.chamber.app.market.MarketDataSourceConfigService;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.chamber.app.admin.AdminQueryService;
import org.chamber.app.admin.ValuationAdminService;

/** 093～099 管理台系统配置与运行状态入口。 */
@RestController
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSystemController {
    private final AdminQueryService queryService;
    private final ValuationAdminService valuationService;
    private final MarketDataSourceConfigService dataSourceService;

    public AdminSystemController(AdminQueryService queryService,
                                 ValuationAdminService valuationService,
                                 MarketDataSourceConfigService dataSourceService) {
        this.queryService = queryService;
        this.valuationService = valuationService;
        this.dataSourceService = dataSourceService;
    }

    @GetMapping("/audit-logs")
    public ApiResponse<AuditLogListResponse> auditLogs(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) Long operatorId,
            @RequestParam(required = false) Long targetUserId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) java.time.LocalDateTime occurredFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) java.time.LocalDateTime occurredTo,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(queryService.auditLogs(action, result, operatorId, targetUserId, occurredFrom, occurredTo,
                Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 200)));
    }

    @GetMapping("/config/registration")
    public ApiResponse<RegistrationConfigResponse> registration() {
        return ok(queryService.registrationConfig());
    }

    @GetMapping("/config/datasources")
    public ApiResponse<DataSourceConfigResponse> datasources() {
        return ok(dataSourceService.get());
    }

    @PutMapping("/config/datasources")
    public ApiResponse<DataSourceConfigResponse> updateDatasources(
            @RequestBody DataSourceUpdateRequest request,
            HttpServletRequest httpRequest) {
        var validated = dataSourceService.validate(request == null ? null
                : new DataSourceConfigResponse(request.defaultProvider(), request.providers()));
        return ok(dataSourceService.update(validated, operator().userId(), ip(httpRequest)));
    }

    @GetMapping("/valuation/status")
    public ApiResponse<ValuationStatusResponse> valuationStatus() {
        return ok(valuationService.status());
    }

    @PostMapping("/valuation/recalculate")
    public ApiResponse<ValuationRecalculateResponse> recalculate(
            @RequestBody ValuationRecalculateRequest request,
            HttpServletRequest httpRequest) {
        return ok(valuationService.recalculate(request, operator().userId(), ip(httpRequest)));
    }

    @GetMapping("/alerts")
    public ApiResponse<AlertListResponse> alerts(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Boolean resolved,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(queryService.alerts(type, resolved, Math.max(1, pageNo),
                Math.min(Math.max(1, pageSize), 200)));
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
