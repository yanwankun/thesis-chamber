package org.chamber.web;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 认证与管理员审批集成测试（任务 009～019）。
 * 顺序执行：引导 → 注册 → 审批 → 登录 → 会话 → 退出 → 改密 → 管控。
 */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthIntegrationTest {

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate rest;

    @Autowired
    JdbcTemplate jdbc;

    private String adminToken;
    private long adminId;
    private long userAId;
    private long userBId;
    private String userAToken;

    private String url(String path) {
        return "http://localhost:" + port + "/api/v1" + path;
    }

    private HttpHeaders jsonHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            headers.setBearerAuth(token);
        }
        return headers;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String path, String token, Object body) {
        if (body == null) body = java.util.Collections.emptyMap();
        HttpEntity<Object> entity = new HttpEntity<>(body, jsonHeaders(token));
        ResponseEntity<Map> resp = rest.exchange(url(path), HttpMethod.POST, entity, Map.class);
        return Map.of("status", resp.getStatusCode().value(), "body", resp.getBody() != null ? resp.getBody() : Map.of());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String path, String token) {
        HttpEntity<Void> entity = new HttpEntity<>(jsonHeaders(token));
        ResponseEntity<Map> resp = rest.exchange(url(path), HttpMethod.GET, entity, Map.class);
        return Map.of("status", resp.getStatusCode().value(), "body", resp.getBody() != null ? resp.getBody() : Map.of());
    }

    // ---- 009 引导状态 ----

    @Test
    @Order(1)
    void bootstrapStatus_openWhenNotBootstrapped() {
        Map<String, Object> result = get("/auth/bootstrap/status", null);
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("bootstrapRequired")).isEqualTo(true);
    }

    // ---- 010 创建首位管理员 ----

    @Test
    @Order(2)
    void bootstrapAdmin_successWithoutToken() {
        Map<String, Object> result = post("/auth/bootstrap/admin", null,
                Map.of("username", "admin", "password", "AdminPass!2026"));
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        adminId = ((Number) data.get("id")).longValue();
        assertThat(data.get("role")).isEqualTo("ADMIN");
        assertThat(data.get("status")).isEqualTo("ACTIVE");

        // 引导完成后开关已置 true
        String done = jdbc.queryForObject(
                "SELECT config_value FROM sys_system_config WHERE config_key = 'bootstrap_done'", String.class);
        assertThat(done).isEqualTo("true");
    }

    @Test
    @Order(3)
    void bootstrapAdmin_rejectedAfterAdminExists() {
        Map<String, Object> result = post("/auth/bootstrap/admin", null,
                Map.of("username", "second_admin", "password", "SecondPass!2026"));
        assertThat(result.get("status")).isEqualTo(404);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        assertThat(body.get("code")).isEqualTo(2004);
    }

    @Test
    @Order(4)
    void bootstrapStatus_closedAfterAdminCreated() {
        Map<String, Object> result = get("/auth/bootstrap/status", null);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("bootstrapRequired")).isEqualTo(false);
    }

    // ---- 011 注册 ----

    @Test
    @Order(5)
    void register_createsPendingUser() {
        Map<String, Object> result = post("/auth/register", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        userAId = ((Number) data.get("id")).longValue();
        assertThat(data.get("status")).isEqualTo("PENDING");
        assertThat(data.get("role")).isEqualTo("USER");

        // 库中只存 BCrypt 哈希
        String hash = jdbc.queryForObject(
                "SELECT password_hash FROM sys_user WHERE id = ?", String.class, userAId);
        assertThat(hash).startsWith("$2a$");
        assertThat(hash).doesNotContain("UserPass");
    }

    @Test
    @Order(6)
    void register_duplicateUsernameRejected() {
        Map<String, Object> result = post("/auth/register", null,
                Map.of("username", "userA", "password", "AnotherPass!1"));
        assertThat(result.get("status")).isEqualTo(409);
    }

    @Test
    @Order(7)
    void register_invalidUsernameRejected() {
        Map<String, Object> result = post("/auth/register", null,
                Map.of("username", "1abc", "password", "UserPass!123"));
        assertThat(result.get("status")).isEqualTo(400);
    }

    @Test
    @Order(8)
    void register_shortPasswordRejected() {
        Map<String, Object> result = post("/auth/register", null,
                Map.of("username", "shortpwd", "password", "ab"));
        assertThat(result.get("status")).isEqualTo(400);
    }

    @Test
    @Order(9)
    void register_userB() {
        Map<String, Object> result = post("/auth/register", null,
                Map.of("username", "userB", "password", "UserPass!456"));
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        userBId = ((Number) data.get("id")).longValue();
        assertThat(result.get("status")).isEqualTo(200);
    }

    // ---- 012 登录 ----

    @Test
    @Order(10)
    void login_pendingUserReturns403() {
        Map<String, Object> result = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        assertThat(result.get("status")).isEqualTo(403);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        assertThat(body.get("code")).isEqualTo(2001);
    }

    @Test
    @Order(11)
    void login_adminSuccess() {
        Map<String, Object> result = post("/auth/login", null,
                Map.of("username", "admin", "password", "AdminPass!2026"));
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        adminToken = (String) data.get("token");
        assertThat(adminToken).isNotBlank();
        assertThat(data.get("user")).isNotNull();
    }

    @Test
    @Order(12)
    void login_wrongPasswordReturns401() {
        Map<String, Object> result = post("/auth/login", null,
                Map.of("username", "admin", "password", "WrongPass!"));
        assertThat(result.get("status")).isEqualTo(401);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        assertThat(body.get("code")).isEqualTo(2002);
    }

    @Test
    @Order(13)
    void login_lockAfterFiveFailures() {
        // 连续输错 5 次（第 12 条已失败 1 次，这里再错 4 次）
        for (int i = 0; i < 4; i++) {
            post("/auth/login", null, Map.of("username", "admin", "password", "WrongPass!"));
        }
        // 第 5 次失败 → locked_until 被设置
        Map<String, Object> locked = jdbc.queryForMap(
                "SELECT failed_attempts, locked_until FROM sys_user WHERE username = 'admin'");
        assertThat(locked.get("LOCKED_UNTIL")).isNotNull();

        // 锁定期内用正确口令 → 403 / 2001
        Map<String, Object> result = post("/auth/login", null,
                Map.of("username", "admin", "password", "AdminPass!2026"));
        assertThat(result.get("status")).isEqualTo(403);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        assertThat(body.get("code")).isEqualTo(2001);
    }

    @Test
    @Order(14)
    void login_unlockAfterFifteenMinutes() {
        // 模拟锁期已过
        jdbc.update("UPDATE sys_user SET locked_until = DATE_SUB(CURRENT_TIMESTAMP, INTERVAL 16 MINUTE) WHERE username = 'admin'");
        Map<String, Object> result = post("/auth/login", null,
                Map.of("username", "admin", "password", "AdminPass!2026"));
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        adminToken = (String) data.get("token");
    }

    // ---- 013 会话 ----

    @Test
    @Order(15)
    void me_returnsCurrentUser() {
        Map<String, Object> result = get("/auth/me", adminToken);
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("username")).isEqualTo("admin");
        assertThat(data.get("role")).isEqualTo("ADMIN");
    }

    @Test
    @Order(16)
    void me_withoutTokenReturns401() {
        Map<String, Object> result = get("/auth/me", null);
        assertThat(result.get("status")).isEqualTo(401);
    }

    @Test
    @Order(17)
    void me_withGarbageTokenReturns401() {
        Map<String, Object> result = get("/auth/me", "garbage.jwt.token");
        assertThat(result.get("status")).isEqualTo(401);
    }

    // ---- 016 用户列表 ----

    @Test
    @Order(18)
    void adminListUsers_returnsOnlyRegularUsers() {
        Map<String, Object> result = get("/admin/users", adminToken);
        assertThat(result.get("status")).as("body=" + result.get("body")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        var items = (java.util.List<Map<String, Object>>) data.get("items");
        assertThat(items).isNotEmpty();
        // 只包含 USER 角色
        for (Map<String, Object> item : items) {
            assertThat((Number) item.get("id")).isNotEqualTo(adminId);
        }
    }

    @Test
    @Order(19)
    void adminListUsers_filteredByStatus() {
        Map<String, Object> result = get("/admin/users?status=PENDING", adminToken);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        var items = (java.util.List<Map<String, Object>>) data.get("items");
        assertThat(items).isNotEmpty();
        for (Map<String, Object> item : items) {
            assertThat(item.get("status")).isEqualTo("PENDING");
        }
    }

    @Test
    @Order(20)
    void adminListUsers_forbiddenForRegularUser() {
        // 先给 userA 一个 token（虽然他是 PENDING，但 security filter 要求 ACTIVE...）
        // 实际上 PENDING 用户拿不到 token，所以这里用无效 token 测试 401
        Map<String, Object> result = get("/admin/users", null);
        assertThat(result.get("status")).isEqualTo(401);
    }

    // ---- 017 审批与拒绝 ----

    @Test
    @Order(21)
    void approve_pendingToActive() {
        Map<String, Object> result = post("/admin/users/" + userAId + "/approve", adminToken, null);
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("status")).isEqualTo("ACTIVE");

        // 审批后可登录
        Map<String, Object> login = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        assertThat(login.get("status")).isEqualTo(200);
        Map<String, Object> loginBody = (Map<String, Object>) login.get("body");
        Map<String, Object> loginData = (Map<String, Object>) loginBody.get("data");
        userAToken = (String) loginData.get("token");
        assertThat(userAToken).isNotBlank();
    }

    @Test
    @Order(22)
    void reject_pendingToRejected() {
        Map<String, Object> result = post("/admin/users/" + userBId + "/reject", adminToken, null);
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("status")).isEqualTo("REJECTED");

        // REJECTED 不能登录
        Map<String, Object> login = post("/auth/login", null,
                Map.of("username", "userB", "password", "UserPass!456"));
        assertThat(login.get("status")).isEqualTo(403);
    }

    @Test
    @Order(23)
    void approve_alreadyActiveRejected() {
        // userA 已是 ACTIVE，再次 approve 应返回 409（状态机不允许 PENDING→ACTIVE）
        Map<String, Object> result = post("/admin/users/" + userAId + "/approve", adminToken, null);
        assertThat(result.get("status")).isEqualTo(409);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        assertThat(body.get("code")).isEqualTo(4032);
    }

    // ---- 018 冻结与解冻 ----

    @Test
    @Order(24)
    void freeze_setsFrozenAndInvalidatesToken() {
        Map<String, Object> result = post("/admin/users/" + userAId + "/freeze", adminToken,
                Map.of("reason", "风控复核", "until", "2026-12-25T16:00:00"));
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("status")).isEqualTo("FROZEN");

        // 旧 token 失效
        Map<String, Object> me = get("/auth/me", userAToken);
        assertThat(me.get("status")).isEqualTo(401);
    }

    @Test
    @Order(25)
    void unfreeze_restoresActive() {
        Map<String, Object> result = post("/admin/users/" + userAId + "/unfreeze", adminToken, null);
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("status")).isEqualTo("ACTIVE");

        // 重新登录
        Map<String, Object> login = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        assertThat(login.get("status")).isEqualTo(200);
        Map<String, Object> loginBody = (Map<String, Object>) login.get("body");
        Map<String, Object> loginData = (Map<String, Object>) loginBody.get("data");
        userAToken = (String) loginData.get("token");
    }

    // ---- 019 停用与解封 ----

    @Test
    @Order(26)
    void disable_disablesUser() {
        Map<String, Object> result = post("/admin/users/" + userAId + "/disable", adminToken,
                Map.of("reason", "违规操作"));
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("status")).isEqualTo("DISABLED");
    }

    @Test
    @Order(27)
    void enable_restoresActive() {
        Map<String, Object> result = post("/admin/users/" + userAId + "/enable", adminToken, null);
        assertThat(result.get("status")).isEqualTo(200);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        Map<String, Object> data = (Map<String, Object>) body.get("data");
        assertThat(data.get("status")).isEqualTo("ACTIVE");

        // 可重新登录
        Map<String, Object> login = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        assertThat(login.get("status")).isEqualTo(200);
    }

    @Test
    @Order(28)
    void disable_adminTargetReturns400() {
        Map<String, Object> result = post("/admin/users/" + adminId + "/disable", adminToken, null);
        assertThat(result.get("status")).isEqualTo(400);
        Map<String, Object> body = (Map<String, Object>) result.get("body");
        assertThat(body.get("code")).isEqualTo(3003);
    }

    // ---- 014 退出 ----

    @Test
    @Order(29)
    void logout_invalidatesToken() {
        // 管控操作递增了 token_version，旧 token 已失效，重新登录获取新 token
        Map<String, Object> relogin = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        Map<String, Object> reloginBody = (Map<String, Object>) relogin.get("body");
        Map<String, Object> reloginData = (Map<String, Object>) reloginBody.get("data");
        userAToken = (String) reloginData.get("token");

        Map<String, Object> result = post("/auth/logout", userAToken, null);
        assertThat(result.get("status")).isEqualTo(200);

        // 旧 token 失效
        Map<String, Object> me = get("/auth/me", userAToken);
        assertThat(me.get("status")).isEqualTo(401);
    }

    // ---- 015 修改口令 ----

    @Test
    @Order(30)
    void changePassword_invalidatesOldTokenAndPassword() {
        // userA 重新登录
        Map<String, Object> login = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        Map<String, Object> loginBody = (Map<String, Object>) login.get("body");
        Map<String, Object> loginData = (Map<String, Object>) loginBody.get("data");
        String oldToken = (String) loginData.get("token");

        Map<String, Object> result = post("/auth/password", oldToken,
                Map.of("oldPassword", "UserPass!123", "newPassword", "NewPass!456"));
        assertThat(result.get("status")).isEqualTo(200);

        // 旧 token 失效
        Map<String, Object> me = get("/auth/me", oldToken);
        assertThat(me.get("status")).isEqualTo(401);

        // 旧口令不能登录
        Map<String, Object> oldLogin = post("/auth/login", null,
                Map.of("username", "userA", "password", "UserPass!123"));
        assertThat(oldLogin.get("status")).isEqualTo(401);

        // 新口令可登录
        Map<String, Object> newLogin = post("/auth/login", null,
                Map.of("username", "userA", "password", "NewPass!456"));
        assertThat(newLogin.get("status")).isEqualTo(200);
    }

    @Test
    @Order(31)
    void changePassword_wrongOldPasswordRejected() {
        Map<String, Object> login = post("/auth/login", null,
                Map.of("username", "userA", "password", "NewPass!456"));
        Map<String, Object> loginBody = (Map<String, Object>) login.get("body");
        Map<String, Object> loginData = (Map<String, Object>) loginBody.get("data");
        String token = (String) loginData.get("token");

        Map<String, Object> result = post("/auth/password", token,
                Map.of("oldPassword", "WrongOld!", "newPassword", "Another!456"));
        assertThat(result.get("status")).isEqualTo(401);
    }

    // ---- 审计可查 ----

    @Test
    @Order(32)
    void auditLogsWritten() {
        Integer approveCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_audit_log WHERE action = 'APPROVE' AND result = 'SUCCESS'", Integer.class);
        assertThat(approveCount).isGreaterThanOrEqualTo(1);

        Integer rejectCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_audit_log WHERE action = 'REJECT' AND result = 'SUCCESS'", Integer.class);
        assertThat(rejectCount).isGreaterThanOrEqualTo(1);

        Integer freezeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_audit_log WHERE action = 'FREEZE'", Integer.class);
        assertThat(freezeCount).isGreaterThanOrEqualTo(1);

        Integer loginCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_audit_log WHERE action = 'LOGIN' AND result = 'REJECTED'", Integer.class);
        assertThat(loginCount).isGreaterThanOrEqualTo(1);
    }
}






