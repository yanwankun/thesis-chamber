package org.chamber.web.dashboard;

import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.dashboard.CurveQueryService;

/** 090～092：总览和账户曲线。 */
@RestController
public class CurveController {
    private final CurveQueryService curveQueryService;

    public CurveController(CurveQueryService curveQueryService) { this.curveQueryService = curveQueryService; }

    @GetMapping("/curves")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> curves(@RequestParam String type,
                                      @RequestParam(required = false) String groupBy,
                                      @RequestParam(defaultValue = "30D") String range,
                                      @RequestParam(defaultValue = "DAY") String granularity,
                                      @RequestParam(required = false) Long assetId,
                                      @RequestParam(required = false) Long cashAccountId) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(curveQueryService.query(type, groupBy, range, granularity, assetId, cashAccountId),
                traceId == null ? "" : traceId);
    }
}
