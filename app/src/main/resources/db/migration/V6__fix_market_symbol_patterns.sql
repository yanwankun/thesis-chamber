-- MySQL consumes backslashes in the V2 string literals, so A-share patterns were
-- stored as ^d{6}.SH$ instead of a digit matcher. Use character classes here to
-- avoid backslash interpretation in MySQL and Java.
UPDATE mkt_market
SET symbol_pattern = '^[0-9]{6}[.]SH$', updated_at = CURRENT_TIMESTAMP(3)
WHERE market_code = 'SSE';

UPDATE mkt_market
SET symbol_pattern = '^[0-9]{6}[.]SZ$', updated_at = CURRENT_TIMESTAMP(3)
WHERE market_code = 'SZSE';

UPDATE mkt_market
SET symbol_pattern = '^[0-9]{6}[.]BJ$', updated_at = CURRENT_TIMESTAMP(3)
WHERE market_code = 'BSE';

UPDATE mkt_market
SET symbol_pattern = '^[0-9]{5}[.]HK$', updated_at = CURRENT_TIMESTAMP(3)
WHERE market_code = 'HKEX';
