-- 家庭部署允许手动录入标的；历史版本只写 ast_asset，导致资产目录 catalogMiss。
-- 这里将仍然启用的用户资产回填为目录行，后续新增标的由 AssetService 自动同步。
INSERT INTO mkt_instrument
(asset_type, market_code, display_type, symbol, name, currency, unit,
 market, provider, state, enabled, sort_no, note)
SELECT
    market.class_code,
    asset.market_code,
    market.class_code,
    asset.symbol,
    LEFT(MIN(asset.name), 64),
    MIN(asset.currency),
    COALESCE(market.unit, asset_class.default_unit, '份'),
    market.name,
    market.provider,
    'AVAILABLE',
    1,
    9000,
    '历史标的自动回填'
FROM ast_asset AS asset
JOIN mkt_market AS market
  ON market.market_code = asset.market_code
JOIN sys_asset_class AS asset_class
  ON asset_class.class_code = market.class_code
LEFT JOIN mkt_instrument AS instrument
  ON instrument.market_code = asset.market_code
 AND instrument.symbol = asset.symbol
WHERE asset.status = 'ACTIVE'
  AND instrument.id IS NULL
GROUP BY
    market.class_code,
    asset.market_code,
    asset.symbol,
    market.unit,
    asset_class.default_unit,
    market.provider,
    market.name;
