package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.chamber.app.admin.ValuationAdminService;
import org.chamber.app.admin.dto.ValuationRecalculateRequest;
import org.chamber.app.dashboard.CurveQueryService;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.dao.ledger.AstLedgerBatchMapper;
import org.chamber.app.ledger.LedgerCommandService;
import org.chamber.app.ledger.LedgerBatchWorker;
import org.chamber.app.ledger.LedgerEntryQueryService;
import org.chamber.app.ledger.LedgerPublishService;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.chamber.infra.market.StaticMarketDataProvider;
import org.chamber.web.TestMySqlDatabases;

/**
 * 任务 151～154：上线前核心回归门禁。
 * 151 使用真实 HTTP 验证越权与会话；152 验证连续 7 天账本重放；
 * 153 验证批次租约恢复、预检后并发写入和补偿重算；154 记录容量与读性能。
 */
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "ledger.price.reuse-hours=8760"
})
class PreLaunchAcceptanceIntegrationTest {

    @DynamicPropertySource
    static void mysqlCapacityEnvironment(DynamicPropertyRegistry registry) {
        String jdbcUrl = System.getenv("PRELAUNCH_MYSQL_JDBC_URL");
        if (jdbcUrl != null && !jdbcUrl.isBlank()) {
            registry.add("spring.datasource.url", () -> jdbcUrl);
            registry.add("spring.datasource.username", () -> System.getenv("PRELAUNCH_MYSQL_USERNAME"));
            registry.add("spring.datasource.password", () -> System.getenv("PRELAUNCH_MYSQL_PASSWORD"));
            registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
            return;
        }
        // 默认走本地 compose MySQL 的独立测试库（完整迁移链），每类一库保持隔离。
        TestMySqlDatabases.dropAndCreate("thesis_chamber_test_prelaunch");
        registry.add("spring.datasource.url", () -> TestMySqlDatabases.jdbcUrl("thesis_chamber_test_prelaunch"));
    }

    private static final long USER_A_ID = 990_100_001L;
    private static final long USER_B_ID = 990_100_002L;
    private static final long ADMIN_ID = 990_100_003L;
    private static final long PERFORMANCE_USER_ID = 990_100_004L;

    private static final long ACCOUNT_A_ID = 990_200_001L;
    private static final long ACCOUNT_B_ID = 990_200_002L;
    private static final long PUBLISH_ACCOUNT_ID = 990_200_003L;
    private static final long PERFORMANCE_ACCOUNT_ID = 990_200_004L;

    private static final long ASSET_A_ID = 990_300_001L;
    private static final long ASSET_B_ID = 990_300_002L;
    private static final long PUBLISH_ASSET_ID = 990_300_003L;
    private static final long PERFORMANCE_ASSET_BASE_ID = 990_310_000L;

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private LedgerCommandService commandService;
    @Autowired
    private LedgerBatchWorker batchWorker;
    @Autowired
    private LedgerPublishService publishService;
    @Autowired
    private AstLedgerBatchMapper batchMapper;
    @Autowired
    private ValuationAdminService valuationAdminService;
    @Autowired
    private CurveQueryService curveQueryService;
    @Autowired
    private LedgerEntryQueryService entryQueryService;
    @Autowired
    private RequestMappingHandlerMapping requestMappingHandlerMapping;

    @BeforeEach
    void setUp() {
        TenantContext.clear();
        clean();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        clean();
    }

    @Test
    void task150_runtimeMappingsMatchTechnicalContract() throws Exception {
        String design = Files.readString(Path.of("..", "第一阶段技术方案设计-终版.md"), StandardCharsets.UTF_8);
        var contract = java.util.regex.Pattern.compile("^\\| (GET|POST|PUT|DELETE|PATCH)\\s*\\|\\s*`([^`]+)`",
                java.util.regex.Pattern.MULTILINE).matcher(design);
        Set<String> expected = new TreeSet<>();
        while (contract.find()) expected.add(contract.group(1) + " " + contract.group(2));

        Set<String> registered = new TreeSet<>();
        requestMappingHandlerMapping.getHandlerMethods().forEach((mapping, handler) -> {
            if (!handler.getBeanType().getName().startsWith("org.chamber.app.")
                    || !handler.getBeanType().getSimpleName().endsWith("Controller")) return;
            var paths = mapping.getPathPatternsCondition();
            if (paths == null) throw new AssertionError("Path patterns are unavailable for " + handler);
            for (var method : mapping.getMethodsCondition().getMethods()) {
                for (String path : paths.getPatternValues()) {
                    if (!path.startsWith("/test/")) registered.add(method.name() + " " + path);
                }
            }
        });
        assertThat(expected).hasSize(72);
        assertThat(registered).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void task151_crossTenantRoleAndSessionRegressionUsesRealHttp() {
        seedUser(USER_A_ID, "prelaunch_a", "USER");
        seedUser(USER_B_ID, "prelaunch_b", "USER");
        seedUser(ADMIN_ID, "prelaunch_admin", "ADMIN");
        seedAccount(ACCOUNT_A_ID, USER_A_ID, "A-main");
        seedAccount(ACCOUNT_B_ID, USER_B_ID, "B-main");
        seedAsset(ASSET_A_ID, USER_A_ID, "BTC-A");
        seedAsset(ASSET_B_ID, USER_B_ID, "BTC-B");

        TenantContext.set(USER_B_ID);
        Map<String, Object> bFlow = commandService.submitCashFlow("prelaunch-b-flow",
                new LedgerPublishService.CashFlowCommand(ACCOUNT_B_ID, "DEPOSIT", BigDecimal.TEN,
                        LocalDateTime.now().minusDays(1), "tenant B"));
        TenantContext.clear();
        long bFlowId = ((Number) bFlow.get("cashFlowId")).longValue();

        String tokenA = login("prelaunch_a", "Passw0rd!123");
        String adminToken = login("prelaunch_admin", "Passw0rd!123");

        assertNotFound(tokenA, "/assets/" + ASSET_B_ID);
        assertNotFound(tokenA, "/cash-accounts/" + ACCOUNT_B_ID + "/daily-flow?from=2026-11-01&to=2026-11-30");
        assertNotFound(tokenA, "/ledger/entries/CASH/" + bFlowId);

        Map<String, Object> crossWrite = exchange(HttpMethod.PUT, "/cash-accounts/" + ACCOUNT_B_ID, tokenA,
                Map.of("accountName", "stolen-account"));
        assertThat(crossWrite.get("status")).isEqualTo(404);
        assertThat(code(crossWrite)).isEqualTo(BizCode.NOT_FOUND.code());

        Map<String, Object> userToAdmin = exchange(HttpMethod.GET, "/admin/users", tokenA, null);
        assertThat(userToAdmin.get("status")).isEqualTo(403);
        assertThat(code(userToAdmin)).isEqualTo(3001);

        Map<String, Object> adminToUserApi = exchange(HttpMethod.GET, "/assets", adminToken, null);
        assertThat(adminToAdminUserApi(adminToUserApi)).isEqualTo(403);

        Map<String, Object> frozen = exchange(HttpMethod.POST, "/admin/users/" + USER_A_ID + "/freeze",
                adminToken, Map.of("reason", "prelaunch regression"));
        assertThat(frozen.get("status")).isEqualTo(200);

        Map<String, Object> staleToken = exchange(HttpMethod.GET, "/auth/me", tokenA, null);
        assertThat(staleToken.get("status")).isEqualTo(401);
        assertThat(code(staleToken)).isEqualTo(BizCode.TOKEN_STALE.code());
    }

    @Test
    void task152_sevenDayLedgerReplayMatchesIndependentBalancesAcrossMidnight() {
        seedUser(USER_A_ID, "ledger7-user", "USER");
        seedAccount(ACCOUNT_A_ID, USER_A_ID, "seven-day");
        seedAsset(ASSET_A_ID, USER_A_ID, "BTC-7D");
        seedPriceSnapshot("2026-11-15T23:00:00", "BTC-7D");

        List<Object[]> cases = List.of(
                new Object[]{"d1-buy", tradeRequest("d1-buy", "BUY", "2026-11-16T00:01:00"), "2026-11-16T00:01:00", "899"},
                new Object[]{"d2-deposit", cashRequest("d2-deposit", "DEPOSIT", "100", "2026-11-17T09:00:00"), "2026-11-17T09:00:00", "999"},
                new Object[]{"d3-withdraw", cashRequest("d3-withdraw", "WITHDRAW", "20", "2026-11-18T09:00:00"), "2026-11-18T09:00:00", "979"},
                new Object[]{"d4-deposit", cashRequest("d4-deposit", "DEPOSIT", "50", "2026-11-19T09:00:00"), "2026-11-19T09:00:00", "1029"},
                new Object[]{"d5-withdraw", cashRequest("d5-withdraw", "WITHDRAW", "30", "2026-11-20T09:00:00"), "2026-11-20T09:00:00", "999"},
                new Object[]{"d6-deposit", cashRequest("d6-deposit", "DEPOSIT", "10", "2026-11-21T09:00:00"), "2026-11-21T09:00:00", "1009"},
                new Object[]{"d7-sell", tradeRequest("d7-sell", "SELL", "2026-11-22T23:59:00"), "2026-11-22T23:59:00", "1118.5"}
        );

        TenantContext.set(USER_A_ID);
        for (Object[] item : cases) {
            LocalDateTime at = LocalDateTime.parse((String) item[2]);
            String expected = (String) item[3];
            seedPriceSnapshot(at.minusHours(1).toString(), "BTC-7D");
            AstLedgerBatch batch = publishService.publish((LedgerPublishService.LedgerWriteRequest) item[1]);
            assertThat(batch.getState()).isEqualTo("PUBLISHED");

            var state = publishService.replayAt(at).state();
            BigDecimal actual = state.cash().get(ACCOUNT_A_ID).balance;
            assertThat(actual).describedAs("event=%s", item[0]).isEqualByComparingTo(expected);
        }

        assertThat(jdbc.queryForObject("SELECT balance FROM ast_cash_account WHERE id = ?",
                BigDecimal.class, ACCOUNT_A_ID)).isEqualByComparingTo("1118.5");
        assertThat(jdbc.queryForObject("SELECT quantity FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_A_ID)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT realized_pnl FROM ast_asset WHERE id = ?",
                BigDecimal.class, ASSET_A_ID)).isEqualByComparingTo("8.5");

        Integer passed = jdbc.queryForObject(
                "SELECT COUNT(*) FROM val_valuation_snapshot WHERE user_id = ? AND reconcile_status = 'PASS'",
                Integer.class, USER_A_ID);
        Integer failed = jdbc.queryForObject(
                "SELECT COUNT(*) FROM val_valuation_snapshot WHERE user_id = ? AND reconcile_status = 'FAIL'",
                Integer.class, USER_A_ID);
        assertThat(passed).isGreaterThanOrEqualTo(1);
        assertThat(failed).isZero();
        TenantContext.clear();
    }

    @Test
    void task153_batchRecoveryConcurrentWriteAndCatchupRemainContractCompliant() throws Exception {
        seedUser(USER_A_ID, "recovery-user", "USER");
        seedUser(ADMIN_ID, "recovery-admin", "ADMIN");
        seedAccount(PUBLISH_ACCOUNT_ID, USER_A_ID, "recovery-account");
        seedAsset(PUBLISH_ASSET_ID, USER_A_ID, "BTC-RECOVERY");

        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(USER_A_ID);
        batch.setOperation("TRADE");
        batch.setIdempotencyKey("recovery-lease".getBytes());
        batch.setRequestHash("prelaunch-recovery");
        batch.setRequestBody("{}");
        batch.setState("PENDING");
        batch.setAttemptNo(0);
        batchMapper.insert(batch);

        TenantContext.set(USER_A_ID);
        LocalDateTime now = LocalDateTime.now();
        var firstLease = publishService.claimNextBatch(now);
        assertThat(firstLease).isPresent();
        assertThat(publishService.getBatch(firstLease.get().batchId()).getState()).isEqualTo("REPLAYING");
        assertThat(publishService.finishBatch(firstLease.get().batchId(), "wrong-token", false, null, "stale"))
                .isFalse();

        var recoveredLease = publishService.claimNextBatch(now.plusMinutes(6));
        assertThat(recoveredLease).isPresent();
        assertThat(publishService.finishBatch(recoveredLease.get().batchId(), recoveredLease.get().token(),
                true, 9L, "{\"ok\":true}")).isTrue();
        AstLedgerBatch recovered = publishService.getBatch(recoveredLease.get().batchId());
        assertThat(recovered.getState()).isEqualTo("PUBLISHED");
        assertThat(recovered.getPublishedVersion()).isEqualTo(9L);
        assertThat(recovered.getLeaseToken()).isNull();
        assertThat(recovered.getLeaseUntil()).isNull();

        jdbc.update("UPDATE ast_cash_account SET opening_balance = 100, balance = 100 WHERE id = ?",
                PUBLISH_ACCOUNT_ID);
        seedPriceSnapshot("2026-11-22T23:00:00", "BTC-RECOVERY");
        LedgerPublishService.LedgerWriteRequest first = tradeRequest("recovery-concurrent-1", "BUY", "2026-11-23T09:35:00", BigDecimal.ONE, new BigDecimal("80"), BigDecimal.ZERO, PUBLISH_ASSET_ID, PUBLISH_ACCOUNT_ID);
        LedgerPublishService.LedgerWriteRequest second = tradeRequest("recovery-concurrent-2", "BUY", "2026-11-23T10:35:00", BigDecimal.ONE, new BigDecimal("80"), BigDecimal.ZERO, PUBLISH_ASSET_ID, PUBLISH_ACCOUNT_ID);
        assertThat(publishService.precheck(first).valid()).isTrue();
        assertThat(publishService.precheck(second).valid()).isTrue();

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<AstLedgerBatch>> futures = List.of(
                    executor.submit(() -> {
                    TenantContext.set(USER_A_ID);
                    try {
                        return publishService.publish(first);
                    } finally {
                        TenantContext.clear();
                    }
                }),
                    executor.submit(() -> {
                    TenantContext.set(USER_A_ID);
                    try {
                        return publishService.publish(second);
                    } finally {
                        TenantContext.clear();
                    }
                }));
            int successes = 0;
            int insufficient = 0;
            for (Future<AstLedgerBatch> future : futures) {
                try {
                    assertThat(future.get(10, TimeUnit.SECONDS).getState()).isEqualTo("PUBLISHED");
                    successes++;
                } catch (java.util.concurrent.ExecutionException error) {
                    if (error.getCause() instanceof BizException biz
                            && biz.bizCode() == BizCode.CASH_INSUFFICIENT) {
                        insufficient++;
                    } else {
                        throw error;
                    }
                }
            }
            assertThat(successes).isEqualTo(1);
            assertThat(insufficient).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        seedPriceSnapshot("2025-12-31T23:00:00", "BTC-RECOVERY");
        LocalDateTime from = LocalDateTime.parse("2026-01-01T01:00:00");
        LocalDateTime to = LocalDateTime.parse("2026-01-01T03:00:00");
        var response = valuationAdminService.recalculate(new ValuationRecalculateRequest(from, to),
                ADMIN_ID, "127.0.0.1");
        assertThat(response.accepted()).isTrue();
        assertThat(response.snapshots()).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                "SELECT config_value FROM sys_system_config WHERE config_key = 'valuation_watermark'",
                String.class)).isEqualTo(to.toString());
        TenantContext.clear();
    }

    @Test
    void task153_workerClaimsPendingBatchWithoutInheritedTenantContext() {
        seedUser(USER_A_ID, "worker-user", "USER");
        seedAccount(ACCOUNT_A_ID, USER_A_ID, "worker-account");
        TenantContext.set(USER_A_ID);
        var entry = new LedgerPublishService.BatchEntry("CASH_FLOW", null, ACCOUNT_A_ID,
                null, null, null, null, null, "DEPOSIT", new BigDecimal("5"),
                LocalDateTime.now().minusHours(1), "worker acceptance");
        var request = new LedgerPublishService.LedgerWriteRequest("BATCH", "worker-no-context",
                null, null, null, null, List.of(entry), null, null, null);
        long batchId = publishService.enqueue(request).getId();
        TenantContext.clear();

        batchWorker.processDueBatches();

        TenantContext.set(USER_A_ID);
        assertThat(publishService.getBatch(batchId).getState()).isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ast_cash_flow WHERE user_id = ?",
                Long.class, USER_A_ID)).isEqualTo(1L);

        int attempts = publishService.getBatch(batchId).getAttemptNo();
        jdbc.update("UPDATE ast_ledger_batch SET state = 'FAILED', error_body = '{\"message\":\"terminal\"}' WHERE id = ?",
                batchId);
        TenantContext.clear();
        batchWorker.processDueBatches();
        TenantContext.set(USER_A_ID);
        assertThat(publishService.getBatch(batchId).getState()).isEqualTo("FAILED");
        assertThat(publishService.getBatch(batchId).getAttemptNo()).isEqualTo(attempts);
    }

    @Test
    void task154_capacityAndReadPerformanceStayWithinBudgets() {
        seedUser(PERFORMANCE_USER_ID, "perf-user", "USER");
        seedAccount(PERFORMANCE_ACCOUNT_ID, PERFORMANCE_USER_ID, "performance-account");
        jdbc.update("UPDATE ast_cash_account SET opening_balance = 3000, balance = 3000 WHERE id = ?",
                PERFORMANCE_ACCOUNT_ID);
        for (int i = 0; i < 5; i++) {
            seedAsset(PERFORMANCE_ASSET_BASE_ID + i, PERFORMANCE_USER_ID, "PERF-" + i);
        }

        LocalDateTime now = LocalDateTime.now();
        long valuationInsertMs = insertValuationSnapshots(PERFORMANCE_USER_ID, now);
        long holdingInsertMs = insertHoldingSnapshots(PERFORMANCE_USER_ID, PERFORMANCE_ASSET_BASE_ID, now);
        long tradeInsertMs = insertDenseTrades(PERFORMANCE_USER_ID, PERFORMANCE_ASSET_BASE_ID,
                PERFORMANCE_ACCOUNT_ID, now);

        TenantContext.set(PERFORMANCE_USER_ID);
        long cumPnlMs = timed(() -> curveQueryService.query("CUM_PNL", null, "1Y", "DAY", null, null));
        Map<String, Object> cumPnl = curveQueryService.query("CUM_PNL", null, "1Y", "DAY", null, null);
        long multiAssetMs = timed(() -> curveQueryService.query("CUM_PNL", "CURRENCY", "1Y", "DAY", null, null));
        Map<String, Object> multiAsset = curveQueryService.query("CUM_PNL", "CURRENCY", "1Y", "DAY", null, null);
        long assetMvMs = timed(() -> curveQueryService.query("ASSET_MV", null, "1Y", "DAY",
                PERFORMANCE_ASSET_BASE_ID, null));
        Map<String, Object> assetMv = curveQueryService.query("ASSET_MV", null, "1Y", "DAY",
                PERFORMANCE_ASSET_BASE_ID, null);
        long cashMs = timed(() -> curveQueryService.query("CASH", null, "1Y", "DAY",
                null, PERFORMANCE_ACCOUNT_ID));
        Map<String, Object> cash = curveQueryService.query("CASH", null, "1Y", "DAY",
                null, PERFORMANCE_ACCOUNT_ID);
        long entriesMs = timed(() -> entryQueryService.list("BUY", PERFORMANCE_ASSET_BASE_ID, null,
                LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-30"), 20, null, "next"));
        Map<String, Object> entries = entryQueryService.list("BUY", PERFORMANCE_ASSET_BASE_ID, null,
                LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-30"), 20, null, "next");
        TenantContext.clear();

        assertThat(((List<?>) cumPnl.get("points"))).hasSize(366);
        assertThat(((List<?>) multiAsset.get("series"))).hasSize(2);
        assertThat(((List<?>) assetMv.get("points"))).hasSize(366);
        assertThat(((List<?>) cash.get("points"))).hasSize(366);
        assertThat(((List<?>) entries.get("items"))).hasSize(20);
        assertThat(((Map<?, ?>) entries.get("summary")).get("count")).isEqualTo(2000L);
        assertThat(cumPnlMs).isLessThanOrEqualTo(2_000);
        assertThat(multiAssetMs).isLessThanOrEqualTo(2_000);
        assertThat(assetMvMs).isLessThanOrEqualTo(2_000);
        assertThat(cashMs).isLessThanOrEqualTo(2_000);
        assertThat(entriesMs).isLessThanOrEqualTo(2_000);
        assertThat(valuationInsertMs).isLessThanOrEqualTo(10_000);
        assertThat(holdingInsertMs).isLessThanOrEqualTo(10_000);
        assertThat(tradeInsertMs).isLessThanOrEqualTo(10_000);

        if (System.getenv("PRELAUNCH_MYSQL_JDBC_URL") != null) {
            explainPlan("oneYearValuation",
                    "SELECT id FROM val_valuation_snapshot WHERE user_id = ? AND is_current = 1 "
                    + "AND captured_at BETWEEN ? AND ? ORDER BY captured_at, id",
                    PERFORMANCE_USER_ID, now.minusDays(365), now);
            explainPlan("oneYearAsset",
                    "SELECT id FROM val_holding_snapshot WHERE user_id = ? AND is_current = 1 "
                    + "AND asset_id = ? AND captured_at BETWEEN ? AND ? ORDER BY captured_at, id",
                    PERFORMANCE_USER_ID, PERFORMANCE_ASSET_BASE_ID, now.minusDays(365), now);
            explainPlan("denseTradePage",
                    "SELECT id FROM ast_trade WHERE user_id = ? AND asset_id = ? "
                    + "AND traded_at BETWEEN ? AND ? ORDER BY traded_at DESC, id DESC LIMIT 20",
                    PERFORMANCE_USER_ID, PERFORMANCE_ASSET_BASE_ID,
                    LocalDateTime.parse("2026-11-16T00:00:00"), LocalDateTime.parse("2026-11-30T23:59:59"));
        }
        System.out.printf("[prelaunch-performance] valuationRows=366 insertMs=%d%n", valuationInsertMs);
        System.out.printf("[prelaunch-performance] holdingRows=1825 insertMs=%d queryMs=%d%n",
                holdingInsertMs, assetMvMs);
        System.out.printf("[prelaunch-performance] tradeRows=2000 insertMs=%d queryMs=%d%n",
                tradeInsertMs, cashMs);
        System.out.printf("[prelaunch-performance] denseEntryPageRows=20 total=2000 queryMs=%d%n", entriesMs);
        System.out.printf("[prelaunch-performance] oneYearCumPnlQueryMs=%d%n", cumPnlMs);
        System.out.printf("[prelaunch-performance] multiAssetCurrencyQueryMs=%d%n", multiAssetMs);
    }

    @Test
    void task155_emptyValuationAndMissingQuoteRemainReadable() {
        seedUser(USER_A_ID, "ui-empty-user", "USER");
        seedAsset(ASSET_A_ID, USER_A_ID, "UI-NO-QUOTE");
        String token = login("ui-empty-user", "Passw0rd!123");

        for (String path : List.of(
                "/assets?status=ALL&holding=ALL&pageNo=1&pageSize=20",
                "/returns/summary?from=2026-11-01&to=2026-11-02&granularity=DAY",
                "/returns/attribution?from=2026-11-01&to=2026-11-02&granularity=DAY")) {
            Map<String, Object> response = exchange(HttpMethod.GET, path, token, null);
            assertThat(response.get("status")).as(path).isEqualTo(200);
            assertThat(code(response)).as(path).isZero();
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "PRELAUNCH_DEPLOYED_APP_URL", matches = ".+")
    void task157_deployedApplicationReadsSyntheticAlert() {
        seedUser(ADMIN_ID, "prelaunch-alert-admin", "ADMIN");
        jdbc.update("""
                INSERT INTO val_reconciliation_log
                (user_id, valuation_id, path_a_daily, path_b_daily, diff, alerted,
                 alert_type, source, message, resolved)
                VALUES (?, 0, 1, 0, 1, 1, 'CASH_RECONCILE_MISMATCH', 'PRELAUNCH',
                        'prelaunch-alert-probe', 0)
                """, ADMIN_ID);

        String baseUrl = System.getenv("PRELAUNCH_DEPLOYED_APP_URL");
        ResponseEntity<Map> loginResponse = rest.postForEntity(baseUrl + "/auth/login",
                Map.of("username", "prelaunch-alert-admin", "password", "Passw0rd!123"), Map.class);
        assertThat(loginResponse.getStatusCode().value()).isEqualTo(200);
        Map<?, ?> loginBody = loginResponse.getBody();
        assertThat(loginBody).isNotNull();
        String token = (String) ((Map<?, ?>) loginBody.get("data")).get("token");

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<Map> alertsResponse = rest.exchange(
                baseUrl + "/admin/alerts?type=CASH_RECONCILE_MISMATCH&pageNo=1&pageSize=20",
                HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(alertsResponse.getStatusCode().value()).isEqualTo(200);
        Map<?, ?> alertsBody = alertsResponse.getBody();
        assertThat(alertsBody).isNotNull();
        Map<?, ?> data = (Map<?, ?>) alertsBody.get("data");
        List<?> items = (List<?>) data.get("items");
        assertThat(items).anySatisfy(item ->
                assertThat(((Map<?, ?>) item).get("message")).isEqualTo("prelaunch-alert-probe"));
        System.out.printf("[prelaunch-deployment] deployedAlertsHttp=200 probeItems=%d%n", items.size());
    }

    private void seedUser(long id, String username, String role) {
        jdbc.update("""
                INSERT INTO sys_user (id, username, password_hash, role, status)
                VALUES (?, ?, ?, ?, 'ACTIVE')
                """, id, username, passwordEncoder.encode("Passw0rd!123"), role);
    }

    private void seedAccount(long id, long userId, String name) {
        jdbc.update("""
                INSERT INTO ast_cash_account
                (id, user_id, currency, account_name, balance, opening_balance, opened_at, adjustment, status)
                VALUES (?, ?, 'CNY', ?, 1000, 1000, '2026-11-15T00:00:00', 0, 'ACTIVE')
                """, id, userId, name);
    }

    private void seedAsset(long id, long userId, String symbol) {
        jdbc.update("""
                INSERT INTO ast_asset
                (id, user_id, class_code, market_code, type, symbol, name, currency, quantity,
                 avg_cost, cost_basis, realized_pnl, status, feed_status)
                VALUES (?, ?, 'CRYPTO', 'BINANCE', 'CRYPTO', ?, ?, 'CNY', 0, 0, 0, 0, 'ACTIVE', 'ACTIVE')
                """, id, userId, symbol, symbol + "-name");
    }

    private void seedPriceSnapshot(String at, String symbol) {
        jdbc.update("""
                INSERT INTO mkt_price_snapshot
                (market_code, symbol, currency, price, captured_at, source, stale, provider)
                VALUES ('BINANCE', ?, 'CNY', 100, ?, 'TEST', 0, 'StaticMarketDataProvider')
                """, symbol, LocalDateTime.parse(at));
    }

    private LedgerPublishService.LedgerWriteRequest tradeRequest(String key, String side, String at) {
        BigDecimal price = "SELL".equals(side) ? new BigDecimal("11") : BigDecimal.TEN;
        BigDecimal fee = "SELL".equals(side) ? new BigDecimal("0.5") : BigDecimal.ONE;
        return tradeRequest(key, side, at, BigDecimal.TEN, price, fee, ASSET_A_ID, ACCOUNT_A_ID);
    }

    private LedgerPublishService.LedgerWriteRequest tradeRequest(String key, String side, String at, BigDecimal qty, BigDecimal price, BigDecimal fee, long assetId, long accountId) {
        return new LedgerPublishService.LedgerWriteRequest("TRADE", key,
                new LedgerPublishService.TradeCommand(assetId, accountId, side, qty, price, fee,
                        LocalDateTime.parse(at), "prelaunch"), null, null, null, null, null, null, null);
    }

    private LedgerPublishService.LedgerWriteRequest cashRequest(String key, String type,
            String amount, String at) {
        return new LedgerPublishService.LedgerWriteRequest("CASH_FLOW", key, null,
                new LedgerPublishService.CashFlowCommand(ACCOUNT_A_ID, type, new BigDecimal(amount),
                        LocalDateTime.parse(at), "prelaunch"), null, null, null, null, null, null);
    }

    private long insertValuationSnapshots(long userId, LocalDateTime now) {
        String sql = """
                INSERT INTO val_valuation_snapshot
                (user_id, captured_at, business_date, is_current, cur_key, is_eod, cur_eod_date,
                 expected_count, valued_count, daily_pnl, fx_rates_cny, net_cash_flow, reconcile_status)
                VALUES (?, ?, ?, 1, ?, 1, ?, 1, 1, 1, ?, 0, 'PASS')
                """;
        List<Object[]> rows = new ArrayList<>();
        for (int day = 0; day < 366; day++) {
            LocalDateTime at = now.minusDays(365L - day).withHour(16).withMinute(0).withSecond(0).withNano(0);
            rows.add(new Object[]{userId, at, at.toLocalDate(), at, at.toLocalDate(),
                    "{\"CNY\":{\"rate\":1},\"USD\":{\"rate\":7}}"});
        }
        long started = System.nanoTime();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> jdbc.batchUpdate(sql, rows));
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private long insertHoldingSnapshots(long userId, long assetIdBase, LocalDateTime now) {
        String sql = """
                INSERT INTO val_holding_snapshot
                (captured_at, user_id, asset_id, is_current, cur_key, symbol, quantity, avg_cost,
                 cost_basis, price, price_currency, fx_rate, market_value, floating_pnl, stale)
                VALUES (?, ?, ?, 1, ?, 'PERF', 1, 1, 1, 1, ?, 1, 1, 0, 0)
                """;
        List<Object[]> rows = new ArrayList<>();
        for (int day = 0; day < 365; day++) {
            LocalDateTime at = now.minusDays(364L - day).withHour(15).withMinute(0).withSecond(0).withNano(0);
            for (int asset = 0; asset < 5; asset++) {
                rows.add(new Object[]{at, userId, assetIdBase + asset, at, asset % 2 == 0 ? "CNY" : "USD"});
            }
        }
        long started = System.nanoTime();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> jdbc.batchUpdate(sql, rows));
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private long insertDenseTrades(long userId, long assetId, long accountId, LocalDateTime now) {
        String sql = """
                INSERT INTO ast_trade
                (user_id, asset_id, cash_account_id, side, qty, price, fee, amount, realized_pnl,
                 avg_cost_after, cost_basis_after, realized_pnl_after, cost_delta, reverse_of,
                 fx_rate, fx_rate_mode, cash_balance_after, origin_batch_id, batch_entry_no, traded_at,
                 revision_no, voided_at)
                VALUES (?, ?, ?, 'BUY', 1, 1, 0, 1, null, 1, 1, 0, 1, null, 1, 'EXACT', 1,
                 990900000, ?, ?, 0, null)
                """;
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            rows.add(new Object[]{userId, assetId, accountId, i + 1,
                    LocalDateTime.parse("2026-11-16T00:00:00").plusMinutes(6L * i)});
        }
        long started = System.nanoTime();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> jdbc.batchUpdate(sql, rows));
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private void explainPlan(String label, String sql, Object... args) {
        for (Map<String, Object> row : jdbc.queryForList("EXPLAIN " + sql, args)) {
            System.out.printf("[prelaunch-plan] %s key=%s rows=%s extra=%s%n",
                    label, row.get("key"), row.get("rows"), row.get("Extra"));
        }
    }

    private long timed(Runnable action) {
        long started = System.nanoTime();
        action.run();
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> exchange(HttpMethod method, String path, String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null && !token.isBlank()) {
            headers.setBearerAuth(token);
        }
        HttpEntity<Object> entity = new HttpEntity<>(body == null ? Map.of() : body, headers);
        ResponseEntity<Map> response = rest.exchange(url(path), method, entity, Map.class);
        return Map.of("status", response.getStatusCode().value(),
                "body", response.getBody() == null ? Map.of() : response.getBody());
    }

    private String login(String username, String password) {
        Map<String, Object> response = exchange(HttpMethod.POST, "/auth/login", null,
                Map.of("username", username, "password", password));
        assertThat(response.get("status")).isEqualTo(200);
        return (String) ((Map<?, ?>) ((Map<?, ?>) response.get("body")).get("data")).get("token");
    }

    private void assertNotFound(String token, String path) {
        Map<String, Object> response = exchange(HttpMethod.GET, path, token, null);
        assertThat(response.get("status")).isEqualTo(404);
        assertThat(code(response)).isEqualTo(BizCode.NOT_FOUND.code());
    }

    private int code(Map<String, Object> response) {
        return ((Number) ((Map<?, ?>) response.get("body")).get("code")).intValue();
    }

    private Object adminToAdminUserApi(Map<String, Object> response) {
        return response.get("status");
    }

    private String url(String path) {
        return "http://localhost:" + port + "/api/v1" + path;
    }

    private void clean() {
        List<Long> users = List.of(USER_A_ID, USER_B_ID, ADMIN_ID, PERFORMANCE_USER_ID);
        String userIds = String.join(",", users.stream().map(String::valueOf).toList());
        jdbc.update("DELETE FROM val_reconciliation_log WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM val_holding_snapshot WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM val_valuation_snapshot WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_trade_revision WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_ledger_baseline WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_trade WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_cash_flow WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_ledger_batch WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_asset WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM ast_cash_account WHERE user_id IN (" + userIds + ")");
        jdbc.update("DELETE FROM mkt_price_snapshot WHERE symbol IN ('BTC-RECOVERY','BTC-7D')");
        jdbc.update("DELETE FROM sys_audit_log WHERE operator_id IN (" + userIds + ") OR target_user_id IN ("
                + userIds + ")");
        jdbc.update("DELETE FROM sys_user WHERE id IN (" + userIds + ")");
        jdbc.update("DELETE FROM sys_system_config WHERE config_key IN ('valuation_runtime','valuation_watermark')");
    }
}
