-- 117：开放深交所指数；创业板指/深证成指等复用 CnStockHttpProvider。

INSERT INTO mkt_market
(market_code, class_code, name, symbol_pattern, symbol_example, currency, fx_required, provider,
 provider_params, timezone, trading_session, unit, price_scale, state, enabled, sort_no)
VALUES
('SZSE_INDEX', 'INDEX', '深交所指数', '^399[0-9]{3}[.]SZ$', '399006.SZ', 'CNY', 0,
 'CnStockHttpProvider', '{"secidPrefix":"0."}', 'Asia/Shanghai',
 '{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:30","end":"11:30"},{"start":"13:00","end":"15:00"}]}',
 '点', 2, 'ACTIVE', 1, 6)
ON DUPLICATE KEY UPDATE
  class_code = VALUES(class_code),
  name = VALUES(name),
  symbol_pattern = VALUES(symbol_pattern),
  symbol_example = VALUES(symbol_example),
  currency = VALUES(currency),
  fx_required = VALUES(fx_required),
  provider = VALUES(provider),
  provider_params = VALUES(provider_params),
  timezone = VALUES(timezone),
  trading_session = VALUES(trading_session),
  unit = VALUES(unit),
  price_scale = VALUES(price_scale),
  state = VALUES(state),
  enabled = VALUES(enabled),
  sort_no = VALUES(sort_no),
  updated_at = CURRENT_TIMESTAMP(3);

-- 本地目录收录两个核心深市指数；其余深市指数仍可通过外部检索补充。
INSERT INTO mkt_instrument
(asset_type, market_code, display_type, symbol, name, currency, unit, market, provider, state, enabled, sort_no, note)
VALUES
('INDEX', 'SZSE_INDEX', 'INDEX', '399001.SZ', '深证成指', 'CNY', '点', '深交所指数',
 'CnStockHttpProvider', 'AVAILABLE', 1, 6, NULL),
('INDEX', 'SZSE_INDEX', 'INDEX', '399006.SZ', '创业板指', 'CNY', '点', '深交所指数',
 'CnStockHttpProvider', 'AVAILABLE', 1, 7, NULL)
ON DUPLICATE KEY UPDATE
  asset_type = VALUES(asset_type),
  display_type = VALUES(display_type),
  name = VALUES(name),
  currency = VALUES(currency),
  unit = VALUES(unit),
  market = VALUES(market),
  provider = VALUES(provider),
  state = VALUES(state),
  enabled = VALUES(enabled),
  sort_no = VALUES(sort_no),
  updated_at = CURRENT_TIMESTAMP(3);
