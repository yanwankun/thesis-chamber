package org.chamber.web.dashboard;

import java.time.LocalDate;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.dashboard.ReturnsQueryService;

/** 084/087/089：收益查询。 */
@RestController
public class ReturnsController {
    private final ReturnsQueryService returnsQueryService;

    public ReturnsController(ReturnsQueryService returnsQueryService) { this.returnsQueryService = returnsQueryService; }

    @GetMapping("/returns/summary")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> summary(@RequestParam(required = false) LocalDate from,
                                       @RequestParam(required = false) LocalDate to,
                                       @RequestParam(defaultValue = "DAY") String granularity,
                                       @RequestParam(required = false) Long assetId,
                                       @RequestParam(defaultValue = "1") int pageNo,
                                       @RequestParam(defaultValue = "20") int pageSize,
                                       @RequestParam(defaultValue = "ASC") String order) {
        return ok(returnsQueryService.summary(from, to, granularity, assetId, pageNo, pageSize, order));
    }

    @GetMapping("/returns/attribution")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> attribution(@RequestParam LocalDate from,
                                           @RequestParam LocalDate to,
                                           @RequestParam(defaultValue = "DAY") String granularity,
                                           @RequestParam(required = false) Long assetId,
                                           @RequestParam(defaultValue = "50") int topN,
                                           @RequestParam(defaultValue = "ASC") String order) {
        return ok(returnsQueryService.attribution(from, to, granularity, assetId, topN, order));
    }

    @GetMapping("/returns/asset-summary")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> assetSummary(@RequestParam LocalDate from,
                                            @RequestParam LocalDate to,
                                            @RequestParam(required = false) Long assetId,
                                            @RequestParam(defaultValue = "1") int pageNo,
                                            @RequestParam(defaultValue = "20") int pageSize,
                                            @RequestParam(defaultValue = "absPnl_desc") String sort) {
        return ok(returnsQueryService.assetSummary(from, to, assetId, pageNo, pageSize, sort));
    }

    private static ApiResponse<Object> ok(Object data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId == null ? "" : traceId);
    }
}
