package org.chamber.web.fx;

import java.time.LocalDate;
import org.chamber.app.fx.dto.FxCurrencyListResponse;
import org.chamber.app.fx.dto.FxRateHistoryResponse;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.app.fx.FxQueryService;

/** 032/033 汇率只读接口。 */
@RestController
public class FxQueryController {
    private final FxQueryService queryService;

    public FxQueryController(FxQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping("/fx-currencies")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<FxCurrencyListResponse> currencies(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate today) {
        var principal = current();
        return ok(queryService.currencies(principal.userId(),
                today == null ? LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")) : today));
    }

    @GetMapping("/fx-rates")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<FxRateHistoryResponse> rates(
            @RequestParam String currency,
            @RequestParam(required = false) String quoteCcy,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        current();
        if (quoteCcy != null && !"CNY".equals(quoteCcy)) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "V1 只支持外币对 CNY");
        }
        return ok(queryService.history(currency, from, to));
    }

    private org.chamber.infra.security.AuthenticatedUser current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof org.chamber.infra.security.AuthenticatedUser principal)) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        return principal;
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
