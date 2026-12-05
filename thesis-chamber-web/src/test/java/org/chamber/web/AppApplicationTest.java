package org.chamber.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 002 验收：应用上下文可装配，健康端点可访问（整体 UP 在 003 数据服务就绪后验证）。 */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppApplicationTest {

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Test
    void contextLoads() {
    }

    @Test
    void healthEndpointResponds() {
        Map<?, ?> body = rest.getForObject("http://localhost:" + port + "/api/v1/actuator/health", Map.class);
        assertThat(body).isNotNull();
        assertThat(body.get("status")).isNotNull();
    }
}