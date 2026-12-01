package org.chamber.app.market;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import org.chamber.app.security.AuthenticatedUser;
import org.chamber.app.web.TraceIdFilter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.chamber.app.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 071/072：用户私有行情只读入口；所有请求必须先通过 assetId 归属校验。 */
@RestController
public class MarketController {
    private final KlineQueryService klineQueryService;
    private final OrderBookQueryService orderBookQueryService;

    public MarketController(KlineQueryService klineQueryService,
                            OrderBookQueryService orderBookQueryService) {
        this.klineQueryService = klineQueryService;
        this.orderBookQueryService = orderBookQueryService;
    }

    @GetMapping("/market/kline")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> kline(@RequestParam long assetId,
                                     @RequestParam String interval,
                                     @RequestParam(required = false) Integer limit,
                                     @RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to) {
        return ok(klineQueryService.query(assetId, interval, limit,
                parseNullable(from, "from"), parseNullable(to, "to")));
    }

    @GetMapping("/market/orderbook")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> orderBook(@RequestParam long assetId,
                                         @RequestParam(defaultValue = "5") int depth) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        return ok(orderBookQueryService.query(user.userId(), assetId, depth));
    }

    private static LocalDateTime parseNullable(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return java.time.OffsetDateTime.parse(value).toLocalDateTime();
            } catch (DateTimeParseException e) {
                throw new BizException(BizCode.PARAM_INVALID, field + " 日期格式非法");
            }
        }
    }

    private static ApiResponse<Object> ok(Object data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId == null ? "" : traceId);
    }
}


