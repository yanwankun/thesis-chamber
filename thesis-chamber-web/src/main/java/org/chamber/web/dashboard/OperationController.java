package org.chamber.web.dashboard;

import java.time.LocalDate;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.dashboard.OperationQueryService;

/** 082/083：曲线操作标记。 */
@RestController
public class OperationController {
    private final OperationQueryService queryService;

    public OperationController(OperationQueryService queryService) { this.queryService = queryService; }

    @GetMapping("/operations")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> operations(@RequestParam(required = false) LocalDate from,
                                          @RequestParam(required = false) LocalDate to,
                                          @RequestParam(required = false) String granularity,
                                          @RequestParam(required = false) Long assetId,
                                          @RequestParam(defaultValue = "VALUATION") String bucketMode,
                                          @RequestParam(required = false) String interval,
                                          @RequestParam(required = false) String types,
                                          @RequestParam(required = false) Long accountId) {
        return ApiResponse.ok(queryService.query(from, to, granularity, assetId, bucketMode, interval, types, accountId),
                traceId());
    }

    private static String traceId() {
        String value = MDC.get(TraceIdFilter.MDC_KEY);
        return value == null ? "" : value;
    }
}
