package org.chamber.web.market;

import jakarta.validation.constraints.NotBlank;
import org.chamber.app.market.dto.InstrumentSearchResponse;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.app.market.InstrumentSearchService;

/** 027 标的搜索：只返回身份，不代理行情。 */
@RestController
@RequestMapping("/market/instruments")
public class InstrumentSearchController {
    private final InstrumentSearchService searchService;

    public InstrumentSearchController(InstrumentSearchService searchService) {
        this.searchService = searchService;
    }

    public record SearchQuery(@NotBlank String keyword, String type, Integer limit,
                              Boolean localOnly) {}

    @GetMapping("/search")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<InstrumentSearchResponse> search(
            @RequestParam @NotBlank String keyword,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Boolean localOnly) {
        var principal = (org.chamber.infra.security.AuthenticatedUser)
                SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return ok(searchService.search(principal.userId(), keyword, type, limit,
                Boolean.TRUE.equals(localOnly)));
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
