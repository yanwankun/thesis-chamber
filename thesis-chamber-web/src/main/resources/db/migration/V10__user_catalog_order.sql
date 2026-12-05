-- 用户目录顺序：候选标的与已录入标的共用一套个性化展示顺序。
CREATE TABLE usr_catalog_order_item (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  user_id      BIGINT       NOT NULL,
  market_code  VARCHAR(16)  NOT NULL,
  symbol       VARCHAR(32)  NOT NULL,
  sort_no      INT          NOT NULL DEFAULT 0,
  created_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_catalog_order_user_symbol (user_id, market_code, symbol),
  KEY idx_catalog_order_user_sort (user_id, sort_no, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='资产目录用户排序';