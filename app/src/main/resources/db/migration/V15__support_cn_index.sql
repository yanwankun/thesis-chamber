-- 116：支持中国交易所指数；先开放上交所指数，行情复用 CnStockHttpProvider。

INSERT INTO sys_asset_class
(class_code, name, default_unit, quote_scale, qty_scale, supports_kline, fallback_timezone, fallback_session, state, sort_no)
VALUES
('INDEX', '指数', '点', 2, 6, 1, 'Asia/Shanghai',
 '{"days":[1,2,3,4,5],"allDay":true}', 'ACTIVE', 15)
ON DUPLICATE KEY UPDATE
  name = VALUES(name),
  default_unit = VALUES(default_unit),
  quote_scale = VALUES(quote_scale),
  qty_scale = VALUES(qty_scale),
  supports_kline = VALUES(supports_kline),
  fallback_timezone = VALUES(fallback_timezone),
  fallback_session = VALUES(fallback_session),
  state = VALUES(state),
  sort_no = VALUES(sort_no);

INSERT INTO mkt_market
(market_code, class_code, name, symbol_pattern, symbol_example, currency, fx_required, provider,
 provider_params, timezone, trading_session, unit, price_scale, state, enabled, sort_no)
VALUES
('SSE_INDEX', 'INDEX', '上交所指数', '^[0-9]{6}[.]SH$', '000001.SH', 'CNY', 0,
 'CnStockHttpProvider', '{"secidPrefix":"1."}', 'Asia/Shanghai',
 '{"days":[1,2,3,4,5],"dayBasis":"START","intervals":[{"start":"09:30","end":"11:30"},{"start":"13:00","end":"15:00"}]}',
 '点', 2, 'ACTIVE', 1, 5)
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

-- 本地目录先收录基准指数；外部检索仍可返回更多上交所指数。
INSERT INTO mkt_instrument
(asset_type, market_code, display_type, symbol, name, currency, unit, market, provider, state, enabled, sort_no, note)
VALUES
('INDEX', 'SSE_INDEX', 'INDEX', '000001.SH', '上证指数', 'CNY', '点', '上交所指数',
 'CnStockHttpProvider', 'AVAILABLE', 1, 5, NULL)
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
