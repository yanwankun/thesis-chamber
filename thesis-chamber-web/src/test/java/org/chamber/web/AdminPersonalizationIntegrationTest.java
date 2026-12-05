package org.chamber.web;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import org.chamber.infra.market.StaticMarketDataProvider;
import org.chamber.web.TestMySqlDatabases;
import org.chamber.app.valuation.ValuationTaskLock;

/**
 * 任务 093～108 集成回归：管理台只读/配置/币种/调度/告警 + 收藏与常看。
 * 使用真实 HTTP 入口、Flyway 迁移、安全权限和租户过滤。
 */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AdminPersonalizationIntegrationTest {

    /** 每类独立 MySQL 测试库：先丢弃重建，再以独立上下文跑完整 Flyway 迁移。 */
    @DynamicPropertySource
    static void mysqlDatabase(DynamicPropertyRegistry registry) {
        TestMySqlDatabases.dropAndCreate("thesis_chamber_test_personal");
        registry.add("spring.datasource.url", () -> TestMySqlDatabases.jdbcUrl("thesis_chamber_test_personal"));
    }


    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    org.chamber.app.valuation.ValuationTaskLock valuationLock;

    private String adminToken;
    private String userToken;
    private long userId;
    private long groupId;
    private long secondGroupId;
    private long favoriteItemId;

    @Test
    @Order(1)
    void bootstrapAdmin() {
        Map<String, Object> response = exchange(HttpMethod.POST, "/auth/bootstrap/admin", null,
                Map.of("username", "admin", "password", "AdminPass!2026"));
        assertThat(response.get("status")).isEqualTo(200);
        Map<String, Object> login = exchange(HttpMethod.POST, "/auth/login", null,
                Map.of("username", "admin", "password", "AdminPass!2026"));
        assertThat(login.get("status")).isEqualTo(200);
        adminToken = token(login);
    }

    @Test
    @Order(2)
    void createAndApproveUser() {
        Map<String, Object> registered = exchange(HttpMethod.POST, "/auth/register", null,
                Map.of("username", "personal_user", "password", "UserPass!123"));
        assertThat(registered.get("status")).isEqualTo(200);
        Map<?, ?> data = ((Map<?, ?>) registered.get("body"));
        Number id = ((Number) ((Map<?, ?>) data.get("data")).get("id"));
        userId = id.longValue();
        assertThat(exchange(HttpMethod.POST, "/admin/users/" + userId + "/approve", adminToken,
                Map.of("reason", "integration")).get("status")).isEqualTo(200);
        Map<String, Object> login = exchange(HttpMethod.POST, "/auth/login", null,
                Map.of("username", "personal_user", "password", "UserPass!123"));
        userToken = token(login);
    }

    @Test
    @Order(3)
    void registrationAndDatasourceConfigsHaveAdminRoleAndNoSecret() {
        assertThat(exchange(HttpMethod.GET, "/admin/config/registration", userToken, null).get("status"))
                .isEqualTo(403);
        Map<String, Object> registration = exchange(HttpMethod.GET, "/admin/config/registration", adminToken, null);
        assertThat(registration.get("status")).isEqualTo(200);
        Map<?, ?> registrationData = data(registration);
        assertThat(registrationData.get("approvalRequired")).isEqualTo(true);
        assertThat(registrationData.get("readonly")).isEqualTo(true);

        // 先证明凭据会被 PUT 拒绝，随后有效配置仍保持原值。
        Map<String, Object> invalid = Map.of(
                "defaultProvider", "StaticMarketDataProvider",
                "providers", List.of(Map.of("provider", "StaticMarketDataProvider", "enabled", true,
                        "timeoutMs", 3000, "maxRetries", 1,
                        "params", Map.of("apiKey", "must-not-store"))));
        assertThat(exchange(HttpMethod.PUT, "/admin/config/datasources", adminToken, invalid).get("status"))
                .isEqualTo(400);
        Map<String, Object> config = exchange(HttpMethod.GET, "/admin/config/datasources", adminToken, null);
        assertThat(config.get("status")).isEqualTo(200);
        assertThat(string(data(config))).doesNotContain("must-not-store");
    }

    @Test
    @Order(4)
    void auditLogsShowSuccessAndRejectedEventsWithPagination() {
        jdbc.update("""
                INSERT INTO sys_audit_log
                (operator_id, operator_role, target_user_id, action, result, reason, ip, occurred_at)
                VALUES (0, 'SYSTEM', ?, 'UNAUTHORIZED', 'REJECTED', 'integration rejected', '127.0.0.1', CURRENT_TIMESTAMP)
                """, userId);
        Map<String, Object> rejected = exchange(HttpMethod.GET,
                "/admin/audit-logs?action=UNAUTHORIZED&result=REJECTED&pageNo=1&pageSize=10", adminToken, null);
        assertThat(rejected.get("status")).isEqualTo(200);
        Map<?, ?> rejectedData = data(rejected);
        assertThat(((Number) rejectedData.get("total")).longValue()).isGreaterThanOrEqualTo(1);
        assertThat(((List<?>) rejectedData.get("items"))).isNotEmpty();

        Map<String, Object> approved = exchange(HttpMethod.GET,
                "/admin/audit-logs?action=APPROVE&pageNo=1&pageSize=10", adminToken, null);
        assertThat(approved.get("status")).isEqualTo(200);
        Map<?, ?> approvedData = data(approved);
        assertThat(((Number) approvedData.get("total")).longValue()).isGreaterThanOrEqualTo(1);
    }

    @Test
    @Order(5)
    void currencyLifecycleSyncsWithUserCandidate() {
        Map<String, Object> created = exchange(HttpMethod.POST, "/admin/fx-currencies", adminToken,
                Map.of("code", "EUR", "name", "欧元", "symbol", "€", "rateScale", 4, "sortNo", 50));
        assertThat(created.get("status")).isEqualTo(200);
        Map<String, Object> duplicate = exchange(HttpMethod.POST, "/admin/fx-currencies", adminToken,
                Map.of("code", "EUR", "name", "重复欧元", "symbol", "€", "rateScale", 4, "sortNo", 51));
        assertThat(duplicate.get("status")).isEqualTo(409);
        assertThat(code(duplicate)).isEqualTo(4016);

        Map<String, Object> userCandidates = exchange(HttpMethod.GET, "/fx-currencies", userToken, null);
        assertThat(string(data(userCandidates))).contains("EUR");

        Map<String, Object> immutable = exchange(HttpMethod.PUT, "/admin/fx-currencies/EUR", adminToken,
                Map.of("code", "GBP", "name", "错误修改", "symbol", "£"));
        assertThat(immutable.get("status")).isEqualTo(422);
        assertThat(code(immutable)).isEqualTo(4021);

        Map<String, Object> baseDisable = exchange(HttpMethod.PUT, "/admin/fx-currencies/CNY", adminToken,
                Map.of("enabled", false));
        assertThat(baseDisable.get("status")).isEqualTo(422);
        assertThat(code(baseDisable)).isEqualTo(4003);

        assertThat(exchange(HttpMethod.DELETE, "/admin/fx-currencies/EUR", adminToken, null).get("status"))
                .isEqualTo(200);
        jdbc.update("""
                INSERT INTO ast_cash_account
                (user_id, currency, account_name, opening_balance, opened_at, status)
                VALUES (?, 'USD', '美元账户', 0, '2026-01-01T00:00:00', 'ACTIVE')
                """, userId);
        assertThat(exchange(HttpMethod.DELETE, "/admin/fx-currencies/USD", adminToken, null).get("status"))
                .isEqualTo(409);
    }

    @Test
    @Order(6)
    void favoriteGroupsAndMembersAreTenantScopedResolvedAndPaginated() {
        Map<String, Object> created = exchange(HttpMethod.POST, "/favorites", userToken,
                Map.of("name", "科技观察", "sortNo", 2));
        assertThat(created.get("status")).isEqualTo(200);
        groupId = id(data(created));
        Map<String, Object> duplicate = exchange(HttpMethod.POST, "/favorites", userToken,
                Map.of("name", "科技观察"));
        assertThat(duplicate.get("status")).isEqualTo(400);

        Map<String, Object> second = exchange(HttpMethod.POST, "/favorites", userToken,
                Map.of("name", "第二组", "sortNo", 1));
        secondGroupId = id(data(second));
        Map<String, Object> added = exchange(HttpMethod.POST, "/favorites/" + groupId + "/items", userToken,
                Map.of("items", List.of(
                        Map.of("marketCode", "SSE", "symbol", "600519.SH", "sortNo", 2),
                        Map.of("marketCode", "SSE", "symbol", "600519.SH", "sortNo", 1),
                        Map.of("marketCode", "NOPE", "symbol", "MISSING"))));
        assertThat(added.get("status")).isEqualTo(400);

        Map<String, Object> valid = exchange(HttpMethod.POST, "/favorites/" + groupId + "/items", userToken,
                Map.of("items", List.of(
                        Map.of("marketCode", "SSE", "symbol", "600519.SH", "sortNo", 2),
                        Map.of("marketCode", "BINANCE", "symbol", "BTC", "sortNo", 1))));
        assertThat(valid.get("status")).isEqualTo(200);
        Map<?, ?> validData = data(valid);
        assertThat(validData.get("added")).isEqualTo(2);
        assertThat(validData.get("skipped")).isEqualTo(0);

        // 分组元信息不随成员分页变化；目录缺失仍返回并标 catalogMiss。
        Map<String, Object> page = exchange(HttpMethod.GET,
                "/favorites/" + groupId + "?pageNo=1&pageSize=1", userToken, null);
        Map<?, ?> pageData = data(page);
        assertThat(pageData.get("total")).isEqualTo(2);
        assertThat(pageData.get("pageNo")).isEqualTo(1);
        assertThat(pageData.get("pageSize")).isEqualTo(1);
        Map<?, ?> pageItem = ((Map<?, ?>) ((List<?>) pageData.get("items")).get(0));
        assertThat(pageItem.get("resolved")).isEqualTo(true);
        assertThat(pageItem.get("catalogMiss")).isEqualTo(false);

        // 同一标的加入第二组后，删除第一组成员不影响第二组。
        Map<String, Object> addSecond = exchange(HttpMethod.POST, "/favorites/" + secondGroupId + "/items", userToken,
                Map.of("items", List.of(Map.of("marketCode", "SSE", "symbol", "600519.SH"))));
        assertThat(addSecond.get("status")).isEqualTo(200);
        favoriteItemId = ((Number) pageItem.get("itemId")).longValue();
        assertThat(exchange(HttpMethod.DELETE,
                "/favorites/" + groupId + "/items/" + favoriteItemId, userToken, null).get("status")).isEqualTo(200);
        assertThat(((Number) data(exchange(HttpMethod.GET, "/favorites/" + secondGroupId, userToken, null))
                .get("total")).longValue()).isEqualTo(1);

        Map<String, Object> renamed = exchange(HttpMethod.PUT, "/favorites/" + groupId, userToken,
                Map.of("name", "科技与制造", "sortNo", 0));
        assertThat(data(renamed).get("name")).isEqualTo("科技与制造");
        assertThat(exchange(HttpMethod.DELETE, "/favorites/" + groupId, userToken, null).get("status"))
                .isEqualTo(200);
        assertThat(((Number) data(exchange(HttpMethod.GET, "/favorites", userToken, null)).get("total"))
                .longValue()).isEqualTo(1);
    }

    @Test
    @Order(7)
    void watchItemsArePersistedOverwrittenAndLimited() {
        Map<String, Object> saved = exchange(HttpMethod.PUT, "/watch-items", userToken,
                Map.of("items", List.of(
                        Map.of("marketCode", "SGE", "symbol", "AU9999"),
                        Map.of("marketCode", "BINANCE", "symbol", "BTC"))));
        assertThat(saved.get("status")).isEqualTo(200);
        Map<?, ?> savedData = data(saved);
        assertThat(((List<?>) savedData.get("items")).size()).isEqualTo(2);
        assertThat(savedData.get("limit")).isEqualTo(8);


        Map<String, Object> overwritten = exchange(HttpMethod.PUT, "/watch-items", userToken,
                Map.of("items", List.of(Map.of("marketCode", "SSE", "symbol", "600519.SH"))));
        assertThat(((List<?>) data(overwritten).get("items")).size()).isEqualTo(1);

        Map<String, Object> duplicate = exchange(HttpMethod.PUT, "/watch-items", userToken,
                Map.of("items", List.of(
                        Map.of("marketCode", "SSE", "symbol", "600519.SH"),
                        Map.of("marketCode", "SSE", "symbol", "600519.SH"))));
        assertThat(duplicate.get("status")).isEqualTo(400);

        List<Map<String, Object>> nine = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) {
            nine.add(Map.of("marketCode", "SGE", "symbol", i == 0 ? "AU9999" : "AU9999" + i));
        }
        Map<String, Object> overLimit = exchange(HttpMethod.PUT, "/watch-items", userToken,
                Map.of("items", nine));
        assertThat(overLimit.get("status")).isEqualTo(400);
    }

    @Test
    @Order(8)
    void valuationStatusAndManualRecalculateShareTaskLock() {
        Map<String, Object> status = exchange(HttpMethod.GET, "/admin/valuation/status", adminToken, null);
        assertThat(status.get("status")).isEqualTo(200);
        assertThat(string(data(status))).contains("IDLE").contains("StaticMarketDataProvider");
        assertThat(exchange(HttpMethod.GET, "/admin/valuation/status", userToken, null).get("status"))
                .isEqualTo(403);

        Map<String, Object> from = Map.of("from", "2026-01-01T00:00:00", "to", "2026-01-01T02:00:00");
        Map<String, Object> recalculated = exchange(HttpMethod.POST, "/admin/valuation/recalculate",
                adminToken, from);
        assertThat(recalculated.get("status")).isEqualTo(200);
        assertThat(data(recalculated).get("accepted")).isEqualTo(true);

        // 外层持锁时，同类手动任务必须跳过；响应必须明确 accepted=false。
        Map<String, Object>[] locked = new Map[1];
        valuationLock.tryRun(() -> locked[0] =
                exchange(HttpMethod.POST, "/admin/valuation/recalculate", adminToken, from));
        assertThat(locked[0].get("status")).isEqualTo(200);
        assertThat(data(locked[0]).get("accepted")).isEqualTo(false);

        jdbc.update("""
                INSERT INTO val_reconciliation_log
                (user_id, valuation_id, path_a_daily, path_b_daily, diff, alerted,
                 alert_type, source, message, resolved)
                VALUES (?, 0, 1, 0, 1, 1, 'CASH_RECONCILE_MISMATCH', 'TEST',
                        'filtered-alert-probe', 0)
                """, userId);
        Map<String, Object> alerts = exchange(HttpMethod.GET,
                "/admin/alerts?type=CASH_RECONCILE_MISMATCH&pageNo=1&pageSize=20", adminToken, null);
        assertThat(alerts.get("status")).isEqualTo(200);
        List<?> alertItems = (List<?>) data(alerts).get("items");
        assertThat(alertItems).anySatisfy(item ->
                assertThat(((Map<?, ?>) item).get("message")).isEqualTo("filtered-alert-probe"));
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

    private String string(Object value) {
        return String.valueOf(value);
    }

    private Number code(Map<String, Object> response) {
        return (Number) ((Map<?, ?>) response.get("body")).get("code");
    }

    private long id(Object data) {
        return ((Number) ((Map<?, ?>) data).get("id")).longValue();
    }

    private String token(Map<String, Object> response) {
        return (String) ((Map<?, ?>) data(response)).get("token");
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api/v1" + path;
    }
}











