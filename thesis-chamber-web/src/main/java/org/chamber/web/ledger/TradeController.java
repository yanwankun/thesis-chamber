package org.chamber.web.ledger;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import org.chamber.app.ledger.LedgerCommandService;
import org.chamber.app.ledger.LedgerPublishService;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 055/057/059：交易写入、更正与撤销。 */
@RestController
public class TradeController {
    private final LedgerCommandService commandService;

    public TradeController(LedgerCommandService commandService) {
        this.commandService = commandService;
    }

    public record TradeBody(Long assetId, Long cashAccountId, String side, BigDecimal qty,
                            BigDecimal price, BigDecimal fee, LocalDateTime tradedAt, String remark) {}
    public record AmendBody(LocalDateTime tradedAt, BigDecimal qty, BigDecimal price, BigDecimal fee,
                            String remark, String reason) {}
    public record ReverseBody(String reason) {}

    @PostMapping("/trades")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody TradeBody body) {
        if (body == null || body.assetId() == null || body.cashAccountId() == null) {
            throw new BizException(BizCode.PARAM_INVALID, "assetId/cashAccountId 必填");
        }
        Map<String, Object> data = commandService.submitTrade(idempotencyKey,
                new LedgerPublishService.TradeCommand(body.assetId(), body.cashAccountId(), body.side(),
                        body.qty(), body.price(), body.fee(), body.tradedAt(), body.remark()));
        return respond(data);
    }

    @PutMapping("/trades/{id}")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> amend(
            @PathVariable long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody AmendBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        Map<String, Object> data = commandService.amendTrade(idempotencyKey,
                new LedgerPublishService.AmendTradeCommand(id, ifMatch, body.reason(),
                        body.tradedAt(), body.qty(), body.price(), body.fee(), body.remark()));
        return respond(data);
    }

    @PostMapping("/trades/{id}/reverse")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reverse(
            @PathVariable long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ReverseBody body) {
        Map<String, Object> data = commandService.reverseTrade(idempotencyKey, id,
                body == null ? null : body.reason());
        return respond(data);
    }

    /** §4.3.4-E：已发布 200，登记 202。 */
    private ResponseEntity<ApiResponse<Map<String, Object>>> respond(Map<String, Object> data) {
        boolean published = "PUBLISHED".equals(data.get("recomputeStatus"));
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        ApiResponse<Map<String, Object>> body =
                ApiResponse.ok(data, traceId != null ? traceId : "");
        return ResponseEntity.status(published ? 200 : 202).body(body);
    }
}
