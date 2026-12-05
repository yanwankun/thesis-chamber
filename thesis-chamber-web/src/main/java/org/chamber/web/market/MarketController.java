package org.chamber.web.market;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.TraceIdFilter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.market.KlineQueryService;
import org.chamber.app.market.LivePriceBatchService;
import org.chamber.app.market.LiveQuoteQueryService;
import org.chamber.app.market.OrderBookQueryService;

/** 071/072：用户私有行情只读入口；所有请求必须先通过 assetId 归属校验。 */
@RestController
public class MarketController {
    private final KlineQueryService klineQueryService;
    private final OrderBookQueryService orderBookQueryService;
    private final LiveQuoteQueryService liveQuoteQueryService;
    private final LivePriceBatchService livePriceBatchService;

    public MarketController(KlineQueryService klineQueryService,
                            OrderBookQueryService orderBookQueryService,
                            LiveQuoteQueryService liveQuoteQueryService,
                            LivePriceBatchService livePriceBatchService) {
        this.klineQueryService = klineQueryService;
        this.orderBookQueryService = orderBookQueryService;
        this.liveQuoteQueryService = liveQuoteQueryService;
        this.livePriceBatchService = livePriceBatchService;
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

    /** K 线页实时报价：交易中拉新，休市回退最近有效价。 */
    @GetMapping("/market/live-quote")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> liveQuote(@RequestParam long assetId) {
        return ok(liveQuoteQueryService.query(assetId));
    }
    /** 目录/收藏批量实时价：列表先渲染本地价，前端再异步刷新。 */
    @PostMapping("/market/live-prices")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ApiResponse<Object> livePrices(@RequestBody LivePriceBatchService.BatchRequest request) {
        return ok(livePriceBatchService.resolve(request));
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



