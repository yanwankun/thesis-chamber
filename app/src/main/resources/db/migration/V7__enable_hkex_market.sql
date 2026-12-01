-- 港股已接入报价、标的检索和日线回补，纳入可录入市场。
UPDATE mkt_market
SET state = 'ACTIVE', enabled = 1, updated_at = CURRENT_TIMESTAMP(3)
WHERE market_code = 'HKEX';
