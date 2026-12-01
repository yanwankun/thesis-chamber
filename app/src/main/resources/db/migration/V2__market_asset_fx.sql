-- 020/023/028/031：资产与市场字典、资产、现金账户、币种与日汇率（技术方案 §3.3～3.4）
-- 结构化时段配置按 JSON 文本保存，服务层统一解析；这里使用 TEXT 兼容 MySQL/H2 测试环境。

-- 资产大类字典（全局，稳定字典）
CREATE TABLE sys_asset_class (
  class_code         VARCHAR(16)  NOT NULL COMMENT 'STOCK|FUND|GOLD|CRYPTO|CASH',
  name               VARCHAR(32)  NOT NULL,
  default_unit       VARCHAR(16)  NOT NULL,
  quote_scale        TINYINT      NOT NULL DEFAULT 2,
  qty_scale          TINYINT      NOT NULL DEFAULT 6,
  supports_kline     TINYINT      NOT NULL DEFAULT 1,
  fallback_timezone  VARCHAR(32)  NOT NULL DEFAULT 'Asia/Shanghai',
  fallback_session   TEXT         NULL,
  state              VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  sort_no            INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (class_code)
);

CREATE TABLE mkt_market (
  market_code        VARCHAR(16)  NOT NULL,
  class_code         VARCHAR(16)  NOT NULL,
  name               VARCHAR(32)  NOT NULL,
  symbol_pattern     VARCHAR(128) NOT NULL,
  symbol_example     VARCHAR(32)  NULL,
  currency           VARCHAR(16)  NOT NULL,
  fx_required        TINYINT      NOT NULL DEFAULT 0,
  provider           VARCHAR(64)  NOT NULL,
  provider_params    TEXT         NULL,
  timezone           VARCHAR(32)  NOT NULL DEFAULT 'Asia/Shanghai',
  trading_session    TEXT         NULL,
  unit               VARCHAR(16)  NULL,
  price_scale        TINYINT      NULL,
  state              VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  enabled            TINYINT      NOT NULL DEFAULT 1,
  sort_no            INT          NOT NULL DEFAULT 0,
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (market_code),
  CONSTRAINT fk_market_class FOREIGN KEY (class_code) REFERENCES sys_asset_class(class_code)
);
CREATE INDEX idx_market_class_state ON mkt_market (class_code, state, enabled);

CREATE TABLE mkt_instrument (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  asset_type         VARCHAR(16)  NOT NULL,
  market_code        VARCHAR(16)  NOT NULL,
  display_type       VARCHAR(16)  NOT NULL,
  symbol             VARCHAR(32)  NOT NULL,
  name               VARCHAR(64)  NOT NULL,
  currency           VARCHAR(16)  NOT NULL,
  unit               VARCHAR(16)  NOT NULL,
  market             VARCHAR(64)  NULL,
  provider           VARCHAR(64)  NULL,
  state              VARCHAR(16)  NOT NULL DEFAULT 'AVAILABLE',
  enabled            TINYINT      NOT NULL DEFAULT 1,
  sort_no            INT          NOT NULL DEFAULT 0,
  note               VARCHAR(255) NULL,
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT uk_market_symbol UNIQUE (market_code, symbol)
);
CREATE INDEX idx_instrument_type_state ON mkt_instrument (asset_type, state, enabled);

-- 用户资产：数量/成本由账本流水驱动，新增时必须为零。
CREATE TABLE ast_asset (
  id                 BIGINT        NOT NULL AUTO_INCREMENT,
  user_id            BIGINT        NOT NULL,
  class_code         VARCHAR(16)   NOT NULL,
  market_code        VARCHAR(16)   NOT NULL,
  type               VARCHAR(16)   NOT NULL,
  symbol             VARCHAR(32)   NOT NULL,
  name               VARCHAR(128)  NOT NULL,
  currency           VARCHAR(16)   NOT NULL DEFAULT 'CNY',
  quantity           DECIMAL(18,6) NOT NULL DEFAULT 0,
  avg_cost           DECIMAL(18,6) NOT NULL DEFAULT 0,
  cost_basis         DECIMAL(65,18) NOT NULL DEFAULT 0,
  realized_pnl       DECIMAL(65,18) NOT NULL DEFAULT 0,
  baseline_at        DATETIME(3)   NULL,
  baseline_qty       DECIMAL(18,6) NULL,
  baseline_avg_cost  DECIMAL(18,6) NULL,
  status             VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
  feed_status        VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT uk_user_market_symbol UNIQUE (user_id, market_code, symbol)
);
CREATE INDEX idx_asset_user_status ON ast_asset (user_id, status);
CREATE INDEX idx_asset_user_feed_status ON ast_asset (user_id, feed_status);

-- 031：现金账户。同币种可多户；账户名在同一用户内唯一。
CREATE TABLE ast_cash_account (
  id                 BIGINT        NOT NULL AUTO_INCREMENT,
  user_id            BIGINT        NOT NULL,
  currency           VARCHAR(16)   NOT NULL,
  account_name       VARCHAR(32)   NOT NULL,
  balance            DECIMAL(65,18) NOT NULL DEFAULT 0,
  opening_balance    DECIMAL(65,18) NOT NULL DEFAULT 0,
  opened_at          DATETIME(3)   NOT NULL,
  opening_fx_rate    DECIMAL(18,8) NULL,
  opening_fx_date    DATE          NULL,
  baseline_at        DATETIME(3)   NULL,
  baseline_balance   DECIMAL(65,18) NULL,
  adjustment         DECIMAL(65,18) NOT NULL DEFAULT 0,
  status             VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT uk_cash_account_user_name UNIQUE (user_id, account_name)
);
CREATE INDEX idx_cash_account_user_currency ON ast_cash_account (user_id, currency);
CREATE INDEX idx_cash_account_user_status ON ast_cash_account (user_id, status);

-- 028：币种字典。base_guard 是函数唯一约束的兼容实现，保证本位币至多一行。
CREATE TABLE mkt_fx_currency (
  currency           VARCHAR(16)  NOT NULL,
  name               VARCHAR(32)  NOT NULL,
  symbol             VARCHAR(8)   NULL,
  rate_scale         TINYINT      NOT NULL DEFAULT 4,
  provider_key       VARCHAR(32)  NULL,
  is_base            TINYINT      NOT NULL DEFAULT 0,
  enabled            TINYINT      NOT NULL DEFAULT 1,
  sort_no            INT          NOT NULL DEFAULT 0,
  base_guard         TINYINT GENERATED ALWAYS AS (CASE WHEN is_base = 1 THEN 1 ELSE NULL END),
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (currency),
  CONSTRAINT uk_fx_currency_base UNIQUE (base_guard)
);

CREATE TABLE mkt_fx_rate (
  id                 BIGINT        NOT NULL AUTO_INCREMENT,
  base_ccy           VARCHAR(16)   NOT NULL,
  quote_ccy          VARCHAR(16)   NOT NULL DEFAULT 'CNY',
  rate_date          DATE          NOT NULL,
  rate               DECIMAL(18,8) NOT NULL,
  is_carried         TINYINT       NOT NULL DEFAULT 0,
  carried_from       DATE          NULL,
  source             VARCHAR(64)   NOT NULL,
  fetched_at         DATETIME(3)   NOT NULL,
  applied_at         DATETIME(3)   NULL,
  created_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT uk_fx_pair_date UNIQUE (base_ccy, quote_ccy, rate_date),
  CONSTRAINT ck_fx_quote_cny CHECK (quote_ccy = 'CNY'),
  CONSTRAINT ck_fx_base_not_cny CHECK (base_ccy <> 'CNY'),
  CONSTRAINT ck_fx_carried_source CHECK (is_carried <> 1 OR carried_from IS NOT NULL)
);
CREATE INDEX idx_fx_pair_applied ON mkt_fx_rate (base_ccy, quote_ccy, applied_at);

-- 种子：V1 只开放 ACTIVE 市场；PREVIEW 市场仅用于候选展示和拒绝准入验证。
INSERT INTO sys_asset_class
(class_code, name, default_unit, quote_scale, qty_scale, supports_kline, fallback_timezone, fallback_session, state, sort_no)
VALUES
('STOCK','股票','股',2,6,1,'Asia/Shanghai','{"days":[1,2,3,4,5],"allDay":true}','ACTIVE',10),
('GOLD','贵金属','克',2,6,1,'Asia/Shanghai','{"days":[1,2,3,4,5],"allDay":true}','ACTIVE',20),
('CRYPTO','加密货币','个',2,6,1,'UTC','{"alwaysOn":true}','ACTIVE',30),
('FUND','场内基金','份',3,6,1,'Asia/Shanghai','{"days":[1,2,3,4,5],"allDay":true}','ACTIVE',40),
('CASH','现金','—',2,2,0,'Asia/Shanghai',NULL,'ACTIVE',90);

INSERT INTO mkt_market
(market_code, class_code, name, symbol_pattern, symbol_example, currency, fx_required, provider,
 provider_params, timezone, trading_session, unit, price_scale, state, enabled, sort_no)
VALUES
('SSE','STOCK','上交所','^\d{6}\.SH$','600519.SH','CNY',0,'CnStockHttpProvider','{"secidPrefix":"1."}','Asia/Shanghai','{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:30","end":"11:30"},{"start":"13:00","end":"15:00"}]}',NULL,NULL,'ACTIVE',1,10),
('SZSE','STOCK','深交所','^\d{6}\.SZ$','000001.SZ','CNY',0,'CnStockHttpProvider','{"secidPrefix":"0."}','Asia/Shanghai','{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:30","end":"11:30"},{"start":"13:00","end":"15:00"}]}',NULL,NULL,'ACTIVE',1,20),
('BSE','STOCK','北交所','^\d{6}\.BJ$','920001.BJ','CNY',0,'CnStockHttpProvider','{"secidPrefix":"0."}','Asia/Shanghai','{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:30","end":"11:30"},{"start":"13:00","end":"15:00"}]}',NULL,NULL,'ACTIVE',1,30),
('SGE','GOLD','上金所','^(AU9999|AU100G)$','AU9999','CNY',0,'GoldHttpProvider',NULL,'Asia/Shanghai','{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:00","end":"15:30","tag":"日市"},{"start":"20:00","end":"02:30","tag":"夜市"}]}',NULL,NULL,'ACTIVE',1,50),
('XAU_SPOT','GOLD','国际现货黄金','^XAU$','XAU','USD',1,'GoldHttpProvider',NULL,'UTC','{"days":[1,2,3,4,5],"allDay":true}',NULL,NULL,'ACTIVE',1,60),
('BINANCE','CRYPTO','币安','^[A-Z0-9]{2,20}$','BTC','USDT',1,'CryptoHttpProvider',NULL,'UTC','{"alwaysOn":true}',NULL,NULL,'ACTIVE',1,70),
('HKEX','STOCK','港交所','^\d{5}\.HK$','1810.HK','HKD',1,'CnStockHttpProvider',NULL,'Asia/Hong_Kong','{"days":[1,2,3,4,5],"intervals":[{"start":"09:30","end":"12:00"},{"start":"13:00","end":"16:00"}]}',NULL,NULL,'PREVIEW',1,40),
('NYSE','STOCK','纽交所','^[A-Z]{1,5}$','AAPL','USD',1,'UsStockHttpProvider',NULL,'America/New_York','{"days":[1,2,3,4,5],"intervals":[{"start":"09:30","end":"16:00"}]}',NULL,NULL,'PREVIEW',0,80);

INSERT INTO mkt_instrument
(asset_type, market_code, display_type, symbol, name, currency, unit, market, provider, state, enabled, sort_no, note)
VALUES
('STOCK','SSE','STOCK','600519.SH','贵州茅台','CNY','股','上交所','CnStockHttpProvider','AVAILABLE',1,10,NULL),
('STOCK','SZSE','STOCK','000001.SZ','平安银行','CNY','股','深交所','CnStockHttpProvider','AVAILABLE',1,20,NULL),
('GOLD','SGE','GOLD','AU9999','上海金','CNY','克','上金所','GoldHttpProvider','AVAILABLE',1,30,NULL),
('GOLD','SGE','GOLD','AU100G','上金所金条 100g','CNY','克','上金所','GoldHttpProvider','AVAILABLE',1,40,'GOLD 枚举值之一'),
('GOLD','XAU_SPOT','GOLD','XAU','国际现货黄金','USD','克','国际现货','GoldHttpProvider','AVAILABLE',1,50,NULL),
('CRYPTO','BINANCE','CRYPTO','BTC','比特币','USDT','个','币安','CryptoHttpProvider','AVAILABLE',1,60,NULL),
('CRYPTO','BINANCE','CRYPTO','BNB','币安币','USDT','个','币安','CryptoHttpProvider','AVAILABLE',1,70,NULL),
('STOCK','HKEX','HK_STOCK','1810.HK','小米集团-W','HKD','股','港交所','CnStockHttpProvider','PREVIEW',1,80,'V1 演示扩展'),
('STOCK','NYSE','STOCK','AAPL','Apple Inc.','USD','股','纽交所','UsStockHttpProvider','PREVIEW',1,90,'V1 演示扩展');

INSERT INTO mkt_fx_currency (currency, name, symbol, rate_scale, provider_key, is_base, enabled, sort_no)
VALUES
('CNY','人民币','¥',2,NULL,1,1,0),
('USDT','美元稳定币','$',4,'USDT',0,1,10),
('USD','美元','$',4,'USD',0,1,20),
('HKD','港元','HK$',4,'HKD',0,1,30),
('JPY','日元','¥',4,'JPY',0,1,40);
