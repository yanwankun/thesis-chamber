package org.chamber.app.personal;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.app.personal.dto.WatchItemsRequest;
import org.chamber.app.personal.dto.WatchItemsResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.chamber.dao.personal.UsrWatchItem;
import org.chamber.dao.personal.UsrWatchItemMapper;

/** 108 常看清单：覆盖式保存，收藏和常看互不影响。 */
@Service
public class WatchItemService {
    public static final int LIMIT = 8;
    private final UsrWatchItemMapper mapper;
    private final MktMarketMapper marketMapper;
    private final JdbcTemplate jdbcTemplate;

    public WatchItemService(UsrWatchItemMapper mapper,
                            MktMarketMapper marketMapper,
                            JdbcTemplate jdbcTemplate) {
        this.mapper = mapper;
        this.marketMapper = marketMapper;
        this.jdbcTemplate = jdbcTemplate;
    }

    public WatchItemsResponse list() {
        List<UsrWatchItem> rows = mapper.selectList(new QueryWrapper<UsrWatchItem>()
                .orderByAsc("sort_no", "id"));
        Map<String, Long> assetIds = assetIds(rows);
        List<WatchItemsResponse.Item> items = rows.stream()
                .map(row -> {
                    Long assetId = assetIds.get(row.getMarketCode() + "|" + row.getSymbol());
                    return new WatchItemsResponse.Item(row.getId(), row.getMarketCode(), row.getSymbol(),
                            row.getSortNo(), assetId, assetId != null);
                })
                .toList();
        return new WatchItemsResponse(items, rows.size(), LIMIT);
    }

    @Transactional
    public WatchItemsResponse replace(WatchItemsRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new BizException(BizCode.PARAM_INVALID, "items 不能为空");
        }
        if (request.items().size() > LIMIT) {
            throw new BizException(BizCode.PARAM_INVALID, "常看标的数量已达上限", Map.of("limit", LIMIT));
        }
        Set<String> unique = new HashSet<>();
        List<UsrWatchItem> rows = new ArrayList<>();
        for (WatchItemsRequest.Member member : request.items()) {
            String market = member == null || member.marketCode() == null ? "" : member.marketCode().trim();
            String symbol = member == null || member.symbol() == null ? "" : member.symbol().trim();
            if (market.isEmpty() || symbol.isEmpty() || symbol.length() > 32) {
                throw new BizException(BizCode.PARAM_INVALID, "marketCode/symbol 非法");
            }
            if (marketMapper.selectById(market) == null) {
                throw new BizException(BizCode.PARAM_INVALID, "marketCode 不存在: " + market);
            }
            if (!unique.add(market + "|" + symbol)) {
                throw new BizException(BizCode.PARAM_INVALID, "常看清单内标的重复");
            }
            UsrWatchItem row = new UsrWatchItem();
            row.setUserId(TenantContext.requireUserId());
            row.setMarketCode(market);
            row.setSymbol(symbol);
            row.setSortNo(rows.size());
            row.setCreatedAt(LocalDateTime.now());
            row.setUpdatedAt(LocalDateTime.now());
            rows.add(row);
        }
        List<UsrWatchItem> oldRows = mapper.selectList(new QueryWrapper<>());
        oldRows.forEach(row -> mapper.deleteById(row.getId()));
        rows.forEach(mapper::insert);
        return list();
    }

    private Map<String, Long> assetIds(List<UsrWatchItem> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<String> predicates = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        args.add(TenantContext.requireUserId());
        for (UsrWatchItem row : rows) {
            predicates.add("(market_code = ? AND symbol = ?)");
            args.add(row.getMarketCode());
            args.add(row.getSymbol());
        }
        Map<String, Long> result = new HashMap<>();
        jdbcTemplate.query("""
                SELECT id, market_code, symbol FROM ast_asset
                WHERE user_id = ? AND (%s)
                """.formatted(String.join(" OR ", predicates)), rs -> {
            result.put(rs.getString("market_code") + "|" + rs.getString("symbol"), rs.getLong("id"));
        }, args.toArray());
        return result;
    }
}

