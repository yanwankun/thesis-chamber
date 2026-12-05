package org.chamber.app.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletRequest;
import org.chamber.app.admin.dto.*;
import org.chamber.app.audit.AuditService;
import org.chamber.app.audit.SysAuditLog;
import org.chamber.app.audit.SysAuditLogMapper;
import org.chamber.app.security.AuthenticatedUser;
import org.chamber.app.user.SysUser;
import org.chamber.app.user.SysUserMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.portfolio.shared.domain.UserRole;
import org.chamber.portfolio.shared.domain.UserStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理员用户管控服务（技术方案 §4.3.8、§4.3.16-C）。
 * 状态机：PENDING→ACTIVE|REJECTED；ACTIVE→FROZEN|DISABLED；
 * FROZEN→ACTIVE|DISABLED；DISABLED→ACTIVE；REJECTED 终态。
 */
@Service
public class AdminUserService {

    private final SysUserMapper userMapper;
    private final SysAuditLogMapper auditLogMapper;
    private final AuditService auditService;

    public AdminUserService(SysUserMapper userMapper,
                            SysAuditLogMapper auditLogMapper,
                            AuditService auditService) {
        this.userMapper = userMapper;
        this.auditLogMapper = auditLogMapper;
        this.auditService = auditService;
    }

    // ---- 016 读取待审批用户 ----

    /** 用户列表：仅 role=USER，支持状态筛选和分页。 */
    public UserListResponse listUsers(String status, int pageNo, int pageSize) {
        QueryWrapper<SysUser> wrapper = new QueryWrapper<SysUser>()
                .eq("role", UserRole.USER.name())
                .orderByAsc("id");
        if (status != null && !status.isBlank()) {
            wrapper.eq("status", status.toUpperCase());
        }

        Page<SysUser> page = userMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        List<AdminUserSummary> items = page.getRecords().stream()
                .map(this::toSummary)
                .toList();
        return new UserListResponse(items, page.getTotal(), pageNo, pageSize);
    }

    // ---- 017 审批与拒绝 ----

    @Transactional
    public AdminActionResponse approve(AuthenticatedUser operator, long targetId,
                                       AdminActionRequest request, HttpServletRequest httpRequest) {
        return transition(operator, targetId, UserStatus.ACTIVE, request, "APPROVE", httpRequest);
    }

    @Transactional
    public AdminActionResponse reject(AuthenticatedUser operator, long targetId,
                                      AdminActionRequest request, HttpServletRequest httpRequest) {
        return transition(operator, targetId, UserStatus.REJECTED, request, "REJECT", httpRequest);
    }

    // ---- 018 冻结与解冻 ----

    @Transactional
    public AdminActionResponse freeze(AuthenticatedUser operator, long targetId,
                                      AdminActionRequest request, HttpServletRequest httpRequest) {
        if (request.until() != null && request.until().isBefore(LocalDateTime.now())) {
            throw new BizException(BizCode.PARAM_INVALID, "冻结截止时刻须晚于当前时间");
        }
        SysUser target = requireTargetUser(operator, targetId, httpRequest);
        requireTransition(target, UserStatus.FROZEN, "FREEZE");

        target.setStatus(UserStatus.FROZEN.name());
        target.setStatusReason(request.reason());
        target.setFrozenUntil(request.until());
        target.setTokenVersion(target.getTokenVersion() + 1);
        userMapper.updateById(target);

        auditService.record(operator.userId(), operator.role(), targetId, "FREEZE",
                java.util.Map.of("status", target.getStatus()), 
                java.util.Map.of("status", UserStatus.FROZEN.name()),
                "SUCCESS", request.reason(), clientIp(httpRequest));

        return toActionResponse(target);
    }

    @Transactional
    public AdminActionResponse unfreeze(AuthenticatedUser operator, long targetId,
                                        AdminActionRequest request, HttpServletRequest httpRequest) {
        return transition(operator, targetId, UserStatus.ACTIVE, request, "UNFREEZE", httpRequest);
    }

    // ---- 解除登录失败锁定 ----

    /**
     * 解除登录失败防暴力锁定（locked_until / failed_attempts），不改变 status。
     * 冻结 / 停用走 unfreeze / enable；此方法专门处理连续密码错误导致的锁定。
     */
    @Transactional
    public AdminActionResponse unlock(AuthenticatedUser operator, long targetId,
                                      AdminActionRequest request, HttpServletRequest httpRequest) {
        SysUser target = requireTargetUser(operator, targetId, httpRequest);
        boolean wasLocked = target.getLockedUntil() != null;
        target.setLockedUntil(null);
        target.setFailedAttempts(0);
        userMapper.updateById(target);
        String ip = clientIp(httpRequest);
        auditService.record(operator.userId(), operator.role(), targetId, "UNLOCK",
                java.util.Map.of("lockedUntil", wasLocked ? target.getLockedUntil().toString() : ""),
                java.util.Map.of("lockedUntil", ""),
                "SUCCESS", request != null ? request.reason() : "解锁登录锁定", ip);
        return toActionResponse(target);
    }

    // ---- 019 停用与解封 ----

    @Transactional
    public AdminActionResponse disable(AuthenticatedUser operator, long targetId,
                                       AdminActionRequest request, HttpServletRequest httpRequest) {
        return transition(operator, targetId, UserStatus.DISABLED, request, "DISABLE", httpRequest);
    }

    @Transactional
    public AdminActionResponse enable(AuthenticatedUser operator, long targetId,
                                      AdminActionRequest request, HttpServletRequest httpRequest) {
        return transition(operator, targetId, UserStatus.ACTIVE, request, "ENABLE", httpRequest);
    }

    // ---- 内部方法 ----

    /** 通用状态迁移：目标校验 → 状态机校验 → 更新 + token_version+1 → 审计。 */
    private AdminActionResponse transition(AuthenticatedUser operator, long targetId,
                                           UserStatus targetStatus, AdminActionRequest request,
                                           String action, HttpServletRequest httpRequest) {
        SysUser target = requireTargetUser(operator, targetId, httpRequest);
        requireTransition(target, targetStatus, action);

        String beforeStatus = target.getStatus();
        target.setStatus(targetStatus.name());
        target.setStatusReason(request != null ? request.reason() : null);
        if (targetStatus == UserStatus.ACTIVE && "APPROVE".equals(action)) {
            target.setApprovedBy(operator.userId());
            target.setApprovedAt(LocalDateTime.now());
        }
        if (targetStatus == UserStatus.FROZEN) {
            target.setFrozenUntil(request != null ? request.until() : null);
        }
        if (targetStatus == UserStatus.ACTIVE && !"APPROVE".equals(action)) {
            // unfreeze / enable 清除冻结信息
            target.setFrozenUntil(null);
        }
        target.setTokenVersion(target.getTokenVersion() + 1);
        userMapper.updateById(target);

        String ip = clientIp(httpRequest);
        auditService.record(operator.userId(), operator.role(), targetId, action,
                java.util.Map.of("status", beforeStatus),
                java.util.Map.of("status", targetStatus.name()),
                "SUCCESS", request != null ? request.reason() : null, ip);

        return toActionResponse(target);
    }

    /** 目标校验：必须存在、必须 role=USER、不能是操作者本人（3003）。 */
    private SysUser requireTargetUser(AuthenticatedUser operator, long targetId, HttpServletRequest httpRequest) {
        SysUser target = userMapper.selectById(targetId);
        String ip = clientIp(httpRequest);

        if (target == null) {
            throw new BizException(BizCode.NOT_FOUND);
        }
        // 管理员保护：目标须为普通用户且不能是自身
        if (!UserRole.USER.name().equals(target.getRole()) || targetId == operator.userId()) {
            auditService.record(operator.userId(), operator.role(), targetId, "ADMIN_ACTION",
                    null, null, "REJECTED", "target not regular user", ip);
            throw new BizException(BizCode.TARGET_NOT_USER);
        }
        return target;
    }

    /** 状态机校验：当前状态到目标状态不合法则拒绝。 */
    private void requireTransition(SysUser target, UserStatus targetStatus, String action) {
        UserStatus current = UserStatus.valueOf(target.getStatus());
        if (!current.canTransitionTo(targetStatus)) {
            throw new BizException(BizCode.STATE_TRANSITION_INVALID,
                    "当前状态 " + current + " 不允许 " + action + " → " + targetStatus);
        }
    }

    /** 推导最近一次 LOGIN SUCCESS 审计时间为 lastLoginAt（§4.3.16-C）。 */
    private LocalDateTime findLastLoginAt(long userId) {
        SysAuditLog lastLogin = auditLogMapper.selectOne(
                new QueryWrapper<SysAuditLog>()
                        .eq("target_user_id", userId)
                        .eq("action", "LOGIN")
                        .eq("result", "SUCCESS")
                        .orderByDesc("occurred_at")
                        .last("LIMIT 1"));
        return lastLogin != null ? lastLogin.getOccurredAt() : null;
    }

    private AdminUserSummary toSummary(SysUser user) {
        return new AdminUserSummary(
                user.getId(), user.getUsername(), user.getStatus(),
                user.getStatusReason(), user.getFrozenUntil(),
                user.getCreatedAt(), findLastLoginAt(user.getId()), user.getLockedUntil());
    }

    private AdminActionResponse toActionResponse(SysUser user) {
        return new AdminActionResponse(user.getId(), user.getUsername(), user.getStatus(), user.getStatusReason());
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}

