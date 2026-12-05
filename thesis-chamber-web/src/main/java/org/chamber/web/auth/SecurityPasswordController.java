package org.chamber.web.auth;

import java.util.Map;

import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.auth.SecurityPasswordService;

/** 二级安全密码接口：设置 / 修改 / 重置 / 验证 / 状态。 */
@RestController
@RequestMapping("/auth/security-password")
public class SecurityPasswordController {

    private final SecurityPasswordService service;

    public SecurityPasswordController(SecurityPasswordService service) {
        this.service = service;
    }

    public record SetupBody(String password) {}
    public record ChangeBody(String oldPassword, String newPassword) {}
    public record ResetBody(String loginPassword, String newPassword) {}
    public record VerifyBody(String password) {}

    @PostMapping("/setup")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> setup(@RequestBody SetupBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        service.setup(body.password());
        return ok(null);
    }

    @PostMapping("/change")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> change(@RequestBody ChangeBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        service.change(body.oldPassword(), body.newPassword());
        return ok(null);
    }

    @PostMapping("/reset")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> reset(@RequestBody ResetBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        service.resetWithLoginPassword(body.loginPassword(), body.newPassword());
        return ok(null);
    }

    @PostMapping("/verify")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<SecurityPasswordService.VerifyResponse>> verify(@RequestBody VerifyBody body) {
        if (body == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        return ok(service.verify(body.password()));
    }

    @GetMapping("/status")
    @PreAuthorize("hasRole('USER') or hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<SecurityPasswordService.StatusResponse>> status() {
        return ok(service.status());
    }

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        ApiResponse<T> body = ApiResponse.ok(data, traceId != null ? traceId : "");
        return ResponseEntity.status(body.code() == 0 ? 200 : body.code()).body(body);
    }
}
