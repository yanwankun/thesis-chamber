package org.chamber.app.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.chamber.app.admin.dto.DataSourceConfigResponse;
import org.chamber.app.admin.dto.ValuationRecalculateRequest;
import org.chamber.app.admin.dto.ValuationRecalculateResponse;
import org.chamber.app.admin.dto.ValuationStatusResponse;
import org.chamber.app.audit.AuditService;
import org.chamber.app.market.MarketDataSourceConfigService;
import org.chamber.app.market.MktProviderHealth;
import org.chamber.app.market.MktProviderHealthMapper;
import org.chamber.app.system.SysSystemConfig;
import org.chamber.app.system.SysSystemConfigMapper;
import org.chamber.app.valuation.HourlyValuationWorker;
import org.chamber.app.valuation.ValuationTaskLock;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 097～099 调度健康、手动重算和统一告警读模型。 */
@Service
public class ValuationAdminService {
    public static final String RUNTIME_KEY = "valuation_runtime";

    private final SysSystemConfigMapper configMapper;
    private final MktProviderHealthMapper healthMapper;
    private final HourlyValuationWorker valuationWorker;
    private final ValuationTaskLock taskLock;
    private final AuditService auditService;
    private final MarketDataSourceConfigService dataSourceService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String valuationCron;

    public ValuationAdminService(SysSystemConfigMapper configMapper,
                                 MktProviderHealthMapper healthMapper,
                                 HourlyValuationWorker valuationWorker,
                                 ValuationTaskLock taskLock,
                                 AuditService auditService,
                                 MarketDataSourceConfigService dataSourceService,
                                 JdbcTemplate jdbcTemplate,
                                 ObjectMapper objectMapper,
                                 @Value("${market.valuation.hourly-cron:0 12 * * * *}") String valuationCron) {
        this.configMapper = configMapper;
        this.healthMapper = healthMapper;
        this.valuationWorker = valuationWorker;
        this.taskLock = taskLock;
        this.auditService = auditService;
        this.dataSourceService = dataSourceService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.valuationCron = valuationCron;
    }

    public ValuationStatusResponse status() {
        Map<String, Object> runtime = readRuntime();
        Map<String, Object> catchup = castMap(runtime.get("catchup"));
        long[] coverage = latestCoverage();
        long runCount = number(runtime.get("runCount")).longValue();
        long failureCount = number(runtime.get("failureCount")).longValue();
        String failureRate = runCount == 0 ? "0.000000" : java.math.BigDecimal.valueOf(failureCount)
                .divide(java.math.BigDecimal.valueOf(runCount), 6, java.math.RoundingMode.HALF_UP)
                .toPlainString();

        ValuationStatusResponse.Catchup catchupDto = new ValuationStatusResponse.Catchup(
                text(catchup.get("status"), "IDLE"),
                dateTime(catchup.get("lastRunAt")),
                textOrNull(catchup.get("fromWatermark")),
                textOrNull(catchup.get("toWatermark")),
                number(catchup.get("barsBackfilled")).longValue(),
                number(catchup.get("snapshotsBackfilled")).longValue(),
                number(catchup.get("skippedHours")).longValue());

        ValuationStatusResponse.Scheduler scheduler = new ValuationStatusResponse.Scheduler(
                valuationCron, 1, catchupDto,
                dateTime(runtime.get("lastRunAt")),
                runtime.get("costMs") == null ? null : number(runtime.get("costMs")).intValue(),
                new ValuationStatusResponse.Coverage(coverage[0], coverage[1]), failureRate);
        return new ValuationStatusResponse(scheduler, providers());
    }

    public ValuationRecalculateResponse recalculate(ValuationRecalculateRequest request,
                                                    long operatorId,
                                                    String ip) {
        if (request == null || request.from() == null || request.to() == null) {
            throw new BizException(BizCode.PARAM_INVALID, "from/to 不能为空");
        }
        LocalDateTime from = request.from();
        LocalDateTime to = request.to();
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(7)) > 0) {
            throw new BizException(BizCode.PARAM_INVALID, "from 必须早于 to，且范围不超过 7 天");
        }

        long beforeSnapshots = snapshotCount(from, to);
        boolean accepted;
        try {
            accepted = taskLock.tryRun(() -> replayRange(from, to));
        } catch (RuntimeException failure) {
            Map<String, Object> failed = readRuntime();
            failed.put("running", false);
            failed.put("status", "FAILED");
            failed.put("failureCount", number(failed.get("failureCount")).longValue() + 1);
            failed.put("runCount", number(failed.get("runCount")).longValue() + 1);
            writeRuntime(failed);
            auditService.record(operatorId, "ADMIN", null, "VALUATION_RECALCULATE",
                    Map.of("from", from, "to", to), null, "REJECTED", failure.getMessage(), ip);
            throw failure;
        }
        if (!accepted) {
            auditService.record(operatorId, "ADMIN", null, "VALUATION_RECALCULATE",
                    Map.of("from", from, "to", to), null, "REJECTED", "估值任务互斥锁占用", ip);
            return new ValuationRecalculateResponse(false, "RUNNING", from, to, 0, 0, "同类估值任务正在执行");
        }

        long afterSnapshots = snapshotCount(from, to);
        long users = userCount(from, to);
        Map<String, Object> runtime = readRuntime();
        runtime.put("running", false);
        runtime.put("status", "DONE");
        runtime.put("lastRunAt", LocalDateTime.now().toString());
        runtime.put("expected", afterSnapshots);
        runtime.put("actual", afterSnapshots);
        runtime.put("runCount", number(runtime.get("runCount")).longValue() + 1);
        writeRuntime(runtime);
        saveWatermark(to);
        auditService.record(operatorId, "ADMIN", null, "VALUATION_RECALCULATE",
                Map.of("from", from, "to", to),
                Map.of("snapshots", afterSnapshots - beforeSnapshots, "users", users, "watermark", to),
                "SUCCESS", null, ip);
        return new ValuationRecalculateResponse(true, "DONE", from, to,
                afterSnapshots - beforeSnapshots, users, "ok");
    }

    public ValuationStatusResponse.Provider[] providerArray() {
        List<ValuationStatusResponse.Provider> providers = providers();
        return providers.toArray(new ValuationStatusResponse.Provider[0]);
    }

    private List<ValuationStatusResponse.Provider> providers() {
        Map<String, ValuationStatusResponse.Provider> byName = new LinkedHashMap<>();
        // 配置中的 Provider 也必须可见；进程重启后尚无调用时保持 UNKNOWN，不伪装 UP。
        for (DataSourceConfigResponse.ProviderConfig configured : dataSourceService.get().providers()) {
            byName.put(configured.provider(), new ValuationStatusResponse.Provider(
                    configured.provider(), "UNKNOWN", null, null, null, null, List.of()));
        }
        List<MktProviderHealth> rows = healthMapper.selectList(new QueryWrapper<MktProviderHealth>()
                .orderByAsc("provider"));
        for (MktProviderHealth row : rows) {
            byName.put(row.getProvider(), new ValuationStatusResponse.Provider(
                    row.getProvider(), row.getStatus(), row.getLatencyMs(), row.getLastOkAt(),
                    row.getLastErrorAt(), row.getLastError(), capabilities(row.getCapabilities())));
        }
        return List.copyOf(byName.values());
    }

    private List<String> capabilities(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        try {
            List<String> result = new ArrayList<>();
            objectMapper.readTree(value).forEach(item -> result.add(item.asText()));
            return List.copyOf(result);
        } catch (Exception e) {
            return List.of();
        }
    }

    private long[] latestCoverage() {
        return jdbcTemplate.query("""
                SELECT expected_count, valued_count
                FROM val_valuation_snapshot
                ORDER BY captured_at DESC, id DESC
                LIMIT 1
                """, rs -> {
            if (rs.next()) {
                return new long[]{rs.getLong(1), rs.getLong(2)};
            }
            return new long[]{0, 0};
        });
    }

    private long snapshotCount(LocalDateTime from, LocalDateTime to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM val_valuation_snapshot WHERE captured_at BETWEEN ? AND ?
                """, Long.class, from, to);
        return count == null ? 0 : count;
    }

    private long userCount(LocalDateTime from, LocalDateTime to) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(DISTINCT user_id) FROM val_valuation_snapshot WHERE captured_at BETWEEN ? AND ?
                """, Long.class, from, to);
        return count == null ? 0 : count;
    }

    /** 固定区间按整点重放；无资产的空区间快速返回，不会伪造快照。 */
    private void replayRange(LocalDateTime from, LocalDateTime to) {
        long startedAt = System.nanoTime();
        LocalDateTime cursor = from.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        LocalDateTime upper = to.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        while (!cursor.isAfter(upper)) {
            valuationWorker.publishHistorical(cursor);
            cursor = cursor.plusHours(1);
        }
        Map<String, Object> runtime = readRuntime();
        runtime.put("costMs", (int) Math.max(1, Duration.ofNanos(System.nanoTime() - startedAt).toMillis()));
        try {
            writeRuntime(runtime);
        } catch (Exception ignored) {
            // 快照重放结果优先返回；运行摘要写失败由下一次任务覆盖。
        }
    }

    private void saveWatermark(LocalDateTime watermark) {
        SysSystemConfig row = configMapper.selectById("valuation_watermark");
        if (row == null) {
            row = new SysSystemConfig();
            row.setConfigKey("valuation_watermark");
            row.setConfigValue(watermark.toString());
            row.setDescription("上次成功估值覆盖到的整点（Asia/Shanghai ISO-8601），空表示从未同步");
            configMapper.insert(row);
        } else {
            row.setConfigValue(watermark.toString());
            configMapper.updateById(row);
        }
    }

    public Map<String, Object> readRuntime() {
        SysSystemConfig row = configMapper.selectById(RUNTIME_KEY);
        if (row == null || row.getConfigValue() == null || row.getConfigValue().isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(row.getConfigValue(),
                    objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, Object.class));
        } catch (Exception e) {
            throw new IllegalStateException("估值运行摘要解析失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : new LinkedHashMap<>();
    }

    private void writeRuntime(Map<String, Object> runtime) {
        SysSystemConfig row = configMapper.selectById(RUNTIME_KEY);
        if (row == null) {
            row = new SysSystemConfig();
            row.setConfigKey(RUNTIME_KEY);
        }
        try {
            row.setConfigValue(objectMapper.writeValueAsString(runtime));
        } catch (Exception e) {
            throw new IllegalStateException("估值运行摘要序列化失败", e);
        }
        row.setDescription("估值调度运行摘要；只由应用内部任务更新");
        if (row.getUpdatedAt() == null) {
            configMapper.insert(row);
        } else {
            configMapper.updateById(row);
        }
    }

    private java.math.BigDecimal number(Object value) {
        if (value instanceof Number number) {
            return java.math.BigDecimal.valueOf(number.doubleValue());
        }
        if (value != null) {
            try {
                return new java.math.BigDecimal(value.toString());
            } catch (NumberFormatException ignored) {
            }
        }
        return java.math.BigDecimal.ZERO;
    }

    private LocalDateTime dateTime(Object value) {
        return value == null || value.toString().isBlank() ? null : LocalDateTime.parse(value.toString());
    }

    private String text(Object value, String fallback) {
        return value == null ? fallback : value.toString();
    }

    private String textOrNull(Object value) {
        return value == null ? null : value.toString();
    }
}




