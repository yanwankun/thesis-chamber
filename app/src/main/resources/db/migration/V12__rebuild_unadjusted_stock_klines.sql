-- Stock K-lines were previously populated from a forward-adjusted source. Historical
-- back-adjustment can produce negative prices for old stocks, so rebuild all stock
-- K-lines from the unadjusted provider on the next application startup.
DELETE FROM mkt_kline
 WHERE market_code IN ('SSE', 'SZSE', 'BSE', 'HKEX')
   AND source = 'CnStockHttpProvider';

-- Clear completion markers only for stock assets; startup backfill will recreate
-- their full available history. Crypto and other market markers are preserved.
DELETE FROM sys_system_config
 WHERE config_key LIKE 'kline_full_history:%'
   AND SUBSTRING_INDEX(config_key, ':', -1) IN (
       SELECT CAST(id AS CHAR)
         FROM ast_asset
        WHERE market_code IN ('SSE', 'SZSE', 'BSE', 'HKEX')
   );

-- Defense in depth: application validation rejects negative OHLC, and the database
-- enforces the same invariant for any future write path.
ALTER TABLE mkt_kline
  ADD CONSTRAINT ck_kline_nonnegative_ohlc
  CHECK (open >= 0 AND high >= 0 AND low >= 0 AND close >= 0);