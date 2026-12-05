-- 118：开放北交所指数；当前收录北证50，行情复用 CnStockHttpProvider。

INSERT INTO mkt_market
(market_code, class_code, name, symbol_pattern, symbol_example, currency, fx_required, provider,
 provider_params, timezone, trading_session, unit, price_scale, state, enabled, sort_no)
VALUES
('BSE_INDEX', 'INDEX', '北交所指数', '^899[0-9]{3}[.]BJ$', '899050.BJ', 'CNY', 0,
 'CnStockHttpProvider', '{"secidPrefix":"0."}', 'Asia/Shanghai',
 '{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:30","end":"11:30"},{"start":"13:00","end":"15:00"}]}',
 '点', 2, 'ACTIVE', 1, 7)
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

INSERT INTO mkt_instrument
(asset_type, market_code, display_type, symbol, name, currency, unit, market, provider, state, enabled, sort_no, note)
VALUES
('INDEX', 'BSE_INDEX', 'INDEX', '899050.BJ', '北证50', 'CNY', '点', '北交所指数',
 'CnStockHttpProvider', 'AVAILABLE', 1, 8, NULL)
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
