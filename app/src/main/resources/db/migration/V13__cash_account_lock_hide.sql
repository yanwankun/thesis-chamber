-- 060：现金账户增加锁定/隐藏标记。
-- locked=1：禁止普通出账（WITHDRAW / BUY 扣款 / 其他减余额操作），仅允许 unlock-transfer 转出。
-- hidden=1：普通模式下完全不可见（列表/总额/曲线/流水），仅私密模式可见可操作。
ALTER TABLE ast_cash_account
  ADD COLUMN locked TINYINT(1) NOT NULL DEFAULT 0 COMMENT '锁定：禁止普通出账，0=未锁定 1=已锁定',
  ADD COLUMN hidden TINYINT(1) NOT NULL DEFAULT 0 COMMENT '隐藏：普通模式下完全不可见，0=可见 1=隐藏';

-- 用户表增加二级安全密码（BCrypt 哈希），用于进入私密模式。
ALTER TABLE sys_user
  ADD COLUMN security_password_hash VARCHAR(100) NULL COMMENT '二级安全密码 BCrypt 哈希（私密模式凭据）';
