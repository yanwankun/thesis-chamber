-- 069/076：1H/4H/1D K线落库与 Provider 运行健康摘要。
-- JSON 使用 TEXT，兼容 H2 MySQL 测试模式。
CREATE TABLE mkt_kline (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  market_code   VARCHAR(16)  NOT NULL,
  asset_type    VARCHAR(16)  NOT NULL,
  symbol        VARCHAR(32)  NOT NULL,
  interval_code VARCHAR(4)   NOT NULL,
  bucket_start  DATETIME(3)  NOT NULL,
  open          DECIMAL(18,6) NOT NULL,
  high          DECIMAL(18,6) NOT NULL,
  low           DECIMAL(18,6) NOT NULL,
  close         DECIMAL(18,6) NOT NULL,
  volume        DECIMAL(24,8) NULL,
  amount        DECIMAL(65,18) NULL,
  currency      VARCHAR(16)  NOT NULL,
  source        VARCHAR(64)  NOT NULL,
  closed        TINYINT      NOT NULL DEFAULT 1,
  created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  CONSTRAINT ck_kline_interval CHECK (interval_code IN ('1H','4H','1D')),
  UNIQUE KEY uk_symbol_bucket (market_code, symbol, interval_code, bucket_start)
);
CREATE INDEX idx_kline_bucket ON mkt_kline (market_code, symbol, interval_code, bucket_start);

CREATE TABLE mkt_provider_health (
  provider       VARCHAR(64)  NOT NULL,
  capabilities   TEXT         NOT NULL,
  status         VARCHAR(16)  NOT NULL DEFAULT 'UNKNOWN',
  latency_ms     INT          NULL,
  last_ok_at     DATETIME(3)  NULL,
  last_error_at  DATETIME(3)  NULL,
  last_error     VARCHAR(512) NULL,
  updated_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (provider),
  CONSTRAINT ck_provider_status CHECK (status IN ('UP','DEGRADED','DOWN','UNKNOWN'))
);
