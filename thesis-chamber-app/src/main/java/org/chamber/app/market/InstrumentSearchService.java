package org.chamber.app.market;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.app.market.dto.InstrumentSearchResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.chamber.dao.market.MktInstrument;
import org.chamber.dao.market.MktInstrumentMapper;
import org.chamber.infra.market.InstrumentSearchRateLimiter;
import org.chamber.infra.market.MarketDataProvider;
import org.chamber.infra.market.MarketDataProviderRouter;

/** 027：本地目录与当前用户资产优先，合并 Provider 候选；准入仍由 POST /assets 校验。 */
@Service
public class InstrumentSearchService {
    private static final Logger log = LoggerFactory.getLogger(InstrumentSearchService.class);

    private final MarketDataProviderRouter router;
    private final InstrumentSearchRateLimiter rateLimiter;
    private final MktInstrumentMapper instrumentMapper;
    private final AstAssetMapper assetMapper;

    public InstrumentSearchService(MarketDataProviderRouter router,
                                   InstrumentSearchRateLimiter rateLimiter,
                                   MktInstrumentMapper instrumentMapper,
                                   AstAssetMapper assetMapper) {
        this.router = router;
        this.rateLimiter = rateLimiter;
        this.instrumentMapper = instrumentMapper;
        this.assetMapper = assetMapper;
    }

    public InstrumentSearchResponse search(long userId, String keyword, String type, Integer limit) {
        return search(userId, keyword, type, limit, false);
    }

    /** localOnly 供账本录入使用：只搜已配置目录，不请求外部 Provider 扩展候选。 */
    public InstrumentSearchResponse search(long userId, String keyword, String type, Integer limit,
                                           boolean localOnly) {
        if (!rateLimiter.tryAcquire(userId)) {
            throw new BizException(BizCode.RATE_LIMITED);
        }
        String normalizedType = type == null || type.isBlank() ? null : type.trim().toUpperCase(Locale.ROOT);
        int safeLimit = limit == null ? 10 : Math.min(Math.max(limit, 1), 20);
        String normalizedKeyword = keyword.trim();
        Map<String, InstrumentSearchResponse.Candidate> merged = new LinkedHashMap<>();

        searchOwnedAssets(userId, normalizedType, normalizedKeyword, safeLimit).forEach(candidate ->
                merged.put(candidateKey(candidate), candidate));
        searchCatalog(normalizedType, normalizedKeyword, safeLimit).forEach(candidate ->
                merged.putIfAbsent(candidateKey(candidate), candidate));

        if (localOnly) {
            return new InstrumentSearchResponse(merged.values().stream()
                    .limit(safeLimit)
                    .toList(), false);
        }

        boolean degraded = false;
        for (MarketDataProvider provider : router.searchProviders()) {
            try {
                provider.searchInstruments(normalizedType, normalizedKeyword, safeLimit)
                        .stream()
                        .map(item -> new InstrumentSearchResponse.Candidate(item.marketCode(), item.symbol(),
                                item.name(), item.assetType(), item.currency(), item.unit(), item.provider(), null))
                        .forEach(candidate -> merged.putIfAbsent(candidateKey(candidate), candidate));
            } catch (Exception e) {
                degraded = true;
                log.warn("instrument search provider failed: provider={}, type={}, keywordLength={}",
                        provider.getClass().getSimpleName(), normalizedType, normalizedKeyword.length(), e);
            }
        }
        List<InstrumentSearchResponse.Candidate> candidates = merged.values().stream()
                .limit(safeLimit)
                .toList();
        return new InstrumentSearchResponse(candidates, degraded && candidates.isEmpty());
    }

    private List<InstrumentSearchResponse.Candidate> searchOwnedAssets(
            long userId, String type, String keyword, int limit) {
        QueryWrapper<AstAsset> query = new QueryWrapper<AstAsset>()
                .eq("user_id", userId)
                .eq("status", "ACTIVE")
                .and(wrapper -> wrapper.like("symbol", keyword).or().like("name", keyword))
                .orderByAsc("symbol")
                .last("LIMIT " + limit);
        if (type != null) {
            query.eq("type", type);
        }
        return assetMapper.selectList(query).stream()
                .map(item -> new InstrumentSearchResponse.Candidate(
                        item.getMarketCode(), item.getSymbol(), item.getName(), item.getType(),
                        item.getCurrency(), null, null, item.getId()))
                .toList();
    }

    private List<InstrumentSearchResponse.Candidate> searchCatalog(String type, String keyword, int limit) {
        QueryWrapper<MktInstrument> query = new QueryWrapper<MktInstrument>()
                .eq("enabled", 1)
                .and(wrapper -> wrapper.like("symbol", keyword).or().like("name", keyword))
                .orderByAsc("sort_no")
                .orderByAsc("symbol")
                .last("LIMIT " + limit);
        if (type != null) {
            query.eq("asset_type", type);
        }
        return instrumentMapper.selectList(query).stream()
                .map(item -> new InstrumentSearchResponse.Candidate(
                        item.getMarketCode(), item.getSymbol(), item.getName(), item.getAssetType(),
                        item.getCurrency(), item.getUnit(), item.getProvider(), null))
                .toList();
    }

    private static String candidateKey(InstrumentSearchResponse.Candidate candidate) {
        return candidate.marketCode() + "|" + candidate.symbol();
    }
}
