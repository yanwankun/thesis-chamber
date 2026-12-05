package org.chamber.app.auth;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import org.chamber.app.audit.AuditService;
import org.chamber.app.auth.dto.*;
import org.chamber.infra.security.JwtTokenProvider;
import org.chamber.app.system.SystemConfigService;
import org.chamber.dao.user.SysUser;
import org.chamber.dao.user.SysUserMapper;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.domain.UserRole;
import org.chamber.domain.shared.domain.UserStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import org.chamber.infra.security.JwtAuthenticationFilter;

/**
 * 认证服务（技术方案 §4.3.1～§4.3.2）：
 * 引导状态 / 首位管理员 / 注册 / 登录 / 会话 / 修改口令。
 */
@Service
public class AuthService {

    /** 连续失败锁定阈值。 */
    private static final int LOCK_THRESHOLD = 5;
    /** 锁定时长（分钟）。 */
    private static final int LOCK_MINUTES = 15;

    private final SysUserMapper userMapper;
    private final SystemConfigService configService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final AuditService auditService;

    public AuthService(SysUserMapper userMapper,
                       SystemConfigService configService,
                       PasswordEncoder passwordEncoder,
                       JwtTokenProvider tokenProvider,
                       AuditService auditService) {
        this.userMapper = userMapper;
        this.configService = configService;
        this.passwordEncoder = passwordEncoder;
        this.tokenProvider = tokenProvider;
        this.auditService = auditService;
    }

    // ---- 009 读取引导状态 ----

    /** 只要系统中没有管理员，就进入首次管理员注册态。 */
    public BootstrapStatusResponse bootstrapStatus() {
        return new BootstrapStatusResponse(countAdmins() == 0);
    }

    // ---- 010 创建首位管理员 ----

    /**
     * 引导创建首位管理员。
     * 仅 ADMIN 计数=0 时允许创建；完成后关闭入口。
     * 并发安全：事务内 SELECT FOR UPDATE 串行化，仅一位成功。
     */
    @Transactional
    public BootstrapAdminResponse bootstrapAdmin(BootstrapAdminRequest request, HttpServletRequest httpRequest) {
        String ip = clientIp(httpRequest);

        // 行锁串行化：并发调用时第二个请求等待第一个事务提交后重新检查管理员数量。
        configService.bootstrapDoneForUpdate();
        if (countAdmins() > 0) {
            throw new BizException(BizCode.BOOTSTRAP_INVALID);
        }

        // 创建 ADMIN（ACTIVE）
        SysUser admin = new SysUser();
        admin.setUsername(request.username());
        admin.setPasswordHash(passwordEncoder.encode(request.password()));
        admin.setRole(UserRole.ADMIN.name());
        admin.setStatus(UserStatus.ACTIVE.name());
        admin.setLedgerVersion(0L);
        admin.setTokenVersion(0);
        admin.setFailedAttempts(0);
        admin.setMustChangePwd(0);
        userMapper.insert(admin);

        // 同事务置 bootstrap_done=true + 写审计
        configService.markBootstrapDone(admin.getId(), ip);

        return new BootstrapAdminResponse(admin.getId(), admin.getRole(), admin.getStatus());
    }

    // ---- 011 注册普通用户 ----

    /**
     * 注册普通用户：创建即 PENDING，须管理员审批为 ACTIVE。
     * 重名返回 409；非法用户名/口令由参数校验层拦截。
     */
    public RegisterResponse register(RegisterRequest request, HttpServletRequest httpRequest) {
        String ip = clientIp(httpRequest);

        // 引导态禁止注册
        if (!configService.isBootstrapDone()) {
            throw new BizException(BizCode.BOOTSTRAP_INVALID, "系统尚未完成引导，暂不接受注册");
        }

        Long count = userMapper.selectCount(new QueryWrapper<SysUser>().eq("username", request.username()));
        if (count > 0) {
            throw new BizException(BizCode.USERNAME_EXISTS);
        }

        SysUser user = new SysUser();
        user.setUsername(request.username());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(UserRole.USER.name());
        user.setStatus(UserStatus.PENDING.name());
        user.setLedgerVersion(0L);
        user.setTokenVersion(0);
        user.setFailedAttempts(0);
        user.setMustChangePwd(0);
        userMapper.insert(user);

        auditService.record(0, "SYSTEM", user.getId(), "REGISTER",
                null, user.getStatus(), "SUCCESS", null, ip);

        return new RegisterResponse(user.getId(), user.getUsername(), user.getRole(), user.getStatus());
    }

    // ---- 012 登录与失败锁定 ----

    /**
     * 登录：状态须 ACTIVE；连续失败 ≥5 次锁 15 分钟。
     * 非 ACTIVE 和锁定期统一返回 2001（不泄露具体状态）。
     * 凭证错误返回 2002（不泄露用户名是否存在）。
     */
    @Transactional(noRollbackFor = BizException.class)
    public LoginResponse login(LoginRequest request, HttpServletRequest httpRequest) {
        String ip = clientIp(httpRequest);
        SysUser user = userMapper.selectOne(
                new QueryWrapper<SysUser>().eq("username", request.username()));

        // 用户不存在或口令错误：统一 2002
        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            if (user != null) {
                recordFailedAttempt(user);
            }
            auditService.record(0, "SYSTEM", user != null ? user.getId() : null,
                    "LOGIN", null, null, "REJECTED", "bad credentials", ip);
            throw new BizException(BizCode.BAD_CREDENTIALS);
        }

        // 锁定期内：2001
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(LocalDateTime.now())) {
            auditService.record(user.getId(), user.getRole(), user.getId(),
                    "LOGIN", null, null, "REJECTED", "locked", ip);
            throw new BizException(BizCode.ACCOUNT_UNAVAILABLE, "账号已锁定，请稍后再试");
        }

        // 非 ACTIVE：2001（不泄露具体状态，前端按 code 提示"账号待审批"）
        if (!UserStatus.ACTIVE.name().equals(user.getStatus())) {
            auditService.record(user.getId(), user.getRole(), user.getId(),
                    "LOGIN", null, null, "REJECTED", "status=" + user.getStatus(), ip);
            throw new BizException(BizCode.ACCOUNT_UNAVAILABLE);
        }

        // 成功：重置失败计数，签发 JWT
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        userMapper.updateById(user);

        String token = tokenProvider.createToken(user.getId(), user.getRole(), user.getTokenVersion());
        auditService.record(user.getId(), user.getRole(), user.getId(),
                "LOGIN", null, "SUCCESS", "SUCCESS", null, ip);

        UserView view = new UserView(user.getId(), user.getUsername(), user.getRole(),
                user.getStatus(), user.getMustChangePwd() == 1);
        return new LoginResponse(token, tokenProvider.expirationSeconds(), view);
    }

    // ---- 013 会话身份 ----

    /** GET /auth/me：JwtAuthenticationFilter 已注入 SecurityContext。 */
    /** 从已认证主体加载最新用户行；用户被删除/撤销后立即失效。 */
    public SysUser requireUser(AuthenticatedUser principal) {
        if (principal == null) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        SysUser user = userMapper.selectById(principal.userId());
        if (user == null) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        return user;
    }

    public UserView me(SysUser user) {
        return new UserView(user.getId(), user.getUsername(), user.getRole(),
                user.getStatus(), user.getMustChangePwd() == 1);
    }

    // ---- 014 退出会话 ----

    /** 退出：token_version+1，旧 token 即失效。 */
    @Transactional
    public void logout(SysUser user, HttpServletRequest httpRequest) {
        user.setTokenVersion(user.getTokenVersion() + 1);
        userMapper.updateById(user);
        auditService.record(user.getId(), user.getRole(), user.getId(),
                "LOGOUT", null, "token_version=" + user.getTokenVersion(), "SUCCESS", null, clientIp(httpRequest));
    }

    // ---- 015 修改口令 ----

    /**
     * 修改口令：旧口令验证 → 新口令入库 → must_change_pwd 清零 → token_version+1。
     * 旧口令和旧会话全部失效。
     */
    @Transactional
    public void changePassword(SysUser user, ChangePasswordRequest request, HttpServletRequest httpRequest) {
        if (!passwordEncoder.matches(request.oldPassword(), user.getPasswordHash())) {
            auditService.record(user.getId(), user.getRole(), user.getId(),
                    "PASSWORD_CHANGE", null, null, "REJECTED", "wrong old password", clientIp(httpRequest));
            throw new BizException(BizCode.BAD_CREDENTIALS, "旧口令错误");
        }

        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setMustChangePwd(0);
        user.setTokenVersion(user.getTokenVersion() + 1);
        userMapper.updateById(user);

        auditService.record(user.getId(), user.getRole(), user.getId(),
                "PASSWORD_CHANGE", null, "token_version=" + user.getTokenVersion(), "SUCCESS", null, clientIp(httpRequest));
    }

    // ---- 内部方法 ----

    private long countAdmins() {
        return userMapper.selectCount(new QueryWrapper<SysUser>().eq("role", UserRole.ADMIN.name()));
    }

    /** 记录失败尝试：连续 ≥5 次触发锁定。 */
    private void recordFailedAttempt(SysUser user) {
        int attempts = (user.getFailedAttempts() != null ? user.getFailedAttempts() : 0) + 1;
        user.setFailedAttempts(attempts);
        if (attempts >= LOCK_THRESHOLD) {
            user.setLockedUntil(LocalDateTime.now().plusMinutes(LOCK_MINUTES));
            user.setFailedAttempts(0); // 锁定后重置计数
        }
        userMapper.updateById(user);
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}




