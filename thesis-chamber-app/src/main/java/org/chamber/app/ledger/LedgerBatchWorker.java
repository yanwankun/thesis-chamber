package org.chamber.app.ledger;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.chamber.domain.shared.context.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.chamber.dao.ledger.AstLedgerBatchMapper;

/** 049：单实例租约工作器；队列查询绕过租户插件，执行前显式切换租户。 */
@Component
public class LedgerBatchWorker {
    private static final Logger log = LoggerFactory.getLogger(LedgerBatchWorker.class);

    private final LedgerPublishService publishService;
    private final AstLedgerBatchMapper batchMapper;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public LedgerBatchWorker(LedgerPublishService publishService,
                             AstLedgerBatchMapper batchMapper,
                             JdbcTemplate jdbc,
                             ObjectMapper objectMapper) {
        this.publishService = publishService;
        this.batchMapper = batchMapper;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Scheduled(fixedDelayString = "${ledger.batch.worker-interval-ms:5000}")
    public void processDueBatches() {
        LocalDateTime now = LocalDateTime.now();
        for (int i = 0; i < 5; i++) {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT id, user_id, request_body
                      FROM ast_ledger_batch
                     WHERE state IN ('PENDING','REPLAYING','REBUILDING','RECONCILING')
                       AND (lease_until IS NULL OR lease_until < ?)
                     ORDER BY id LIMIT 1
                    """, now);
            if (rows.isEmpty()) {
                return;
            }
            Map<String, Object> row = rows.get(0);
            Long batchId = ((Number) row.get("id")).longValue();
            Long userId = ((Number) row.get("user_id")).longValue();
            String token = UUID.randomUUID().toString();
            TenantContext.set(userId);
            try {
                try {
                    int claimed = batchMapper.claim(batchId, token, now.plusMinutes(5), now);
                    if (claimed == 0) {
                        continue;
                    }
                    LedgerPublishService.LedgerWriteRequest request = objectMapper.readValue(
                            (String) row.get("request_body"), LedgerPublishService.LedgerWriteRequest.class);
                    publishService.publish(request, token);
                } catch (Exception failure) {
                    String error;
                    try {
                        error = objectMapper.writeValueAsString(Map.of(
                                "message", failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
                    } catch (Exception ignored) {
                        error = "{\"message\":\"batch execution failed\"}";
                    }
                    batchMapper.finish(batchId, token, "FAILED", null, error, null);
                    log.warn("ledger batch failed: batchId={}, reason={}", batchId, failure.getMessage(), failure);
                }
            } finally {
                TenantContext.clear();
            }
        }
    }
}

