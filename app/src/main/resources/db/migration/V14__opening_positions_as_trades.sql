-- 期初持仓改为普通 TRADE 流水；历史“期初基线”迁移为 OPEN 交易，不再作为校准锚点。

-- 迁移前保留受影响基线备份，确认稳定后可归档删除。
DROP TABLE IF EXISTS _v14_opening_position_baseline_backup;
CREATE TABLE _v14_opening_position_baseline_backup AS
SELECT b.*
FROM ast_ledger_baseline b
WHERE b.subject_type = 'POSITION'
  AND b.action = 'CALIBRATE'
  AND b.reason LIKE '%系统启用前已有持仓%';

ALTER TABLE ast_trade DROP CHECK ck_trade_side;
ALTER TABLE ast_trade ADD CONSTRAINT ck_trade_side
  CHECK (side IN ('BUY','SELL','OPEN','REVERSE_BUY','REVERSE_SELL','REVERSE_OPEN'));

DROP TEMPORARY TABLE IF EXISTS tmp_opening_position_trade;
CREATE TEMPORARY TABLE tmp_opening_position_trade (
  baseline_id     BIGINT NOT NULL PRIMARY KEY,
  user_id         BIGINT NOT NULL,
  asset_id        BIGINT NOT NULL,
  cash_account_id BIGINT NOT NULL,
  qty             DECIMAL(18,6) NOT NULL,
  price           DECIMAL(18,6) NOT NULL,
  amount          DECIMAL(65,18) NOT NULL,
  fx_rate         DECIMAL(18,8) NOT NULL,
  fx_rate_date    DATE NULL,
  fx_rate_mode    VARCHAR(8) NOT NULL,
  origin_batch_id BIGINT NOT NULL,
  batch_entry_no  INT NOT NULL,
  traded_at       DATETIME(3) NOT NULL,
  remark          VARCHAR(255) NULL,
  created_at      DATETIME(3) NOT NULL,
  UNIQUE KEY uk_tmp_opening_batch_entry (origin_batch_id, batch_entry_no),
  INDEX idx_tmp_opening_asset (asset_id)
) ENGINE=InnoDB;

-- V14 前的期初持仓由 OpeningPositionDialog 写入，固定 reason；只迁移该来源，不影响手工账实核对。
INSERT INTO tmp_opening_position_trade
(baseline_id, user_id, asset_id, cash_account_id, qty, price, amount,
 fx_rate, fx_rate_date, fx_rate_mode, origin_batch_id, batch_entry_no,
 traded_at, remark, created_at)
SELECT
  b.id,
  b.user_id,
  b.subject_id,
  COALESCE(
    (SELECT c.id FROM ast_cash_account c
     WHERE c.user_id = b.user_id AND c.currency = a.currency AND c.status = 'ACTIVE'
     ORDER BY c.opened_at, c.id LIMIT 1),
    (SELECT c.id FROM ast_cash_account c
     WHERE c.user_id = b.user_id AND c.status = 'ACTIVE'
     ORDER BY c.opened_at, c.id LIMIT 1)
  ),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(b.after_json, '$.qty')) AS DECIMAL(18,6)),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(b.after_json, '$.avgCost')) AS DECIMAL(18,6)),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(b.after_json, '$.qty')) AS DECIMAL(65,18))
    * CAST(JSON_UNQUOTE(JSON_EXTRACT(b.after_json, '$.avgCost')) AS DECIMAL(65,18)),
  CASE WHEN a.currency = 'CNY' THEN 1
       ELSE COALESCE((
         SELECT r.rate FROM mkt_fx_rate r
         WHERE r.base_ccy = a.currency AND r.quote_ccy = 'CNY'
           AND r.rate_date <= DATE(b.baseline_at)
         ORDER BY r.rate_date DESC LIMIT 1), 1)
  END,
  CASE WHEN a.currency = 'CNY' THEN NULL
       ELSE (
         SELECT r.rate_date FROM mkt_fx_rate r
         WHERE r.base_ccy = a.currency AND r.quote_ccy = 'CNY'
           AND r.rate_date <= DATE(b.baseline_at)
         ORDER BY r.rate_date DESC LIMIT 1)
  END,
  CASE WHEN a.currency = 'CNY' THEN 'EXACT'
       WHEN EXISTS (
         SELECT 1 FROM mkt_fx_rate r
         WHERE r.base_ccy = a.currency AND r.quote_ccy = 'CNY'
           AND r.rate_date <= DATE(b.baseline_at)
       ) THEN 'EXACT' ELSE 'ESTIMATE' END,
  b.batch_id,
  ROW_NUMBER() OVER (PARTITION BY b.batch_id ORDER BY b.id),
  b.baseline_at,
  b.reason,
  b.created_at
FROM ast_ledger_baseline b
JOIN ast_asset a ON a.id = b.subject_id
WHERE b.subject_type = 'POSITION'
  AND b.action = 'CALIBRATE'
  AND b.reason LIKE '%系统启用前已有持仓%';

-- OPEN 只建立持仓成本，不产生现金结算。
INSERT IGNORE INTO ast_trade
(user_id, asset_id, cash_account_id, side, qty, price, fee, amount,
 realized_pnl, avg_cost_after, cost_basis_after, realized_pnl_after, cost_delta,
 reverse_of, fx_rate, fx_rate_date, fx_rate_mode, cash_balance_after,
 origin_batch_id, batch_entry_no, traded_at, remark, revision_no,
 created_at, updated_at)
SELECT
  t.user_id, t.asset_id, t.cash_account_id, 'OPEN', t.qty, t.price, 0, t.amount,
  NULL, t.price, t.amount, 0, t.amount,
  NULL, t.fx_rate, t.fx_rate_date, t.fx_rate_mode, 0,
  t.origin_batch_id, t.batch_entry_no, t.traded_at, t.remark, 0,
  t.created_at, t.created_at
FROM tmp_opening_position_trade t;

UPDATE ast_ledger_batch op
JOIN tmp_opening_position_trade t ON t.origin_batch_id = op.id
SET op.operation = 'OPENING_POSITION'
WHERE op.operation = 'CALIBRATE'
  AND NOT EXISTS (
    SELECT 1 FROM ast_ledger_baseline other
    WHERE other.batch_id = op.id
      AND (other.subject_type <> 'POSITION' OR other.reason NOT LIKE '%系统启用前已有持仓%')
  );

UPDATE ast_asset a
JOIN tmp_opening_position_trade t ON t.asset_id = a.id
SET a.baseline_at = NULL,
    a.baseline_qty = NULL,
    a.baseline_avg_cost = NULL;

DELETE FROM ast_ledger_baseline
WHERE id IN (SELECT baseline_id FROM tmp_opening_position_trade);

DROP TEMPORARY TABLE IF EXISTS tmp_opening_position_trade;
