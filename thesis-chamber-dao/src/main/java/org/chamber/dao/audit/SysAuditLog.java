package org.chamber.dao.audit;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * sys_audit_log 映射（技术方案 §3.3）：append-only，只增不改不删。
 */
@TableName("sys_audit_log")
public class SysAuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long operatorId;

    /** ADMIN | USER | SYSTEM */
    private String operatorRole;

    private Long targetUserId;

    /** APPROVE | REJECT | FREEZE | UNFREEZE | DISABLE | ENABLE | LOGIN | LOGOUT | PASSWORD_CHANGE | BOOTSTRAP | UNAUTHORIZED ... */
    private String action;

    /** 变更前（JSON 摘要） */
    private String beforeValue;

    /** 变更后（JSON 摘要） */
    private String afterValue;

    /** SUCCESS | REJECTED */
    private String result;

    private String reason;

    private String ip;

    private LocalDateTime occurredAt;

    // ---- Getter / Setter ----

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOperatorId() { return operatorId; }
    public void setOperatorId(Long operatorId) { this.operatorId = operatorId; }
    public String getOperatorRole() { return operatorRole; }
    public void setOperatorRole(String operatorRole) { this.operatorRole = operatorRole; }
    public Long getTargetUserId() { return targetUserId; }
    public void setTargetUserId(Long targetUserId) { this.targetUserId = targetUserId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getBeforeValue() { return beforeValue; }
    public void setBeforeValue(String beforeValue) { this.beforeValue = beforeValue; }
    public String getAfterValue() { return afterValue; }
    public void setAfterValue(String afterValue) { this.afterValue = afterValue; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public String getIp() { return ip; }
    public void setIp(String ip) { this.ip = ip; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public void setOccurredAt(LocalDateTime occurredAt) { this.occurredAt = occurredAt; }
}
