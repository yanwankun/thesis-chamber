-- 093～108：管理台运行配置扩展 + 用户收藏与常看清单。
-- 复用 sys_system_config 保存行情源与调度运行摘要，个性化三表补齐终版 24 张表。
INSERT INTO sys_system_config (config_key, config_value, description) VALUES
  ('market_datasources', '{"defaultProvider":"StaticMarketDataProvider","providers":[{"provider":"StaticMarketDataProvider","enabled":true,"timeoutMs":3000,"maxRetries":1,"params":{}},{"provider":"CnStockHttpProvider","enabled":true,"timeoutMs":5000,"maxRetries":2,"params":{}},{"provider":"GoldHttpProvider","enabled":true,"timeoutMs":5000,"maxRetries":2,"params":{}},{"provider":"CryptoHttpProvider","enabled":true,"timeoutMs":5000,"maxRetries":2,"params":{}}]}', '行情源路由配置；凭据禁止写入此配置'),
  ('valuation_runtime', '{"running":false,"status":"IDLE","lastRunAt":null,"costMs":null,"expected":0,"actual":0,"failureCount":0,"runCount":0,"catchup":{"status":"IDLE","lastRunAt":null,"fromWatermark":null,"toWatermark":null,"barsBackfilled":0,"snapshotsBackfilled":0,"skippedHours":0}}', '估值调度运行摘要；只由应用内部任务更新');

CREATE TABLE usr_favorite_list (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  user_id     BIGINT       NOT NULL,
  name        VARCHAR(32)  NOT NULL,
  sort_no     INT          NOT NULL DEFAULT 0,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_favorite_user_name (user_id, name),
  KEY idx_favorite_user_sort (user_id, sort_no, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='收藏分组';

CREATE TABLE usr_favorite_item (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  list_id      BIGINT       NOT NULL,
  user_id      BIGINT       NOT NULL,
  market_code  VARCHAR(16)  NOT NULL,
  symbol       VARCHAR(32)  NOT NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_favorite_item (user_id, list_id, market_code, symbol),
  KEY idx_favorite_list_sort (list_id, sort_no, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='收藏标的引用';

CREATE TABLE usr_watch_item (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  user_id      BIGINT       NOT NULL,
  market_code  VARCHAR(16)  NOT NULL,
  symbol       VARCHAR(32)  NOT NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_watch_user_symbol (user_id, market_code, symbol),
  KEY idx_watch_user_sort (user_id, sort_no, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='常看标的引用';

-- 告警读取需要区分异常类型与恢复状态。估值明细字段保留原约束，补偿/现金类告警用 0 占位。
ALTER TABLE val_reconciliation_log ADD COLUMN alert_type VARCHAR(32) NOT NULL DEFAULT 'RECONCILE_MISMATCH';
ALTER TABLE val_reconciliation_log ADD COLUMN source VARCHAR(32);
ALTER TABLE val_reconciliation_log ADD COLUMN message VARCHAR(500);
ALTER TABLE val_reconciliation_log ADD COLUMN resolved TINYINT NOT NULL DEFAULT 0;
ALTER TABLE val_reconciliation_log ADD COLUMN resolved_at DATETIME(3);
CREATE INDEX idx_alert_occurred ON val_reconciliation_log (created_at, id);
CREATE INDEX idx_alert_resolved ON val_reconciliation_log (resolved, created_at, id);
