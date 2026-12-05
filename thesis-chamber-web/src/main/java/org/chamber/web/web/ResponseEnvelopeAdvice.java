package org.chamber.web.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;

/**
 * 005 统一包装：所有 @RestController 返回值自动套 ApiResponse（actuator 不走此链路）。
 * 控制器已返回 ApiResponse 时不重复包装；String 返回值按 JSON 字符串写出避免二次转义。
 */
@RestControllerAdvice(basePackages = {"org.chamber.app", "org.chamber.web"})
public class ResponseEnvelopeAdvice implements ResponseBodyAdvice<Object> {

    private final ObjectMapper objectMapper;

    public ResponseEnvelopeAdvice(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends org.springframework.http.converter.HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body,
                                  MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends org.springframework.http.converter.HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request,
                                  ServerHttpResponse response) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        if (traceId == null) {
            traceId = TraceIdFilter.newTraceId();
        }
        if (body instanceof ApiResponse<?>) {
            return body;
        }
        ApiResponse<Object> envelope = ApiResponse.ok(body, traceId);
        if (body instanceof String) {
            try {
                return objectMapper.writeValueAsString(envelope);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("序列化响应失败", e);
            }
        }
        return envelope;
    }
}