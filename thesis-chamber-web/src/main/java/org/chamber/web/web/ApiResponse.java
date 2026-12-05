package org.chamber.web.web;

import org.chamber.app.web.BizCode;

/** 统一响应包（技术方案 §4.1）：code=0 成功；金额/数量字段一律字符串由 DTO 层保证。 */
public record ApiResponse<T>(int code, String message, T data, String traceId) {
    public static <T> ApiResponse<T> ok(T data, String traceId) {
        return new ApiResponse<>(BizCode.OK.code(), BizCode.OK.defaultMessage(), data, traceId);
    }

    public static <T> ApiResponse<T> error(BizCode bizCode, String message, Object data, String traceId) {
        @SuppressWarnings("unchecked")
        T typedData = (T) data;
        return new ApiResponse<>(bizCode.code(), message, typedData, traceId);
    }

    public static <T> ApiResponse<T> error(BizCode bizCode, String message, String traceId) {
        return error(bizCode, message, null, traceId);
    }
}
