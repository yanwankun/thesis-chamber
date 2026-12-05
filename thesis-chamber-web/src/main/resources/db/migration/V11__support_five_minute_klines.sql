-- 5 分钟 K 线使用原生抽取并落库；1M/1Y 仍由日线查询时派生。
ALTER TABLE mkt_kline DROP CONSTRAINT ck_kline_interval;
ALTER TABLE mkt_kline
  ADD CONSTRAINT ck_kline_interval CHECK (interval_code IN ('5M','1H','4H','1D'));
