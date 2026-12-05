package org.chamber.web.dashboard;

import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.slf4j.MDC;
import org.chamber.web.web.TraceIdFilter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.dashboard.DashboardService;
import org.chamber.app.dashboard.PnlDetailService;

/** 080/088：总览看板入口。 */
@RestController
public class DashboardController {
    private final DashboardService dashboardService;
    private final PnlDetailService pnlDetailService;

    public DashboardController(DashboardService dashboardService, PnlDetailService pnlDetailService) {
        this.dashboardService = dashboardService;
        this.pnlDetailService = pnlDetailService;
    }

    @GetMapping("/dashboard/summary")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> summary() {
        return ok(dashboardService.summary());
    }

    @GetMapping("/dashboard/pnl-detail")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> pnlDetail(@RequestParam String date) {
        return ok(pnlDetailService.detail(java.time.LocalDate.parse(date)));
    }

    private static ApiResponse<Object> ok(Object data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId == null ? "" : traceId);
    }
}
