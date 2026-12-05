package org.chamber.app.market;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.dao.market.MktMarket;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.infra.market.MarketDataProviderRouter;

/** 071：K 线查询；5M/1H/4H/1D 读库，1M/1Y 由 1D 派生。 */
@Service
public class KlineQueryService {
    private final AstAssetMapper assetMapper;
    private final MktMarketMapper marketMapper;
    private final MktKlineMapper klineMapper;
    private final MarketDataProviderRouter router;

    public KlineQueryService(AstAssetMapper assetMapper,
                             MktMarketMapper marketMapper,
                             MktKlineMapper klineMapper,
                             MarketDataProviderRouter router) {
        this.assetMapper = assetMapper;
        this.marketMapper = marketMapper;
        this.klineMapper = klineMapper;
        this.router = router;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> query(long assetId, String interval, Integer limit,
                                     LocalDateTime from, LocalDateTime to) {
        AstAsset asset = assetMapper.selectById(assetId);
        if (asset == null) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        String normalized = normalizeInterval(interval);
        MktMarket market = marketMapper.selectById(asset.getMarketCode());
        boolean providerSupports = market != null && router.route(market.getProvider())
                .capabilities().kline();
        Map<String, Object> response = base(asset, market, normalized);
        if (!providerSupports) {
            response.put("bars", List.of());
            response.put("lastUpdated", null);
            response.put("stale", false);
            return response;
        }

        List<MktKline> rows = selectRows(asset, normalized, limit, from, to);
        List<Map<String, Object>> bars = "1M".equals(normalized) || "1Y".equals(normalized)
                ? aggregate(rows, normalized) : rows.stream().map(this::bar).toList();
        response.put("bars", bars);
        response.put("lastUpdated", rows.stream().map(MktKline::getUpdatedAt)
                .filter(java.util.Objects::nonNull).max(LocalDateTime::compareTo).orElse(null));
        response.put("stale", false);
        return response;
    }


    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<MktKline> selectRows(AstAsset asset, String interval, Integer limit,
                                      LocalDateTime from, LocalDateTime to) {
        // limit 单独用 → 最新 N 根；from/to 与 limit 同用 → 区间内最新 N 根（向前翻页）；
        // 仅传 from/to 不传 limit → 区间全量，保留原语义。
        int safeLimit = limit == null ? 200 : limit;
        if (safeLimit < 1 || safeLimit > 5000) {
            throw new BizException(BizCode.PARAM_INVALID, "limit 必须在 1..5000");
        }
        if ("1M".equals(interval) || "1Y".equals(interval)) {
            safeLimit = interval.equals("1M") ? Math.min(5000, safeLimit * 21) : Math.min(5000, safeLimit * 250);
        }
        QueryWrapper<MktKline> wrapper = new QueryWrapper<MktKline>()
                .eq("market_code", asset.getMarketCode()).eq("symbol", asset.getSymbol());
        if ("1M".equals(interval) || "1Y".equals(interval)) {
            wrapper.eq("interval_code", "1D");
        } else {
            wrapper.eq("interval_code", interval);
        }
        if (to != null) wrapper.le("bucket_start", to);
        if (from != null) wrapper.ge("bucket_start", from);
        if (limit != null || from == null) wrapper.last("LIMIT " + safeLimit);
        List<MktKline> selected = klineMapper.selectList(wrapper.orderByDesc("bucket_start"));
        java.util.Collections.reverse(selected);
        return selected;
    }

    private List<Map<String, Object>> aggregate(List<MktKline> rows, String interval) {
        Map<String, List<MktKline>> groups = new LinkedHashMap<>();
        for (MktKline row : rows) {
            var local = row.getBucketStart();
            String key = "1M".equals(interval)
                    ? YearMonth.from(local).toString()
                    : String.valueOf(local.getYear());
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        return groups.values().stream().map(this::aggregateGroup).toList();
    }

    private Map<String, Object> aggregateGroup(List<MktKline> rows) {
        MktKline first = rows.get(0);
        MktKline last = rows.get(rows.size() - 1);
        Map<String, Object> bar = bar(first);
        bar.put("bucketStart", first.getBucketStart());
        bar.put("high", max(rows));
        bar.put("low", min(rows));
        bar.put("close", money(last.getClose(), 6));
        bar.put("volume", sum(rows.stream().map(MktKline::getVolume).toList(), 8));
        boolean allAmount = rows.stream().allMatch(row -> row.getAmount() != null);
        bar.put("amount", allAmount ? sum(rows.stream().map(MktKline::getAmount).toList(), 18) : null);
        bar.put("closed", last.getClosed() != null && last.getClosed() == 1);
        return bar;
    }

    private Map<String, Object> bar(MktKline row) {
        Map<String, Object> bar = new LinkedHashMap<>();
        bar.put("bucketStart", row.getBucketStart());
        bar.put("open", money(row.getOpen(), 6));
        bar.put("high", money(row.getHigh(), 6));
        bar.put("low", money(row.getLow(), 6));
        bar.put("close", money(row.getClose(), 6));
        bar.put("volume", row.getVolume() == null ? null : money(row.getVolume(), 8));
        bar.put("amount", row.getAmount() == null ? null : money(row.getAmount(), 18));
        bar.put("closed", row.getClosed() != null && row.getClosed() == 1);
        return bar;
    }

    private Map<String, Object> base(AstAsset asset, MktMarket market, String interval) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("assetId", asset.getId());
        response.put("marketCode", asset.getMarketCode());
        response.put("symbol", asset.getSymbol());
        response.put("name", asset.getName());
        response.put("type", asset.getType());
        response.put("interval", interval);
        response.put("currency", asset.getCurrency());
        response.put("source", market == null ? null : market.getProvider());
        return response;
    }

    private static String normalizeInterval(String value) {
        if (value == null || value.isBlank()) {
            throw new BizException(BizCode.PARAM_INVALID, "interval 必填");
        }
        String interval = value.toUpperCase();
        if (!List.of("5M", "1H", "4H", "1D", "1M", "1Y").contains(interval)) {
            throw new BizException(BizCode.PARAM_INVALID, "interval 只支持 5M|1H|4H|1D|1M|1Y");
        }
        return interval;
    }

    private static BigDecimal max(List<MktKline> rows) {
        return rows.stream().map(MktKline::getHigh).reduce(BigDecimal::max).orElseThrow();
    }

    private static BigDecimal min(List<MktKline> rows) {
        return rows.stream().map(MktKline::getLow).reduce(BigDecimal::min).orElseThrow();
    }

    private static BigDecimal sum(List<BigDecimal> values, int scale) {
        return values.stream().filter(value -> value != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add).setScale(scale, RoundingMode.HALF_UP);
    }

    private static String money(BigDecimal value, int scale) {
        return value == null ? null : value.setScale(scale, RoundingMode.HALF_UP).toPlainString();
    }
}


