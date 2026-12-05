-- 034～041：账本流水、批次、价格快照与版本化估值表。
-- JSON 派生字段使用 TEXT 存储，服务层统一序列化，兼容 MySQL 8 与 H2 MySQL 测试模式。

-- 034：交易流水（可更正，红冲只追加反向行）
CREATE TABLE ast_trade (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  user_id            BIGINT       NOT NULL,
  asset_id           BIGINT       NOT NULL,
  cash_account_id    BIGINT       NOT NULL,
  side               VARCHAR(16)  NOT NULL,
  qty                DECIMAL(18,6) NOT NULL,
  price              DECIMAL(18,6) NOT NULL,
  fee                DECIMAL(65,18) NOT NULL DEFAULT 0,
  amount             DECIMAL(65,18) NOT NULL,
  realized_pnl       DECIMAL(65,18) NULL,
  avg_cost_after     DECIMAL(18,6) NOT NULL,
  cost_basis_after   DECIMAL(65,18) NOT NULL,
  realized_pnl_after DECIMAL(65,18) NOT NULL,
  cost_delta         DECIMAL(65,18) NOT NULL,
  reverse_of         BIGINT NULL,
  fx_rate            DECIMAL(18,8) NOT NULL,
  fx_rate_date       DATE NULL,
  fx_rate_mode       VARCHAR(8) NOT NULL,
  cash_balance_after DECIMAL(65,18) NOT NULL,
  origin_batch_id    BIGINT NOT NULL,
  batch_entry_no     INT NOT NULL,
  traded_at          DATETIME(3) NOT NULL,
  remark             VARCHAR(255) NULL,
  revision_no        INT NOT NULL DEFAULT 0,
  voided_at          DATETIME(3) NULL,
  created_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_trade_side CHECK (side IN ('BUY','SELL','REVERSE_BUY','REVERSE_SELL')),
  CONSTRAINT ck_trade_qty CHECK (qty > 0),
  CONSTRAINT ck_trade_price CHECK (price > 0),
  CONSTRAINT ck_trade_fee CHECK (fee >= 0),
  CONSTRAINT uk_trade_reverse_of UNIQUE (reverse_of),
  CONSTRAINT uk_trade_batch_entry UNIQUE (user_id, origin_batch_id, batch_entry_no)
);
CREATE INDEX idx_trade_user_traded ON ast_trade (user_id, traded_at);
CREATE INDEX idx_trade_user_asset_time ON ast_trade (user_id, asset_id, traded_at);
CREATE INDEX idx_trade_user_account_time ON ast_trade (user_id, cash_account_id, traded_at);
CREATE INDEX idx_trade_user_voided ON ast_trade (user_id, voided_at);

-- 034：现金出入金流水
CREATE TABLE ast_cash_flow (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  user_id            BIGINT       NOT NULL,
  cash_account_id    BIGINT       NOT NULL,
  type               VARCHAR(8)   NOT NULL,
  amount             DECIMAL(65,18) NOT NULL,
  currency           VARCHAR(16)  NOT NULL,
  fx_rate            DECIMAL(18,8) NOT NULL,
  fx_rate_date       DATE NULL,
  fx_rate_mode       VARCHAR(8) NOT NULL,
  cash_balance_after DECIMAL(65,18) NOT NULL,
  origin_batch_id    BIGINT NOT NULL,
  batch_entry_no     INT NOT NULL,
  occurred_at        DATETIME(3) NOT NULL,
  revision_no        INT NOT NULL DEFAULT 0,
  voided_at          DATETIME(3) NULL,
  reverse_of         BIGINT NULL,
  remark             VARCHAR(255) NULL,
  created_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_cash_flow_type CHECK (type IN ('DEPOSIT','WITHDRAW')),
  CONSTRAINT ck_cash_flow_amount CHECK (amount > 0),
  CONSTRAINT uk_cash_flow_batch_entry UNIQUE (user_id, origin_batch_id, batch_entry_no),
  CONSTRAINT uk_cash_flow_reverse_of UNIQUE (reverse_of)
);
CREATE INDEX idx_cash_flow_user_time ON ast_cash_flow (user_id, occurred_at);
CREATE INDEX idx_cash_flow_account_time ON ast_cash_flow (user_id, cash_account_id, occurred_at);

-- 035：校准锚点
CREATE TABLE ast_ledger_baseline (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  user_id            BIGINT       NOT NULL,
  subject_type       VARCHAR(16)  NOT NULL,
  subject_id         BIGINT       NOT NULL,
  baseline_at        DATETIME(3) NOT NULL,
  action             VARCHAR(16) NOT NULL DEFAULT 'CALIBRATE',
  before_json        TEXT NOT NULL,
  after_json         TEXT NULL,
  reason             VARCHAR(255) NULL,
  batch_id           BIGINT NOT NULL,
  revert_of_batch_id BIGINT NULL,
  operator_id        BIGINT NOT NULL,
  created_at         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_baseline_subject CHECK (subject_type IN ('POSITION','CASH')),
  CONSTRAINT ck_baseline_action CHECK (action IN ('CALIBRATE','REVERT'))
);
CREATE INDEX idx_baseline_subject ON ast_ledger_baseline (user_id, subject_type, subject_id, baseline_at);
CREATE INDEX idx_baseline_user_batch ON ast_ledger_baseline (user_id, batch_id);

-- 035：流水修订历史
CREATE TABLE ast_trade_revision (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  user_id        BIGINT       NOT NULL,
  subject_type   VARCHAR(16)  NOT NULL,
  subject_id     BIGINT       NOT NULL,
  revision_no    INT NOT NULL,
  action         VARCHAR(8) NOT NULL,
  before_json    TEXT NOT NULL,
  after_json     TEXT NULL,
  changed_fields VARCHAR(255) NOT NULL,
  reason         VARCHAR(255) NULL,
  batch_id       BIGINT NOT NULL,
  operator_id    BIGINT NOT NULL,
  created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_revision_subject CHECK (subject_type IN ('TRADE','CASH_FLOW')),
  CONSTRAINT ck_revision_action CHECK (action IN ('AMEND','VOID')),
  CONSTRAINT uk_ledger_revision UNIQUE (subject_type, subject_id, revision_no)
);
CREATE INDEX idx_revision_user_created ON ast_trade_revision (user_id, created_at);

-- 035/046/047：幂等批次与可恢复任务
CREATE TABLE ast_ledger_batch (
  id                  BIGINT        NOT NULL AUTO_INCREMENT,
  user_id             BIGINT        NOT NULL,
  operation           VARCHAR(32)   NOT NULL,
  idempotency_key     VARBINARY(64) NOT NULL,
  request_hash        CHAR(64)      NOT NULL,
  request_body        TEXT NOT NULL,
  impact_from         DATETIME(3) NULL,
  input_version       BIGINT NULL,
  published_version   BIGINT NULL,
  state               VARCHAR(16) NOT NULL,
  initial_http_status SMALLINT NULL,
  initial_response    TEXT NULL,
  result_body         TEXT NULL,
  error_body          TEXT NULL,
  attempt_no          INT NOT NULL DEFAULT 0,
  lease_token         VARCHAR(36) NULL,
  lease_until         DATETIME(3) NULL,
  created_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_batch_state CHECK (state IN ('PENDING','REPLAYING','REBUILDING','RECONCILING','PUBLISHED','FAILED')),
  CONSTRAINT uk_ledger_request UNIQUE (user_id, operation, idempotency_key)
);
CREATE INDEX idx_batch_queue ON ast_ledger_batch (state, lease_until, id);
CREATE INDEX idx_batch_user ON ast_ledger_batch (user_id, id);

-- 039：全局共享价格快照
CREATE TABLE mkt_price_snapshot (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  market_code VARCHAR(16) NOT NULL,
  symbol      VARCHAR(32) NOT NULL,
  currency    VARCHAR(16) NOT NULL,
  price       DECIMAL(18,6) NOT NULL,
  captured_at DATETIME(3) NOT NULL,
  source      VARCHAR(64) NOT NULL,
  stale       TINYINT NOT NULL DEFAULT 0,
  provider    VARCHAR(64) NOT NULL,
  created_at  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_price_snapshot_stale CHECK (stale IN (0,1)),
  CONSTRAINT uk_price_identity_time UNIQUE (market_code, symbol, captured_at)
);
CREATE INDEX idx_price_lookup ON mkt_price_snapshot (market_code, symbol, captured_at DESC);

-- 041：版本化用户估值快照
CREATE TABLE val_valuation_snapshot (
  id               BIGINT       NOT NULL AUTO_INCREMENT,
  user_id          BIGINT       NOT NULL,
  captured_at      DATETIME(3) NOT NULL,
  business_date    DATE NOT NULL,
  batch_id         BIGINT NOT NULL DEFAULT 0,
  attempt_no       INT NOT NULL DEFAULT 0,
  is_current       TINYINT NOT NULL DEFAULT 0,
  cur_key          DATETIME(3) NULL,
  is_eod           TINYINT NOT NULL DEFAULT 0,
  cur_eod_date     DATE NULL,
  cost_ms          INT NOT NULL DEFAULT 0,
  expected_count   INT NOT NULL DEFAULT 0,
  valued_count     INT NOT NULL DEFAULT 0,
  daily_pnl        DECIMAL(65,18) NULL,
  daily_pnl_rate   DECIMAL(10,6) NULL,
  fx_rates_cny     TEXT NOT NULL,
  net_cash_flow    DECIMAL(65,18) NOT NULL DEFAULT 0,
  reconcile_status VARCHAR(16) NOT NULL,
  correction_of    BIGINT NULL,
  created_at       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_valuation_current CHECK (is_current IN (0,1)),
  CONSTRAINT ck_valuation_eod CHECK (is_eod IN (0,1)),
  CONSTRAINT ck_valuation_reconcile CHECK (reconcile_status IN ('PASS','FAIL','SKIP')),
  CONSTRAINT uk_valuation_user_time_batch UNIQUE (user_id, captured_at, batch_id, attempt_no),
  CONSTRAINT uk_valuation_user_current_time UNIQUE (user_id, cur_key),
  CONSTRAINT uk_valuation_user_current_eod UNIQUE (user_id, cur_eod_date)
);
CREATE INDEX idx_valuation_user_current ON val_valuation_snapshot (user_id, is_current, captured_at);
CREATE INDEX idx_valuation_user_eod ON val_valuation_snapshot (user_id, is_current, is_eod, business_date);

CREATE TABLE val_holding_snapshot (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  captured_at    DATETIME(3) NOT NULL,
  user_id        BIGINT       NOT NULL,
  asset_id       BIGINT       NOT NULL,
  batch_id       BIGINT NOT NULL DEFAULT 0,
  attempt_no     INT NOT NULL DEFAULT 0,
  is_current     TINYINT NOT NULL DEFAULT 0,
  cur_key        DATETIME(3) NULL,
  symbol         VARCHAR(32) NOT NULL,
  quantity       DECIMAL(18,6) NOT NULL,
  avg_cost       DECIMAL(18,6) NOT NULL,
  cost_basis     DECIMAL(65,18) NOT NULL,
  price          DECIMAL(18,6) NOT NULL,
  price_currency VARCHAR(16) NOT NULL,
  fx_rate        DECIMAL(18,8) NULL,
  market_value   DECIMAL(65,18) NULL,
  floating_pnl   DECIMAL(65,18) NULL,
  stale          TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT ck_holding_current CHECK (is_current IN (0,1)),
  CONSTRAINT ck_holding_stale CHECK (stale IN (0,1)),
  CONSTRAINT uk_holding_user_asset_time_batch UNIQUE (user_id, asset_id, captured_at, batch_id, attempt_no),
  CONSTRAINT uk_holding_user_asset_current_time UNIQUE (user_id, asset_id, cur_key)
);
CREATE INDEX idx_holding_user_time ON val_holding_snapshot (user_id, captured_at, is_current, asset_id);

CREATE TABLE val_reconciliation_log (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  user_id        BIGINT       NOT NULL,
  valuation_id   BIGINT       NOT NULL,
  path_a_daily   DECIMAL(65,18) NOT NULL,
  path_b_daily   DECIMAL(65,18) NOT NULL,
  diff           DECIMAL(65,18) NOT NULL,
  detail         TEXT NULL,
  alerted        TINYINT NOT NULL DEFAULT 0,
  created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_reconciliation_alerted CHECK (alerted IN (0,1))
);
CREATE INDEX idx_reconciliation_user_val ON val_reconciliation_log (user_id, valuation_id);
