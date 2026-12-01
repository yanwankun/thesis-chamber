-- 004：系统底座三表 + 引导开关初始值（技术方案 §3.3）
-- 用户表
CREATE TABLE sys_user (
  id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  username        VARCHAR(64)  NOT NULL COMMENT '登录名',
  password_hash   VARCHAR(100) NOT NULL COMMENT 'BCrypt 哈希（≥8位口令，禁止明文/MD5）',
  role            VARCHAR(16)  NOT NULL DEFAULT 'USER' COMMENT 'ADMIN|USER（两级，引导后不可运行时变更）',
  status          VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING|ACTIVE|FROZEN|DISABLED|REJECTED',
  status_reason   VARCHAR(255)          DEFAULT NULL COMMENT '状态变更原因',
  frozen_until    DATETIME(3)           DEFAULT NULL COMMENT '冻结到期自动恢复 ACTIVE（管理员账号不适用）',
  approved_by     BIGINT                DEFAULT NULL COMMENT '审批人 ADMIN id',
  approved_at     DATETIME(3)           DEFAULT NULL,
  ledger_version  BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '账本读版本，相关发布时递增',
  token_version   INT          NOT NULL DEFAULT 0 COMMENT 'JWT 版本号，变更即失效既有 token',
  failed_attempts INT          NOT NULL DEFAULT 0 COMMENT '连续登录失败次数（≥5 锁定）',
  locked_until    DATETIME(3)           DEFAULT NULL COMMENT '锁定期至（15分钟）',
  must_change_pwd TINYINT      NOT NULL DEFAULT 0 COMMENT '默认账号方案首登强制改密',
  created_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_username (username),
  KEY idx_status_role (status, role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户（管理员由冷引导产生，不参与状态机）';

-- 系统配置表（含冷引导状态）
CREATE TABLE sys_system_config (
  config_key    VARCHAR(64)  NOT NULL COMMENT '配置键',
  config_value  VARCHAR(512) NOT NULL COMMENT '配置值（JSON 字符串亦存此）',
  description   VARCHAR(255) DEFAULT NULL,
  updated_by    BIGINT       DEFAULT NULL,
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统级配置';

-- 审计日志表（append-only，留存≥180天）
CREATE TABLE sys_audit_log (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  operator_id    BIGINT       NOT NULL COMMENT '操作人（系统引导为 0）',
  operator_role  VARCHAR(16)  NOT NULL,
  target_user_id BIGINT       DEFAULT NULL COMMENT '操作对象（管控类必填）',
  action         VARCHAR(64)  NOT NULL COMMENT 'APPROVE|REJECT|FREEZE|UNFREEZE|DISABLE|ENABLE|LOGIN|UNAUTHORIZED|BOOTSTRAP...',
  before_value   VARCHAR(1000) DEFAULT NULL COMMENT '变更前（JSON）',
  after_value    VARCHAR(1000) DEFAULT NULL COMMENT '变更后（JSON）',
  result         VARCHAR(16)  NOT NULL COMMENT 'SUCCESS|REJECTED',
  reason         VARCHAR(255) DEFAULT NULL,
  ip             VARCHAR(64)  DEFAULT NULL,
  occurred_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_target_time (target_user_id, occurred_at),
  KEY idx_action_time (action, occurred_at),
  KEY idx_occurred (occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审计日志（只增不改不删）';

-- 引导开关与运行配置初始值
INSERT INTO sys_system_config (config_key, config_value, description) VALUES
  ('bootstrap_done', 'false', '冷引导完成标志，首任管理员落地同事务置 true，不可重置'),
  -- 占位值为非法 BCrypt 哈希：任何令牌都无法与之匹配（默认拒绝）；部署时注入真值
  ('bootstrap_token_hash', '$2a$10$DISABLED.BOOTSTRAP.TOKEN.PLACEHOLDER.xxxxxxxxxxxxxxxxxxxxxxxxxxxxxx', '引导令牌哈希，部署时注入，引导完成即失效'),
  ('registration_approval', 'true', '注册开放：用户可自行注册，账号为 PENDING；须管理员审批为 ACTIVE 后方可使用系统功能'),
  ('valuation_cron', '0 0 * * * *', '估值调度：每小时整点取价，下一小时 K 线定型即算该小时收益；EOD 由标的结算时点派生'),
  ('catchup_max_lookback_hours', '168', '启动补偿最大回溯小时数=7天；超出告警不补'),
  ('valuation_watermark', '', '上次成功估值覆盖到的整点（Asia/Shanghai ISO-8601），空表示从未同步'),
  ('kline_watermark', '', '上次成功 K 线同步覆盖到的整点（Asia/Shanghai ISO-8601），空表示从未同步');