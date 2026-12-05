package org.chamber.web.ledger;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.app.ledger.CalibrationService;
import org.chamber.app.ledger.LedgerCommandService;
import org.chamber.app.ledger.LedgerEntryQueryService;
import org.chamber.app.ledger.LedgerPublishService;

/**
 * 045/050 + 056/061～065：账本读写入口。
 * precheck 按 §4.3.4-D 以 {method, path, body} 路由到对应写命令校验；
 * 批量固定 202，校准固定 200，其余按发布状态返回 200/202。
 */
@RestController
@RequestMapping
public class LedgerController {
    private final LedgerPublishService publishService;
    private final LedgerCommandService commandService;
    private final LedgerEntryQueryService entryQueryService;
    private final CalibrationService calibrationService;

    public LedgerController(LedgerPublishService publishService,
                            LedgerCommandService commandService,
                            LedgerEntryQueryService entryQueryService,
                            CalibrationService calibrationService) {
        this.publishService = publishService;
        this.commandService = commandService;
        this.entryQueryService = entryQueryService;
        this.calibrationService = calibrationService;
    }

    // ===== 056：批量补录 =====

    public record BatchBody(List<LedgerPublishService.BatchEntry> entries) {}

    @PostMapping("/ledger/entries/batch")
    @PreAuthorize("hasRole('USER')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> batch(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody BatchBody body) {
        Map<String, Object> data = commandService.submitBatch(idempotencyKey,
                body == null ? null : body.entries());
        return respond(data);
    }

    // ===== 061/062：统一流水 =====

    @GetMapping("/ledger/entries")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> entries(
            @RequestParam(required = false) String types,
            @RequestParam(required = false) Long assetId,
            @RequestParam(required = false) Long accountId,
            @RequestParam(required = false) java.time.LocalDate from,
            @RequestParam(required = false) java.time.LocalDate to,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false, defaultValue = "next") String direction) {
        return ok(entryQueryService.list(types, assetId, accountId, from, to, limit, cursor, direction));
    }

    @GetMapping("/ledger/entries/{source}/{id}")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> entryDetail(@PathVariable String source,
                                                        @PathVariable long id) {
        return ok(entryQueryService.detail(source, id));
    }

    // ===== 063～065：校准 =====

    @GetMapping("/ledger/calibration-context")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> calibrationContext() {
        return ok(calibrationService.context());
    }

    public record CalibrateBody(String reason, LocalDateTime baselineAt,
                                List<CalibrationService.PositionInput> positions,
                                List<CalibrationService.CashInput> cashAccounts) {}

    @PostMapping("/ledger/calibrate")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> calibrate(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody CalibrateBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        return ok(calibrationService.calibrate(idempotencyKey,
                new CalibrationService.CalibrateRequest(body.reason(), body.baselineAt(), ifMatch,
                        body.positions(), body.cashAccounts())));
    }

    public record RevertBody(String reason) {}

    @PostMapping("/ledger/calibrate/{batchId}/revert")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> revertCalibration(
            @PathVariable long batchId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) RevertBody body) {
        return ok(calibrationService.revert(batchId, idempotencyKey,
                body == null ? null : body.reason()));
    }

    // ===== 045：预检（§4.3.4-D {method, path, body} 路由）=====

    public record PrecheckBody(String method, String path, String ifMatch,
                               Map<String, Object> body) {}

    @PostMapping("/ledger/precheck")
    @PreAuthorize("hasRole('USER')")
    public LedgerPublishService.PrecheckResult precheck(@RequestBody PrecheckBody request) {
        TenantContext.requireUserId();
        return publishService.precheck(route(request));
    }

    /** {method, path, body} → 写命令；仅接受已定义写入口（§4.3.4-D）。 */
    @SuppressWarnings("unchecked")
    private LedgerPublishService.LedgerWriteRequest route(PrecheckBody request) {
        if (request == null || request.method() == null || request.path() == null) {
            throw new BizException(BizCode.PARAM_INVALID, "method/path 必填");
        }
        String method = request.method().toUpperCase();
        String path = request.path().endsWith("/") && request.path().length() > 1
                ? request.path().substring(0, request.path().length() - 1) : request.path();
        Map<String, Object> body = request.body() == null ? Map.of() : request.body();
        String key = "precheck-" + java.util.UUID.randomUUID();
        if ("POST".equals(method) && "/trades".equals(path)) {
            return new LedgerPublishService.LedgerWriteRequest("TRADE", key,
                    toTradeCommand(body), null, null, null, null, null, null, null);
        }
        if ("POST".equals(method) && "/cash-flows".equals(path)) {
            return new LedgerPublishService.LedgerWriteRequest("CASH_FLOW", key,
                    null, toCashFlowCommand(body), null, null, null, null, null, null);
        }
        if ("POST".equals(method) && path.matches("/trades/\\d+/reverse")) {
            return new LedgerPublishService.LedgerWriteRequest("REVERSE_TRADE", key,
                    null, null, null, null, null, extractId(path), str(body.get("reason")), null);
        }
        if ("POST".equals(method) && path.matches("/cash-flows/\\d+/reverse")) {
            return new LedgerPublishService.LedgerWriteRequest("REVERSE_CASH_FLOW", key,
                    null, null, null, null, null, extractId(path), str(body.get("reason")), null);
        }
        if ("PUT".equals(method) && path.matches("/trades/\\d+")) {
            Long targetId = extractId(path);
            return new LedgerPublishService.LedgerWriteRequest("AMEND_TRADE", key,
                    null, null, new LedgerPublishService.AmendTradeCommand(targetId,
                            request.ifMatch(), str(body.get("reason")),
                            optDateTime(body.get("tradedAt")), optDecimal(body.get("qty")),
                            optDecimal(body.get("price")), optDecimal(body.get("fee")),
                            str(body.get("remark"))),
                    null, null, targetId, str(body.get("reason")), request.ifMatch());
        }
        if ("PUT".equals(method) && path.matches("/cash-flows/\\d+")) {
            Long targetId = extractId(path);
            return new LedgerPublishService.LedgerWriteRequest("AMEND_CASH_FLOW", key,
                    null, null, null, new LedgerPublishService.AmendCashFlowCommand(targetId,
                            request.ifMatch(), str(body.get("reason")),
                            optDateTime(body.get("occurredAt")), optDecimal(body.get("amount")),
                            str(body.get("remark"))),
                    null, targetId, str(body.get("reason")), request.ifMatch());
        }
        if ("POST".equals(method) && "/ledger/entries/batch".equals(path)) {
            Object entries = body.get("entries");
            List<LedgerPublishService.BatchEntry> parsed = entries == null ? null
                    : ((List<?>) entries).stream()
                            .map(item -> objectMapperConvert(item, LedgerPublishService.BatchEntry.class))
                            .toList();
            return new LedgerPublishService.LedgerWriteRequest("BATCH", key,
                    null, null, null, null, parsed, null, null, null);
        }
        throw new BizException(BizCode.PARAM_INVALID, "预检不支持该写入口: " + method + " " + path);
    }

    private LedgerPublishService.TradeCommand toTradeCommand(Map<String, Object> body) {
        return new LedgerPublishService.TradeCommand(
                optLong(body.get("assetId")), optLong(body.get("cashAccountId")),
                str(body.get("side")), optDecimal(body.get("qty")), optDecimal(body.get("price")),
                optDecimal(body.get("fee")), optDateTime(body.get("tradedAt")), str(body.get("remark")));
    }

    private LedgerPublishService.CashFlowCommand toCashFlowCommand(Map<String, Object> body) {
        return new LedgerPublishService.CashFlowCommand(
                optLong(body.get("cashAccountId")), str(body.get("type")), optDecimal(body.get("amount")),
                optDateTime(body.get("occurredAt")), str(body.get("remark")));
    }

    private <T> T objectMapperConvert(Object value, Class<T> type) {
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper =
                    new com.fasterxml.jackson.databind.ObjectMapper()
                            .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            return mapper.convertValue(value, type);
        } catch (Exception e) {
            throw new BizException(BizCode.PARAM_INVALID, "批量条目格式不合法");
        }
    }

    private static Long extractId(String path) {
        var matcher = java.util.regex.Pattern.compile("(\\d+)$").matcher(path);
        return matcher.find() ? Long.parseLong(matcher.group(1)) : null;
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Long optLong(Object value) {
        return value == null ? null : Long.valueOf(String.valueOf(value));
    }

    private static BigDecimal optDecimal(Object value) {
        return value == null ? null : new BigDecimal(String.valueOf(value));
    }

    private static LocalDateTime optDateTime(Object value) {
        if (value == null) {
            return null;
        }
        String raw = String.valueOf(value);
        try {
            return java.time.OffsetDateTime.parse(raw).toLocalDateTime();
        } catch (Exception e) {
            return LocalDateTime.parse(raw);
        }
    }

    // ===== 050：批次查询 =====

    @GetMapping("/ledger/batches/{batchId}")
    public Map<String, Object> batchResult(@PathVariable long batchId) {
        AstLedgerBatch batch = publishService.getBatch(batchId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchId", batch.getId());
        result.put("operation", batch.getOperation());
        result.put("state", batch.getState());
        result.put("ledgerVersion", batch.getPublishedVersion());
        result.put("inputVersion", batch.getInputVersion());
        result.put("publishedVersion", batch.getPublishedVersion());
        result.put("result", batch.getResultBody() == null ? null : publishService.readJson(batch.getResultBody()));
        result.put("error", batch.getErrorBody() == null ? null : publishService.readJson(batch.getErrorBody()));
        result.put("attemptNo", batch.getAttemptNo());
        result.put("createdAt", batch.getCreatedAt());
        result.put("updatedAt", batch.getUpdatedAt());
        return result;
    }

    /** §4.3.4-E：已发布 200，登记 202。 */
    private ResponseEntity<ApiResponse<Map<String, Object>>> respond(Map<String, Object> data) {
        boolean published = "PUBLISHED".equals(data.get("recomputeStatus"));
        ApiResponse<Map<String, Object>> body = ok(data);
        return ResponseEntity.status(published ? 200 : 202).body(body);
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
