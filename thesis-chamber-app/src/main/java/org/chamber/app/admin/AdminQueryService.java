package org.chamber.app.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.chamber.app.admin.dto.AlertListResponse;
import org.chamber.app.admin.dto.AuditLogListResponse;
import org.chamber.app.admin.dto.RegistrationConfigResponse;
import org.chamber.dao.audit.SysAuditLog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.chamber.dao.audit.SysAuditLogMapper;
import org.chamber.app.system.SystemConfigService;
import org.chamber.dao.user.SysUser;
import org.chamber.dao.user.SysUserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;

/** 093/094 管理台只读查询；管理员必须能看见成功和拒绝事件。 */
@Service
public class AdminQueryService {
    private final SysAuditLogMapper auditMapper;
    private final SysUserMapper userMapper;
    private final SystemConfigService configService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String valuationCron;

    public AdminQueryService(SysAuditLogMapper auditMapper,
                             SysUserMapper userMapper,
                             SystemConfigService configService,
                             JdbcTemplate jdbcTemplate,
                             ObjectMapper objectMapper,
                             @Value("${market.valuation.hourly-cron:0 12 * * * *}") String valuationCron) {
        this.auditMapper = auditMapper;
        this.userMapper = userMapper;
        this.configService = configService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.valuationCron = valuationCron;
    }

    public AuditLogListResponse auditLogs(String action, String result, Long operatorId, Long targetUserId,
                                          LocalDateTime occurredFrom, LocalDateTime occurredTo,
                                          int pageNo, int pageSize) {
        String safeAction = action == null ? null : action.trim();
        String safeResult = result == null ? null : result.trim();
        QueryWrapper<SysAuditLog> query = new QueryWrapper<SysAuditLog>()
                .eq(safeAction != null && !safeAction.isBlank(), "action", safeAction)
                .eq(safeResult != null && !safeResult.isBlank(), "result", safeResult)
                .eq(operatorId != null, "operator_id", operatorId)
                .eq(targetUserId != null, "target_user_id", targetUserId)
                .ge(occurredFrom != null, "occurred_at", occurredFrom)
                .le(occurredTo != null, "occurred_at", occurredTo)
                .orderByDesc("occurred_at", "id");
        Page<SysAuditLog> page = auditMapper.selectPage(new Page<>(pageNo, pageSize), query);
        Map<Long, SysUser> users = users(page.getRecords().stream()
                .flatMap(row -> java.util.stream.Stream.of(row.getOperatorId(), row.getTargetUserId()))
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList());
        List<AuditLogListResponse.Item> items = page.getRecords().stream()
                .map(row -> new AuditLogListResponse.Item(
                        row.getId(), row.getOccurredAt(), actor(users.get(row.getOperatorId()), row.getOperatorRole()),
                        row.getTargetUserId() == null ? null : actor(users.get(row.getTargetUserId()), null),
                        row.getAction(), row.getResult(), row.getReason(), row.getIp(),
                        row.getBeforeValue(), row.getAfterValue()))
                .toList();
        return new AuditLogListResponse(items, page.getTotal(), pageNo, pageSize);
    }

    public RegistrationConfigResponse registrationConfig() {
        boolean configured = configService.isRegistrationOpen();
        // 固定审批制：配置仅作为部署一致性检查，不提供可关闭开关。
        if (!configured) {
            throw new org.chamber.app.web.BizException(
                    org.chamber.app.web.BizCode.INTERNAL_ERROR, "固定注册审批配置异常");
        }
        return new RegistrationConfigResponse(true, "ADMIN_APPROVAL_REQUIRED", true);
    }

    public AlertListResponse alerts(String type, Boolean resolved, int pageNo, int pageSize) {
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        where.add("(alerted = 1 OR alert_type <> 'RECONCILE_MISMATCH')");
        if (type != null && !type.isBlank()) {
            where.add("alert_type = ?");
            args.add(type.trim());
        }
        if (resolved != null) {
            where.add("resolved = ?");
            args.add(resolved ? 1 : 0);
        }
        String predicate = String.join(" AND ", where);

        int offset = (pageNo - 1) * pageSize;
        List<AlertListResponse.Item> items = new ArrayList<>();
        long storedTotal = 0;
        if (includeType(type, "COMPENSATION_PARTIAL") || includeType(type, "RECONCILE_MISMATCH")
                || includeType(type, "CASH_RECONCILE_MISMATCH")) {
            Long count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM val_reconciliation_log WHERE " + predicate, Long.class, args.toArray());
            storedTotal = count == null ? 0 : count;
            if (storedTotal > 0) {
                List<Object> pageArgs = new ArrayList<>(args);
                pageArgs.add(pageSize);
                pageArgs.add(offset);
                jdbcTemplate.query("""
                        SELECT id, alert_type, created_at, user_id, message, resolved, resolved_at
                        FROM val_reconciliation_log
                        WHERE %s
                        ORDER BY created_at DESC, id DESC
                        LIMIT ? OFFSET ?
                        """.formatted(predicate), rs -> {
                    items.add(new AlertListResponse.Item(
                            String.valueOf(rs.getLong("id")),
                            rs.getString("alert_type"),
                            "ERROR",
                            rs.getTimestamp("created_at").toLocalDateTime(),
                            rs.getObject("user_id", Long.class),
                            rs.getString("message"),
                            rs.getInt("resolved") == 1,
                            rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toLocalDateTime()));
                }, pageArgs.toArray());
            }
        }

        // 补偿状态目前保存在运行摘要，不重复落告警表；PARTIAL 是实时未恢复事件。
        boolean partialVisible = (resolved == null || !resolved)
                && (type == null || type.isBlank() || "COMPENSATION_PARTIAL".equals(type.trim()))
                && "PARTIAL".equalsIgnoreCase(catchupStatus());
        long total = storedTotal + (partialVisible ? 1 : 0);
        if (partialVisible && items.size() < pageSize) {
            items.add(new AlertListResponse.Item("catchup-current", "COMPENSATION_PARTIAL", "WARN",
                    LocalDateTime.now(), null, "启动补偿存在未补齐整点", false, null));
        }
        return new AlertListResponse(items, total, pageNo, pageSize);
    }

    private boolean includeType(String requested, String alertType) {
        return requested == null || requested.isBlank() || alertType.equals(requested.trim());
    }

    private String catchupStatus() {
        try {
            JsonNode root = objectMapper.readTree(configService.runtimeSummary());
            return root.path("catchup").path("status").asText("IDLE");
        } catch (Exception e) {
            return "IDLE";
        }
    }

    private AuditLogListResponse.Actor actor(SysUser user, String roleFallback) {
        if (user == null) {
            return new AuditLogListResponse.Actor(null, null, roleFallback);
        }
        return new AuditLogListResponse.Actor(user.getId(), user.getUsername(), user.getRole());
    }

    private Map<Long, SysUser> users(List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<SysUser> rows = userMapper.selectList(new QueryWrapper<SysUser>().in("id", ids));
        Map<Long, SysUser> result = new HashMap<>();
        rows.forEach(row -> result.put(row.getId(), row));
        return result;
    }
}




