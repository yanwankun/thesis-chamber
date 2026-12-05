package org.chamber.app.system;

import org.chamber.app.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.system.SysSystemConfig;
import org.chamber.dao.system.SysSystemConfigMapper;
import org.chamber.app.auth.AuthService;

/**
 * 系统配置服务：bootstrap_done / registration_approval 等键值读写。
 * 引导状态 = !bootstrap_done（管理员计数由 AuthService 直接查 sys_user）。
 */
@Service
public class SystemConfigService {

    public static final String KEY_BOOTSTRAP_DONE = "bootstrap_done";
    public static final String KEY_REGISTRATION_APPROVAL = "registration_approval";
    public static final String KEY_VALUATION_RUNTIME = "valuation_runtime";

    private final SysSystemConfigMapper configMapper;
    private final AuditService auditService;

    public SystemConfigService(SysSystemConfigMapper configMapper, AuditService auditService) {
        this.configMapper = configMapper;
        this.auditService = auditService;
    }

    /** 引导是否已完成。 */
    public boolean isBootstrapDone() {
        SysSystemConfig row = configMapper.selectById(KEY_BOOTSTRAP_DONE);
        return row != null && "true".equals(row.getConfigValue());
    }

    /** 099 补偿告警读取的实时运行摘要。 */
    public String runtimeSummary() {
        SysSystemConfig row = configMapper.selectById(KEY_VALUATION_RUNTIME);
        return row == null || row.getConfigValue() == null ? "{}" : row.getConfigValue();
    }

    /** 事务内行锁读取 bootstrap_done 值，用于并发引导串行化。 */
    public String bootstrapDoneForUpdate() {
        return configMapper.selectValueForUpdate(KEY_BOOTSTRAP_DONE);
    }

    /** 注册审批策略是否开放。 */
    public boolean isRegistrationOpen() {
        SysSystemConfig row = configMapper.selectById(KEY_REGISTRATION_APPROVAL);
        return row == null || "true".equals(row.getConfigValue());
    }

    /** 同事务置 bootstrap_done=true 并写审计（由 AuthService 在同一事务内调用）。 */
    @Transactional
    public void markBootstrapDone(long operatorId, String ip) {
        SysSystemConfig row = configMapper.selectById(KEY_BOOTSTRAP_DONE);
        if (row != null) {
            row.setConfigValue("true");
            row.setUpdatedBy(operatorId);
            configMapper.updateById(row);
        }
        auditService.record(operatorId, "SYSTEM", null,
                "BOOTSTRAP", "false", "true", "SUCCESS", null, ip);
    }
}

