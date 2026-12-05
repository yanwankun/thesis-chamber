package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.chamber.web.TestMySqlDatabases;

@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminFxRateIntegrationTest {

    /** 每类独立 MySQL 测试库：先丢弃重建，再以独立上下文跑完整 Flyway 迁移。 */
    @DynamicPropertySource
    static void mysqlDatabase(DynamicPropertyRegistry registry) {
        TestMySqlDatabases.dropAndCreate("thesis_chamber_test_fxrate");
        registry.add("spring.datasource.url", () -> TestMySqlDatabases.jdbcUrl("thesis_chamber_test_fxrate"));
    }

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    JdbcTemplate jdbc;

    private String adminToken;

    @Test
    void adminCanBackfillRatesButCannotOverwriteAppliedValue() {
        String token = adminToken();
        LocalDate rateDate = LocalDate.now(ZONE).minusDays(1);

        Map<String, Object> created = exchange(HttpMethod.PUT,
                "/admin/fx-rates/USD/" + rateDate, token,
                Map.of("rate", "7.18000000", "reason", "首次初始化"));
        assertThat(created.get("status")).isEqualTo(200);
        assertThat(((Number) data(created).get("rate")).doubleValue()).isEqualTo(7.18);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM mkt_fx_rate
                WHERE base_ccy = 'USD' AND quote_ccy = 'CNY' AND rate_date = ?
                """, Integer.class, rateDate)).isEqualTo(1);

        jdbc.update("""
                UPDATE mkt_fx_rate SET applied_at = CURRENT_TIMESTAMP
                WHERE base_ccy = 'USD' AND rate_date = ?
                """, rateDate);
        Map<String, Object> immutable = exchange(HttpMethod.PUT,
                "/admin/fx-rates/USD/" + rateDate, token,
                Map.of("rate", "7.19000000", "reason", "错误修订"));
        assertThat(immutable.get("status")).isEqualTo(422);
        assertThat(code(immutable)).isEqualTo(4021);

        Map<String, Object> cny = exchange(HttpMethod.PUT,
                "/admin/fx-rates/CNY/" + rateDate, token,
                Map.of("rate", "1", "reason", "非法本位币汇率"));
        assertThat(cny.get("status")).isEqualTo(422);
        assertThat(code(cny)).isEqualTo(4003);
    }

    @Test
    void syncReportsDisabledProviderWithoutPretendingItSucceeded() {
        String token = adminToken();
        String today = LocalDate.now(ZONE).toString();
        Map<String, Object> response = exchange(HttpMethod.POST, "/admin/fx-rates/sync", token,
                Map.of("currency", "USDT", "from", today, "to", today));

        assertThat(response.get("status")).isEqualTo(200);
        assertThat(data(response).get("providerEnabled")).isEqualTo(false);
        assertThat(data(response).get("succeeded")).isEqualTo(0);
        assertThat(data(response).get("failed")).isEqualTo(1);
        assertThat(string(data(response))).contains("fx.http.enabled=false");
    }

    private String adminToken() {
        if (adminToken == null) {
            exchange(HttpMethod.POST, "/auth/bootstrap/admin", null,
                    Map.of("username", "fx_admin", "password", "AdminPass!2026"));
            Map<String, Object> login = exchange(HttpMethod.POST, "/auth/login", null,
                    Map.of("username", "fx_admin", "password", "AdminPass!2026"));
            assertThat(login.get("status")).isEqualTo(200);
            adminToken = token(login);
        }
        return adminToken;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> exchange(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            headers.setBearerAuth(token);
        }
        HttpEntity<Object> entity = new HttpEntity<>(body == null ? Map.of() : body, headers);
        ResponseEntity<Map<String, Object>> response = rest.exchange(url(path), method, entity,
                (Class<Map<String, Object>>) (Class<?>) Map.class);
        return Map.of("status", response.getStatusCode().value(),
                "body", response.getBody() == null ? Map.of() : response.getBody());
    }

    private Map<?, ?> data(Map<String, Object> response) {
        return (Map<?, ?>) ((Map<?, ?>) response.get("body")).get("data");
    }

    private Number code(Map<String, Object> response) {
        return (Number) ((Map<?, ?>) response.get("body")).get("code");
    }

    private String token(Map<String, Object> response) {
        return (String) ((Map<?, ?>) data(response)).get("token");
    }

    private String string(Object value) {
        return String.valueOf(value);
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api/v1" + path;
    }
}
