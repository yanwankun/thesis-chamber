-- 旧的股票 4H 按自然日聚合，实际等同于 1D；清理后由启动补偿按 08/12/16 点时钟桶从 1H 重建。
DELETE FROM mkt_kline
WHERE interval_code = '4H'
  AND market_code IN ('SSE', 'SZSE', 'BSE', 'HKEX');
