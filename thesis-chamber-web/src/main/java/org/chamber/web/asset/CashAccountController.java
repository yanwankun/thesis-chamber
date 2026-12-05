package org.chamber.web.asset;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.asset.CashAccountService;

/** 051～053/066：现金账户接口。 */
@RestController
@RequestMapping
public class CashAccountController {
    private final CashAccountService cashAccountService;

    public CashAccountController(CashAccountService cashAccountService) {
        this.cashAccountService = cashAccountService;
    }

    public record CreateBody(String currency, String accountName, BigDecimal openingBalance,
                             LocalDateTime openedAt) {}
    public record UpdateBody(String accountName, BigDecimal openingBalance, String status,
            Boolean locked, Boolean hidden) {}

    @PostMapping("/cash-accounts")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> create(
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestBody CreateBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        return ok(cashAccountService.create(idempotencyKey,
                new CashAccountService.CreateRequest(body.currency(), body.accountName(),
                        body.openingBalance(), body.openedAt())));
    }

    @GetMapping("/cash-accounts")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> list() {
        return ok(cashAccountService.list());
    }

    @PutMapping("/cash-accounts/{id}")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> update(@PathVariable long id,
                                                   @RequestBody UpdateBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        return ok(cashAccountService.update(id,
                new CashAccountService.UpdateRequest(body.accountName(), body.openingBalance(), body.status(),
                        body.locked(), body.hidden())));
    }


    public record UnlockTransferBody(Long toAccountId, java.math.BigDecimal amount, String remark) {}

    /** 解锁转出：从锁定账户转到另一个同币种现金账户（唯一绕过锁定的出账路径）。 */
    @PostMapping("/cash-accounts/{id}/unlock-transfer")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> unlockTransfer(
            @PathVariable long id,
            @org.springframework.web.bind.annotation.RequestHeader(value = "Idempotency-Key", required = false)
            String idempotencyKey,
            @RequestBody UnlockTransferBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        return ok(cashAccountService.unlockTransfer(idempotencyKey,
                new CashAccountService.UnlockTransferRequest(id, body.toAccountId(),
                        body.amount(), body.remark())));
    }

    @GetMapping("/cash-accounts/{id}/daily-flow")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Map<String, Object>> dailyFlow(@PathVariable long id,
                                                      @RequestParam @NotNull LocalDate from,
                                                      @RequestParam @NotNull LocalDate to) {
        return ok(cashAccountService.dailyFlow(id, from, to));
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
