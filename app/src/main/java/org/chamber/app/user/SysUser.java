package org.chamber.app.user;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * sys_user 映射（技术方案 §3.3）。
 * 密码只存 BCrypt 哈希；全局表不参与租户过滤（MybatisPlusConfig 白名单）。
 */
@TableName("sys_user")
public class SysUser {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    private String passwordHash;

    /** 二级安全密码 BCrypt 哈希（私密模式凭据，可为 null 表示未设置）。 */
    private String securityPasswordHash;

    /** ADMIN | USER（存库值） */
    private String role;

    /** PENDING | ACTIVE | FROZEN | DISABLED | REJECTED（存库值） */
    private String status;

    private String statusReason;

    private LocalDateTime frozenUntil;

    private Long approvedBy;

    private LocalDateTime approvedAt;

    private Long ledgerVersion;

    private Integer tokenVersion;

    private Integer failedAttempts;

    private LocalDateTime lockedUntil;

    @TableField("must_change_pwd")
    private Integer mustChangePwd;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    // ---- Getter / Setter（MyBatis-Plus 需要） ----

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getSecurityPasswordHash() { return securityPasswordHash; }
    public void setSecurityPasswordHash(String securityPasswordHash) { this.securityPasswordHash = securityPasswordHash; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getStatusReason() { return statusReason; }
    public void setStatusReason(String statusReason) { this.statusReason = statusReason; }
    public LocalDateTime getFrozenUntil() { return frozenUntil; }
    public void setFrozenUntil(LocalDateTime frozenUntil) { this.frozenUntil = frozenUntil; }
    public Long getApprovedBy() { return approvedBy; }
    public void setApprovedBy(Long approvedBy) { this.approvedBy = approvedBy; }
    public LocalDateTime getApprovedAt() { return approvedAt; }
    public void setApprovedAt(LocalDateTime approvedAt) { this.approvedAt = approvedAt; }
    public Long getLedgerVersion() { return ledgerVersion; }
    public void setLedgerVersion(Long ledgerVersion) { this.ledgerVersion = ledgerVersion; }
    public Integer getTokenVersion() { return tokenVersion; }
    public void setTokenVersion(Integer tokenVersion) { this.tokenVersion = tokenVersion; }
    public Integer getFailedAttempts() { return failedAttempts; }
    public void setFailedAttempts(Integer failedAttempts) { this.failedAttempts = failedAttempts; }
    public LocalDateTime getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(LocalDateTime lockedUntil) { this.lockedUntil = lockedUntil; }
    public Integer getMustChangePwd() { return mustChangePwd; }
    public void setMustChangePwd(Integer mustChangePwd) { this.mustChangePwd = mustChangePwd; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
