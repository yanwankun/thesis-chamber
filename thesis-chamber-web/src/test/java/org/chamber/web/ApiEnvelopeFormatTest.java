package org.chamber.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 005 验收：成功请求与参数错误按统一响应包返回；traceId 透传；业务码映射 HTTP 状态。 */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiEnvelopeFormatTest {

    @Autowired
    TestRestTemplate rest;

    @SuppressWarnings("unchecked")
    @Test
    void successResponseUsesEnvelope() {
        ResponseEntity<Map> resp = rest.getForEntity("/test/ping", Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        Map<?, ?> body = resp.getBody();
        assertThat(body.get("code")).isEqualTo(0);
        assertThat(body.get("message")).isEqualTo("ok");
        assertThat(((Map<String, Object>) body.get("data")).get("pong")).isEqualTo("pong");
        String traceId = (String) body.get("traceId");
        assertThat(traceId).hasSize(12).matches("[0-9a-f]{12}");
        assertThat(resp.getHeaders().getFirst("X-Trace-Id")).isEqualTo(traceId);
    }

    @Test
    void invalidParamReturns1001With400() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> resp = rest.exchange("/test/echo", HttpMethod.POST,
                new HttpEntity<>("{\"text\":\"\"}", headers), Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(400);
        Map<?, ?> body = resp.getBody();
        assertThat(body.get("code")).isEqualTo(1001);
        assertThat((String) body.get("message")).contains("text");
        assertThat((String) body.get("traceId")).isNotBlank();
        assertThat(body.get("data")).isNull();
    }

    @Test
    void bizExceptionMapsToHttpStatus() {
        ResponseEntity<Map> resp = rest.getForEntity("/test/biz", Map.class);
        assertThat(resp.getStatusCode().value()).isEqualTo(404);
        assertThat(resp.getBody().get("code")).isEqualTo(3002);
    }
}