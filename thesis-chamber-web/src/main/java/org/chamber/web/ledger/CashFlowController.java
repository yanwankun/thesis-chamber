package org.chamber.web.ledger;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.ledger.LedgerCommandService;
import org.chamber.app.ledger.LedgerPublishService;

/** 054/058/060：出入金写入、更正与撤销。 */
@RestController
public class CashFlowController {
    private final LedgerCommandService commandService;

    public CashFlowController(LedgerCommandService commandService) {
        this.commandService = commandService;
    }

    public record CashFlowBody(Long cashAccountId, String type, BigDecimal amount,
                               LocalDateTime occurredAt, String remark) {}
    public record AmendBody(LocalDateTime occurredAt, BigDecimal amount, String remark, String reason) {}
    public record ReverseBody(String reason) {}

    @PostMapping("/cash-flows")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CashFlowBody body) {
        if (body == null || body.cashAccountId() == null) {
            throw new BizException(BizCode.PARAM_INVALID, "cashAccountId 必填");
        }
        Map<String, Object> data = commandService.submitCashFlow(idempotencyKey,
                new LedgerPublishService.CashFlowCommand(body.cashAccountId(), body.type(),
                        body.amount(), body.occurredAt(), body.remark()));
        return respond(data);
    }

    @PutMapping("/cash-flows/{id}")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> amend(
            @PathVariable long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody AmendBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        Map<String, Object> data = commandService.amendCashFlow(idempotencyKey,
                new LedgerPublishService.AmendCashFlowCommand(id, ifMatch, body.reason(),
                        body.occurredAt(), body.amount(), body.remark()));
        return respond(data);
    }

    @PostMapping("/cash-flows/{id}/reverse")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reverse(
            @PathVariable long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) ReverseBody body) {
        Map<String, Object> data = commandService.reverseCashFlow(idempotencyKey, id,
                body == null ? null : body.reason());
        return respond(data);
    }

    private ResponseEntity<ApiResponse<Map<String, Object>>> respond(Map<String, Object> data) {
        boolean published = "PUBLISHED".equals(data.get("recomputeStatus"));
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        ApiResponse<Map<String, Object>> body =
                ApiResponse.ok(data, traceId != null ? traceId : "");
        return ResponseEntity.status(published ? 200 : 202).body(body);
    }
}
