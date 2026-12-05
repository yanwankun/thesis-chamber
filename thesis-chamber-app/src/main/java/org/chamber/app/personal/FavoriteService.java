package org.chamber.app.personal;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.dao.market.MktMarketMapper;
import org.chamber.app.market.PriceService;
import org.chamber.app.personal.dto.FavoriteDetailResponse;
import org.chamber.app.personal.dto.FavoriteGroupRequest;
import org.chamber.app.personal.dto.FavoriteItemsRequest;
import org.chamber.app.personal.dto.FavoriteListResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.chamber.dao.personal.UsrFavoriteItem;
import org.chamber.dao.personal.UsrFavoriteItemMapper;
import org.chamber.dao.personal.UsrFavoriteList;
import org.chamber.dao.personal.UsrFavoriteListMapper;

/** 104～107 收藏分组与成员；只保存身份引用，展示信息实时解析。 */
@Service
public class FavoriteService {
    private static final int GROUP_LIMIT = 12;
    private static final int NAME_LIMIT = 32;
    private static final int ITEM_BATCH_LIMIT = 100;

    private final UsrFavoriteListMapper listMapper;
    private final UsrFavoriteItemMapper itemMapper;
    private final MktMarketMapper marketMapper;
    private final JdbcTemplate jdbcTemplate;
    private final PriceService priceService;
    private final MktKlineMapper klineMapper;

    public FavoriteService(UsrFavoriteListMapper listMapper,
                           UsrFavoriteItemMapper itemMapper,
                           MktMarketMapper marketMapper,
                           JdbcTemplate jdbcTemplate,
                           PriceService priceService,
                           MktKlineMapper klineMapper) {
        this.listMapper = listMapper;
        this.itemMapper = itemMapper;
        this.marketMapper = marketMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.priceService = priceService;
        this.klineMapper = klineMapper;
    }

    public FavoriteListResponse list() {
        List<UsrFavoriteList> groups = listMapper.selectList(new QueryWrapper<UsrFavoriteList>()
                .orderByAsc("sort_no", "id"));
        Map<Long, Long> counts = itemCounts();
        List<FavoriteListResponse.Group> items = groups.stream()
                .map(row -> new FavoriteListResponse.Group(row.getId(), row.getName(), row.getSortNo(),
                        counts.getOrDefault(row.getId(), 0L), row.getCreatedAt(), row.getUpdatedAt()))
                .toList();
        return new FavoriteListResponse(items, groups.size());
    }

    @Transactional
    public FavoriteListResponse.Group create(FavoriteGroupRequest request) {
        validateGroup(request);
        ensureGroupLimit();
        UsrFavoriteList row = new UsrFavoriteList();
        row.setUserId(TenantContext.requireUserId());
        row.setName(request.name().trim());
        row.setSortNo(request.sortNo() == null ? 0 : request.sortNo());
        try {
            listMapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw duplicateName();
        }
        return toGroup(row, 0);
    }

    @Transactional
    public FavoriteListResponse.Group update(long id, FavoriteGroupRequest request) {
        validateGroup(request);
        UsrFavoriteList row = requireList(id);
        row.setName(request.name().trim());
        row.setSortNo(request.sortNo() == null ? row.getSortNo() : request.sortNo());
        row.setUpdatedAt(LocalDateTime.now());
        try {
            listMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            throw duplicateName();
        }
        Long count = itemMapper.selectCount(new QueryWrapper<UsrFavoriteItem>().eq("list_id", id));
        return toGroup(row, count == null ? 0 : count);
    }

    @Transactional
    public void delete(long id) {
        UsrFavoriteList row = requireList(id);
        itemMapper.delete(new QueryWrapper<UsrFavoriteItem>().eq("list_id", id));
        listMapper.deleteById(row.getId());
    }

    public FavoriteDetailResponse detail(long id, int pageNo, int pageSize) {
        UsrFavoriteList group = requireList(id);
        Long total = itemMapper.selectCount(new QueryWrapper<UsrFavoriteItem>().eq("list_id", id));
        List<UsrFavoriteItem> rows = itemMapper.selectList(new QueryWrapper<UsrFavoriteItem>()
                .eq("list_id", id)
                .orderByAsc("sort_no", "id")
                .last("LIMIT " + pageSize + " OFFSET " + (pageNo - 1) * pageSize));
        Map<String, AssetRef> assets = assets(rows);
        Map<String, InstrumentRef> instruments = instruments(rows);
        List<FavoriteDetailResponse.Item> items = rows.stream()
                .map(row -> resolve(row, assets, instruments))
                .toList();
        return new FavoriteDetailResponse(group.getId(), group.getName(), group.getSortNo(),
                items, total == null ? 0 : total, pageNo, pageSize);
    }

    @Transactional
    public FavoriteItemsRequest.AddResult addItems(long id, FavoriteItemsRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw invalid("items 不能为空");
        }
        if (request.items().size() > ITEM_BATCH_LIMIT) {
            throw invalid("单次最多添加 " + ITEM_BATCH_LIMIT + " 个成员");
        }
        requireList(id);
        Set<String> unique = new HashSet<>();
        int added = 0;
        int skipped = 0;
        for (FavoriteItemsRequest.Member member : request.items()) {
            String market = normalized(member.marketCode());
            String symbol = normalized(member.symbol());
            validateMarket(market);
            if (symbol.length() > 32) {
                throw invalid("symbol 最长 32 个字符");
            }
            String key = market + "|" + symbol;
            if (!unique.add(key)) {
                skipped++;
                continue;
            }
            Long exists = itemMapper.selectCount(new QueryWrapper<UsrFavoriteItem>()
                    .eq("list_id", id).eq("market_code", market).eq("symbol", symbol));
            if (exists != null && exists > 0) {
                skipped++;
                continue;
            }
            UsrFavoriteItem row = new UsrFavoriteItem();
            row.setListId(id);
            row.setUserId(TenantContext.requireUserId());
            row.setMarketCode(market);
            row.setSymbol(symbol);
            row.setSortNo(member.sortNo() == null ? 0 : member.sortNo());
            try {
                itemMapper.insert(row);
                added++;
            } catch (DuplicateKeyException e) {
                skipped++;
            }
        }
        return new FavoriteItemsRequest.AddResult(added, skipped);
    }

    @Transactional
    public void removeItem(long id, long itemId) {
        requireList(id);
        UsrFavoriteItem row = itemMapper.selectById(itemId);
        if (row == null || !row.getListId().equals(id)) {
            throw new BizException(BizCode.NOT_FOUND, "收藏成员不存在");
        }
        itemMapper.deleteById(itemId);
    }

    private void ensureGroupLimit() {
        Long count = listMapper.selectCount(new QueryWrapper<>());
        if (count != null && count >= GROUP_LIMIT) {
            throw new BizException(BizCode.PARAM_INVALID, "收藏分组数量已达上限",
                    Map.of("limit", GROUP_LIMIT));
        }
    }

    private void validateGroup(FavoriteGroupRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw invalid("name 必须为 1～32 个字符");
        }
        if (request.name().strip().length() > NAME_LIMIT) {
            throw invalid("name 必须为 1～32 个字符");
        }
        if (request.sortNo() != null && (request.sortNo() < 0 || request.sortNo() > 999999)) {
            throw invalid("sortNo 必须在 0～999999 之间");
        }
    }

    private UsrFavoriteList requireList(long id) {
        UsrFavoriteList row = listMapper.selectById(id);
        if (row == null) {
            throw new BizException(BizCode.NOT_FOUND, "收藏分组不存在");
        }
        return row;
    }

    private void validateMarket(String marketCode) {
        if (marketMapper.selectById(marketCode) == null) {
            throw invalid("marketCode 不存在: " + marketCode);
        }
    }

    private Map<Long, Long> itemCounts() {
        List<UsrFavoriteItem> rows = itemMapper.selectList(new QueryWrapper<UsrFavoriteItem>()
                .select("list_id"));
        Map<Long, Long> result = new HashMap<>();
        rows.forEach(row -> result.merge(row.getListId(), 1L, Long::sum));
        return result;
    }

    private Map<String, AssetRef> assets(List<UsrFavoriteItem> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<String> predicates = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        args.add(TenantContext.requireUserId());
        for (UsrFavoriteItem row : rows) {
            predicates.add("(market_code = ? AND symbol = ?)");
            args.add(row.getMarketCode());
            args.add(row.getSymbol());
        }
        Map<String, AssetRef> result = new HashMap<>();
        jdbcTemplate.query("""
                SELECT id, market_code, symbol, type, name, currency, class_code, quantity
                FROM ast_asset WHERE user_id = ? AND (%s)
                """.formatted(String.join(" OR ", predicates)), rs -> {
            AssetRef ref = new AssetRef(rs.getLong("id"), rs.getString("type"),
                    rs.getString("name"), rs.getString("currency"),
                    rs.getString("class_code"), rs.getBigDecimal("quantity"));
            result.put(rs.getString("market_code") + "|" + rs.getString("symbol"), ref);
        }, args.toArray());
        return result;
    }

    private Map<String, InstrumentRef> instruments(List<UsrFavoriteItem> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        List<String> predicates = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        for (UsrFavoriteItem row : rows) {
            predicates.add("(market_code = ? AND symbol = ?)");
            args.add(row.getMarketCode());
            args.add(row.getSymbol());
        }
        Map<String, InstrumentRef> result = new HashMap<>();
        jdbcTemplate.query("""
                SELECT market_code, symbol, asset_type, name, currency, unit, provider, state
                FROM mkt_instrument WHERE %s
                """.formatted(String.join(" OR ", predicates)), rs -> {
            InstrumentRef ref = new InstrumentRef(rs.getString("asset_type"), rs.getString("name"),
                    rs.getString("currency"), rs.getString("unit"), rs.getString("provider"),
                    rs.getString("state"));
            result.put(rs.getString("market_code") + "|" + rs.getString("symbol"), ref);
        }, args.toArray());
        return result;
    }

    private FavoriteDetailResponse.Item resolve(UsrFavoriteItem row,
                                                Map<String, AssetRef> assets,
                                                Map<String, InstrumentRef> instruments) {
        String key = row.getMarketCode() + "|" + row.getSymbol();
        AssetRef asset = assets.get(key);
        InstrumentRef instrument = instruments.get(key);
        String assetType = instrument != null ? instrument.assetType()
                : asset != null ? asset.type() : null;
        String name = instrument != null ? instrument.name()
                : asset != null ? asset.name() : row.getSymbol();
        String currency = instrument != null ? instrument.currency()
                : asset != null ? asset.currency() : null;
        String unit = instrument == null ? null : instrument.unit();
        String provider = instrument == null ? null : instrument.provider();
        String state = asset != null ? "IN_USE" : instrument == null ? null : instrument.state();
        boolean resolved = asset != null || instrument != null;
        String lastPrice = null;
        String prevClose = null;
        String prevCloseAt = null;
        String priceChangeRate = null;
        String quantity = null;
        if (asset != null) {
            BigDecimal latest = latestPriceValue(row, asset);
            if (latest != null) {
                lastPrice = latest.setScale(6, RoundingMode.HALF_UP).toPlainString();
            }
            quantity = asset.quantity() == null ? null
                    : asset.quantity().setScale(6, RoundingMode.HALF_UP).toPlainString();
            MktKline previousDay = previousDailyClose(row, asset);
            if (previousDay != null) {
                prevClose = previousDay.getClose().setScale(6, RoundingMode.HALF_UP).toPlainString();
                prevCloseAt = previousDay.getBucketStart().toString();
                if (latest != null && previousDay.getClose().signum() > 0) {
                    priceChangeRate = latest.subtract(previousDay.getClose())
                            .divide(previousDay.getClose(), 6, RoundingMode.HALF_UP)
                            .movePointRight(2)
                            .setScale(2, RoundingMode.HALF_UP)
                            .toPlainString();
                }
            }
        }
        return new FavoriteDetailResponse.Item(row.getId(), row.getMarketCode(), assetType,
                row.getSymbol(), asset == null ? null : asset.id(), name, unit, currency,
                provider, state, resolved, instrument == null, row.getSortNo(),
                lastPrice, prevClose, prevCloseAt, priceChangeRate, quantity);
    }

    /** 账本最新价：复用 PriceService 本地快照解析；缺价返回 null，不阻断列表。 */
    private BigDecimal latestPriceValue(UsrFavoriteItem row, AssetRef asset) {
        try {
            PriceService.ResolvedPrice price = priceService.resolve(row.getMarketCode(),
                    asset.classCode(), row.getSymbol(), asset.currency(), LocalDateTime.now(), false);
            return price.price();
        } catch (BizException missing) {
            return null;
        }
    }

    /**
     * 涨跌幅基准：取今天之前的最近已收盘 1D K 线 close，与目录页口径一致。
     * 股票节假日自动回溯上一交易日；缺失返回 null，前端显示 —。
     */
    private MktKline previousDailyClose(UsrFavoriteItem row, AssetRef asset) {
        LocalDateTime upper = LocalDate.now().atStartOfDay();
        return klineMapper.selectOne(new QueryWrapper<MktKline>()
                .eq("market_code", row.getMarketCode())
                .eq("symbol", row.getSymbol())
                .eq("interval_code", "1D")
                .eq("currency", asset.currency())
                .eq("closed", 1)
                .lt("bucket_start", upper)
                .orderByDesc("bucket_start")
                .last("LIMIT 1"));
    }

    private FavoriteListResponse.Group toGroup(UsrFavoriteList row, long count) {
        return new FavoriteListResponse.Group(row.getId(), row.getName(), row.getSortNo(),
                count, row.getCreatedAt(), row.getUpdatedAt());
    }

    private String normalized(String value) {
        if (value == null || value.isBlank()) {
            throw invalid("marketCode/symbol 不能为空");
        }
        return value.trim();
    }

    private BizException invalid(String message) {
        return new BizException(BizCode.PARAM_INVALID, message);
    }

    private BizException duplicateName() {
        return new BizException(BizCode.PARAM_INVALID, "收藏分组名已存在");
    }

    private record AssetRef(long id, String type, String name, String currency,
                            String classCode, BigDecimal quantity) {}
    private record InstrumentRef(String assetType, String name, String currency,
                                 String unit, String provider, String state) {}
}


