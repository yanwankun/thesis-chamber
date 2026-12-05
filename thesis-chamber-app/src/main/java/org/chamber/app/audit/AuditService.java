package org.chamber.app.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import org.chamber.dao.audit.SysAuditLog;
import org.chamber.dao.audit.SysAuditLogMapper;

/**
 * 审计服务：sys_audit_log 只增不改不删（技术方案 §3.3）。
 * 写入失败不应阻断主业务，但必须记录日志告警。
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SysAuditLogMapper auditMapper;

    public AuditService(SysAuditLogMapper auditMapper) {
        this.auditMapper = auditMapper;
    }

    /** 记录一条审计日志；value 对象序列化为 JSON 摘要。 */
    public void record(long operatorId, String operatorRole, Long targetUserId,
                       String action, Object beforeValue, Object afterValue,
                       String result, String reason, String ip) {
        SysAuditLog entry = new SysAuditLog();
        entry.setOperatorId(operatorId);
        entry.setOperatorRole(operatorRole);
        entry.setTargetUserId(targetUserId);
        entry.setAction(action);
        entry.setBeforeValue(toJsonOrNull(beforeValue));
        entry.setAfterValue(toJsonOrNull(afterValue));
        entry.setResult(result);
        entry.setReason(reason);
        entry.setIp(ip);
        entry.setOccurredAt(LocalDateTime.now());
        try {
            auditMapper.insert(entry);
        } catch (Exception e) {
            log.error("审计日志写入失败 action={} target={}", action, targetUserId, e);
        }
    }

    private static String toJsonOrNull(Object value) {
        if (value == null) return null;
        try {
            String json = MAPPER.writeValueAsString(value);
            return json.length() > 1000 ? json.substring(0, 997) + "..." : json;
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}
