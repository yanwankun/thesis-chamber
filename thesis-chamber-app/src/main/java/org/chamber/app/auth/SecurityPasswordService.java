package org.chamber.app.auth;

import org.chamber.infra.security.JwtTokenProvider;
import org.chamber.infra.security.PrivacyTokenFilter;
import org.chamber.dao.user.SysUser;
import org.chamber.dao.user.SysUserMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 二级安全密码服务：设置 / 修改 / 验证 / 重置。
 * 与登录密码独立；忘记时用登录密码重置。
 */
@Service
public class SecurityPasswordService {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final PrivacyTokenFilter privacyTokenFilter;

    public SecurityPasswordService(SysUserMapper userMapper,
                                   PasswordEncoder passwordEncoder,
                                   PrivacyTokenFilter privacyTokenFilter) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.privacyTokenFilter = privacyTokenFilter;
    }

    /** 首次设置安全密码。已设置时拒绝，避免误覆盖。 */
    @Transactional
    public void setup(String password) {
        long userId = TenantContext.requireUserId();
        requirePasswordFormat(password);
        SysUser user = load(userId);
        if (user.getSecurityPasswordHash() != null && !user.getSecurityPasswordHash().isBlank()) {
            throw new BizException(BizCode.STATE_TRANSITION_INVALID, "安全密码已设置，请用修改功能");
        }
        user.setSecurityPasswordHash(passwordEncoder.encode(password));
        userMapper.updateById(user);
    }

    /** 修改安全密码：需旧密码。 */
    @Transactional
    public void change(String oldPassword, String newPassword) {
        long userId = TenantContext.requireUserId();
        requirePasswordFormat(newPassword);
        SysUser user = load(userId);
        String stored = user.getSecurityPasswordHash();
        if (stored == null || stored.isBlank()) {
            throw new BizException(BizCode.STATE_TRANSITION_INVALID, "安全密码尚未设置");
        }
        if (!passwordEncoder.matches(oldPassword, stored)) {
            throw new BizException(BizCode.BAD_CREDENTIALS, "旧安全密码错误");
        }
        user.setSecurityPasswordHash(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
    }

    /** 忘记安全密码：用登录密码重置。 */
    @Transactional
    public void resetWithLoginPassword(String loginPassword, String newPassword) {
        long userId = TenantContext.requireUserId();
        requirePasswordFormat(newPassword);
        SysUser user = load(userId);
        if (!passwordEncoder.matches(loginPassword, user.getPasswordHash())) {
            throw new BizException(BizCode.BAD_CREDENTIALS, "登录密码错误");
        }
        user.setSecurityPasswordHash(passwordEncoder.encode(newPassword));
        userMapper.updateById(user);
    }

    /** 校验安全密码并签发私密模式 token（30 分钟）。 */
    public VerifyResponse verify(String password) {
        long userId = TenantContext.requireUserId();
        SysUser user = load(userId);
        String stored = user.getSecurityPasswordHash();
        if (stored == null || stored.isBlank()) {
            throw new BizException(BizCode.STATE_TRANSITION_INVALID, "安全密码尚未设置，请先在设置页配置");
        }
        if (!passwordEncoder.matches(password, stored)) {
            throw new BizException(BizCode.BAD_CREDENTIALS, "安全密码错误");
        }
        return new VerifyResponse(privacyTokenFilter.createPrivacyToken(userId), PrivacyTokenFilter.PRIVACY_TTL_SECONDS);
    }

    /** 查询状态：是否已设置 / 当前是否处于私密模式。 */
    public StatusResponse status() {
        long userId = TenantContext.requireUserId();
        SysUser user = load(userId);
        boolean configured = user.getSecurityPasswordHash() != null && !user.getSecurityPasswordHash().isBlank();
        return new StatusResponse(configured, TenantContext.privacyMode());
    }

    private SysUser load(long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(BizCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    private static void requirePasswordFormat(String password) {
        if (password == null || password.length() < 6 || password.length() > 32) {
            throw new BizException(BizCode.PARAM_INVALID, "安全密码长度须为 6~32 位");
        }
    }

    public record VerifyResponse(String privacyToken, long expiresIn) {}
    public record StatusResponse(boolean configured, boolean privacyMode) {}

}
