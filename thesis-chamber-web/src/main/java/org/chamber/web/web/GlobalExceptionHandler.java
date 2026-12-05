package org.chamber.web.web;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.stream.Collectors;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;

/** 全局异常处理：业务码 ↔ HTTP 状态（技术方案 §4.5），统一响应包输出。 */
@RestControllerAdvice(basePackages = {"org.chamber.app", "org.chamber.web"})
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public void rethrowAccessDenied(org.springframework.security.access.AccessDeniedException e)
            throws org.springframework.security.access.AccessDeniedException {
        throw e;
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Object>> handleBiz(BizException e, HttpServletRequest request) {
        String traceId = traceId(request);
        log.warn("[{}] 业务异常 code={} message={}", traceId, e.bizCode().code(), e.getMessage());
        return ResponseEntity.status(e.bizCode().httpStatus())
                .body(ApiResponse.error(e.bizCode(), e.getMessage(), e.data(), traceId));
    }

    @ExceptionHandler({
            MethodArgumentNotValidException.class,
            BindException.class,
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class,
            MethodArgumentTypeMismatchException.class,
            IllegalArgumentException.class
    })
    public ResponseEntity<ApiResponse<Object>> handleParam(Exception e, HttpServletRequest request) {
        String message = BizCode.PARAM_INVALID.defaultMessage();
        if (e instanceof MethodArgumentNotValidException valid) {
            message = valid.getBindingResult().getFieldErrors().stream()
                    .map(GlobalExceptionHandler::formatFieldError)
                    .collect(Collectors.joining("; "));
            if (message.isBlank()) {
                message = BizCode.PARAM_INVALID.defaultMessage();
            }
        } else if (e instanceof BindException bind) {
            message = bind.getFieldErrors().stream()
                    .map(GlobalExceptionHandler::formatFieldError)
                    .collect(Collectors.joining("; "));
        } else if (e instanceof HttpMessageNotReadableException unreadable) {
            message = "请求体不可读: " + unreadable.getMostSpecificCause().getMessage();
        } else if (e instanceof MissingServletRequestParameterException missing) {
            message = "缺少必填参数: " + missing.getParameterName();
        } else if (e instanceof MethodArgumentTypeMismatchException mismatch) {
            message = "参数类型错误: " + mismatch.getName();
        } else if (e.getMessage() != null && !e.getMessage().isBlank()) {
            message = e.getMessage();
        }
        log.warn("[{}] 参数异常 type={} message={}", traceId(request), e.getClass().getSimpleName(), e.getMessage());
        return ResponseEntity.status(BizCode.PARAM_INVALID.httpStatus())
                .body(ApiResponse.error(BizCode.PARAM_INVALID, message, null, traceId(request)));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleUnknown(Exception e, HttpServletRequest request) {
        String traceId = traceId(request);
        log.error("[{}] 未处理异常", traceId, e);
        return ResponseEntity.status(BizCode.INTERNAL_ERROR.httpStatus())
                .body(ApiResponse.error(BizCode.INTERNAL_ERROR, BizCode.INTERNAL_ERROR.defaultMessage(), null, traceId));
    }

    private static String formatFieldError(FieldError error) {
        return error.getField() + ": " + error.getDefaultMessage();
    }

    private static String traceId(HttpServletRequest request) {
        String traceId = (String) request.getAttribute(TraceIdFilter.MDC_KEY);
        return traceId != null ? traceId : TraceIdFilter.newTraceId();
    }
}
