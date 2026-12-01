package org.chamber.app;

import jakarta.validation.constraints.NotBlank;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 仅测试使用：验证统一响应包 / 错误映射 / traceId。 */
@RestController
@RequestMapping("/test")
@Validated
public class EnvelopeTestController {

    public record EchoRequest(@NotBlank String text) {
    }

    @GetMapping("/ping")
    public Map<String, String> ping() {
        return Map.of("pong", "pong");
    }

    @PostMapping("/echo")
    public EchoRequest echo(@Validated @RequestBody EchoRequest request) {
        return request;
    }

    @GetMapping("/biz")
    public Map<String, String> biz() {
        throw new BizException(BizCode.NOT_FOUND);
    }
}