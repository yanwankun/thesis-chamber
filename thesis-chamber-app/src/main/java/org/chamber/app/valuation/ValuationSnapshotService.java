package org.chamber.app.valuation;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.app.fx.FxRateService;
import org.chamber.app.ledger.FinancialDayService;
import org.chamber.app.ledger.LedgerCalculationService;
import org.chamber.app.market.PriceService;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.app.web.BizException;
import org.chamber.app.web.BizCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.valuation.ValHoldingSnapshot;
import org.chamber.dao.valuation.ValHoldingSnapshotMapper;
import org.chamber.dao.valuation.ValReconciliationLog;
import org.chamber.dao.valuation.ValReconciliationLogMapper;
import org.chamber.dao.valuation.ValValuationSnapshot;
import org.chamber.dao.valuation.ValValuationSnapshotMapper;

/**
 * 042～044：生成版本化估值，并用资产法与明细归因法分别校验。
 * 缺价抛出 4025；无可比基期时 SKIP；两条路径差额留痕，绝不摊派。
 */
@Service
public class ValuationSnapshotService {
    private static final BigDecimal TOLERANCE = new BigDecimal("0.000000000001");

    private final ValValuationSnapshotMapper valuationMapper;
    private final ValHoldingSnapshotMapper holdingMapper;
    private final ValReconciliationLogMapper reconciliationMapper;
    private final PriceService priceService;
    private final FxRateService fxRateService;
    private final FinancialDayService financialDayService;
    private final TradingSessionRegistry sessionRegistry;
    private final ObjectMapper objectMapper;

    public ValuationSnapshotService(ValValuationSnapshotMapper valuationMapper,
                                    ValHoldingSnapshotMapper holdingMapper,
                                    ValReconciliationLogMapper reconciliationMapper,
                                    PriceService priceService,
                                    FxRateService fxRateService,
                                    FinancialDayService financialDayService,
                                    TradingSessionRegistry sessionRegistry,
                                    ObjectMapper objectMapper) {
        this.valuationMapper = valuationMapper;
        this.holdingMapper = holdingMapper;
        this.reconciliationMapper = reconciliationMapper;
        this.priceService = priceService;
        this.fxRateService = fxRateService;
        this.financialDayService = financialDayService;
        this.sessionRegistry = sessionRegistry;
        this.objectMapper = objectMapper;
    }

    public record SnapshotBundle(ValValuationSnapshot valuation, List<ValHoldingSnapshot> holdings,
                                 Map<String, BigDecimal> fxCny, BigDecimal beginAssetCny,
                                 BigDecimal endAssetCny, BigDecimal pathA, BigDecimal pathB) {}

    @Transactional
    public SnapshotBundle buildAndPublish(long userId,
                                          long batchId,
                                          LocalDateTime capturedAt,
                                          List<AstAsset> assets,
                                          List<AstCashAccount> accounts,
                                          List<LedgerCalculationService.LedgerEvent> events,
                                          LedgerCalculationService.ReplayResult state) {
        ValuationSnapshotService.SnapshotBundle bundle = build(userId, batchId, 0, capturedAt, true,
                assets, accounts, events, state);
        deactivateCurrent(userId, capturedAt);
        bundle.valuation().setIsCurrent(1);
        bundle.valuation().setCurKey(capturedAt);
        valuationMapper.updateById(bundle.valuation());
        for (ValHoldingSnapshot holding : bundle.holdings()) {
            holding.setIsCurrent(1);
            holding.setCurKey(capturedAt);
            holdingMapper.updateById(holding);
        }
        return bundle;
    }

    @Transactional(noRollbackFor = BizException.class)
    public SnapshotBundle buildCandidate(long userId,
                                         long batchId,
                                         int attemptNo,
                                         LocalDateTime capturedAt,
                                         List<AstAsset> assets,
                                         List<AstCashAccount> accounts,
                                         List<LedgerCalculationService.LedgerEvent> events,
                                         LedgerCalculationService.ReplayResult state) {
        return build(userId, batchId, attemptNo, capturedAt, false, assets, accounts, events, state);
    }

    /** 历史重算只用已存报价或对应小时 K 线，并遵守报价沿用窗口。 */
    public PriceService.ResolvedPrice resolveStored(AstAsset asset, LocalDateTime at) {
        // 旧快照在该时点曾有有效报价，修订账本时优先复用同一价格输入。
        ValHoldingSnapshot previous = asset.getId() == null ? null : holdingMapper.selectOne(new QueryWrapper<ValHoldingSnapshot>()
                    .eq("asset_id", asset.getId()).eq("captured_at", at).eq("is_current", 1)
                    .orderByDesc("id").last("LIMIT 1"));
        if (previous != null && previous.getPrice() != null) {
            return new PriceService.ResolvedPrice(asset.getMarketCode(), asset.getSymbol(),
                    previous.getPrice(), at, Integer.valueOf(1).equals(previous.getStale()), true);
        }
        return priceService.resolve(asset.getMarketCode(), asset.getClassCode(), asset.getSymbol(),
                asset.getCurrency(), at, false);
    }

    public boolean canResolveStored(AstAsset asset, LocalDateTime at) {
        if (asset.getId() != null && holdingMapper.selectCount(new QueryWrapper<ValHoldingSnapshot>()
                .eq("asset_id", asset.getId()).eq("captured_at", at).eq("is_current", 1)) > 0) return true;
        return priceService.hasStoredPrice(asset.getMarketCode(), asset.getSymbol(), asset.getCurrency(), at);
    }

    public SnapshotBundle build(long userId,
                                long batchId,
                                int attemptNo,
                                LocalDateTime capturedAt,
                                boolean publishable,
                                List<AstAsset> assets,
                                List<AstCashAccount> accounts,
                                List<LedgerCalculationService.LedgerEvent> events,
                                LedgerCalculationService.ReplayResult state) {
        long started = System.currentTimeMillis();
        List<AstAsset> included = assets.stream().filter(item -> !"DISABLED".equals(item.getFeedStatus())).toList();

        Map<String, BigDecimal> fx = new LinkedHashMap<>();
        fx.put("CNY", BigDecimal.ONE);
        List<PriceService.MissingQuote> missing = new ArrayList<>();
        Map<Long, PriceService.ResolvedPrice> prices = new HashMap<>();
        List<ValHoldingSnapshot> holdings = new ArrayList<>();

        for (AstAsset asset : included) {
            String currency = asset.getCurrency().toUpperCase();
            if (!fx.containsKey(currency)) {
                var resolved = fxRateService.resolve(currency, LocalDate.from(capturedAt));
                fx.put(currency, resolved.rate());
            }
            if (asset.getQuantity().signum() > 0) {
                try {
                    boolean paused = "PAUSED".equals(asset.getFeedStatus());
                    // 门控：休市不触发 Provider 拉新报价，只沿用最后有效价（避免写入休市新快照）；
                    // PAUSED 标的放行沿用窗口限制，仍用最后有效价。
                    boolean marketOpen = sessionRegistry.resolve(asset.getMarketCode(), asset.getClassCode(), capturedAt).open();
                    boolean allowFetch = publishable && marketOpen && !paused;
                    PriceService.ResolvedPrice price = publishable
                            ? priceService.resolve(asset.getMarketCode(), asset.getClassCode(), asset.getSymbol(),
                                    asset.getCurrency(), capturedAt, allowFetch, paused)
                            : resolveStored(asset, capturedAt);
                    prices.put(asset.getId(), price);
                } catch (BizException error) {
                    missing.add(new PriceService.MissingQuote(asset.getMarketCode(), asset.getSymbol(), error.getMessage()));
                    continue;
                }
            }
            PriceService.ResolvedPrice price = prices.get(asset.getId());
            ValHoldingSnapshot holding = new ValHoldingSnapshot();
            holding.setCapturedAt(capturedAt);
            holding.setUserId(userId);
            holding.setAssetId(asset.getId());
            holding.setBatchId(batchId);
            holding.setAttemptNo(attemptNo);
            holding.setIsCurrent(0);
            holding.setSymbol(asset.getSymbol());
            holding.setQuantity(asset.getQuantity());
            holding.setAvgCost(asset.getAvgCost());
            holding.setCostBasis(asset.getCostBasis());
            if (price != null) {
                holding.setPrice(price.price());
                holding.setPriceCurrency(asset.getCurrency());
                holding.setFxRate(fx.get(asset.getCurrency().toUpperCase()));
                BigDecimal marketValue = asset.getQuantity().multiply(price.price()).multiply(holding.getFxRate());
                BigDecimal floating = asset.getQuantity().multiply(price.price())
                        .subtract(asset.getCostBasis()).multiply(holding.getFxRate());
                holding.setMarketValue(scale(marketValue));
                holding.setFloatingPnl(scale(floating));
                holding.setStale(price.stale() ? 1 : 0);
                holdings.add(holding);
            }
        }

        if (!missing.isEmpty()) {
            try {
                throw new BizException(BizCode.MARKET_DATA_INCOMPLETE, "估值行情不完整", Map.of("missing", missing));
            } catch (BizException e) {
                throw e;
            }
        }

        for (AstCashAccount account : accounts) {
            String currency = account.getCurrency().toUpperCase();
            if (!fx.containsKey(currency)) {
                var resolved = fxRateService.resolve(currency, LocalDate.from(capturedAt));
                fx.put(currency, resolved.rate());
            }
        }

        FinancialDayService.FinancialBoundary boundary = included.stream()
                .map(asset -> financialDayService.settlementAtOrAfter(asset.getMarketCode(), asset.getClassCode(),
                        capturedAt).orElse(null))
                .filter(item -> item != null)
                .min(java.util.Comparator.comparing(FinancialDayService.FinancialBoundary::capturedAt))
                .orElseGet(() -> new FinancialDayService.FinancialBoundary(
                        capturedAt.toLocalDate().plusDays(1).atStartOfDay(),
                        capturedAt.toLocalDate(), TradingSessionRegistry.Source.ASSET_CLASS_FALLBACK, "Asia/Shanghai"));

        ValValuationSnapshot valuation = new ValValuationSnapshot();
        valuation.setUserId(userId);
        valuation.setCapturedAt(capturedAt);
        valuation.setBusinessDate(boundary.businessDate());
        valuation.setBatchId(batchId);
        valuation.setAttemptNo(attemptNo);
        valuation.setIsCurrent(0);
        valuation.setIsEod(0);
        valuation.setCostMs((int) Math.max(0, System.currentTimeMillis() - started));
        valuation.setExpectedCount(included.size());
        valuation.setValuedCount((int) holdings.stream().filter(item -> item.getPrice() != null).count());
        valuation.setFxRatesCny(writeJson(fx));
        valuation.setNetCashFlow(cashFlowBetween(events, assets, accounts, List.<ValHoldingSnapshot>of(), holdings,
                    boundary.businessDate().atStartOfDay(), capturedAt, fx));
        valuation.setReconcileStatus("SKIP");

        ValValuationSnapshot previous = valuationMapper.selectOne(new QueryWrapper<ValValuationSnapshot>()
                .eq("user_id", userId).eq("is_current", 1).lt("captured_at", capturedAt)
                .orderByDesc("captured_at").last("LIMIT 1"));
        if (previous == null) {
            valuation.setReconcileStatus("SKIP");
        } else {
            List<ValHoldingSnapshot> previousHoldings = holdingMapper.selectList(new QueryWrapper<ValHoldingSnapshot>()
                    .eq("user_id", userId).eq("is_current", 1).eq("captured_at", previous.getCapturedAt()));
            LedgerCalculationService.ReplayResult previousState = replayUntil(events, accounts, previous.getCapturedAt());
            // 045：后补事件（traded_at 早于既有快照）会让「存量持仓 + 最新重放」错位——
            // 现金按最新重放已扣减、持仓却没有对应行，begin 被低估、dailyPnl 虚增。
            // 因此 begin 按重放状态同源计算：持仓按 stored 价估值，取不到历史价时回退存量口径。
            List<ValHoldingSnapshot> consistentBegin = replayConsistentBeginHoldings(assets, previousHoldings,
                    previousState, previous.getCapturedAt(), fx);
            BigDecimal beginAsset = totalAssetCny(consistentBegin, previousState, accounts, fx);
            BigDecimal endAsset = totalAssetCny(holdings, state, accounts, fx);
            var flows = externalFlowsBetween(events, assets, accounts, consistentBegin, holdings,
                    previous.getCapturedAt(), capturedAt, fx);
            BigDecimal pathA = endAsset.subtract(beginAsset).subtract(flows.externalNetCny());
            BigDecimal pathB = attribution(events, accounts, previous.getCapturedAt(), capturedAt,
                    consistentBegin, holdings, previousState, state, beginAsset, endAsset, flows, fx);
            valuation.setDailyPnl(pathA);
            valuation.setDailyPnlRate(beginAsset.signum() == 0 ? null
                    : pathA.divide(beginAsset, new MathContext(36, RoundingMode.HALF_UP)).setScale(6, RoundingMode.HALF_UP));
            BigDecimal diff = pathA.subtract(pathB);
            valuation.setReconcileStatus(diff.abs().compareTo(TOLERANCE) <= 0 ? "PASS" : "FAIL");
            ValReconciliationLog log = new ValReconciliationLog();
            log.setUserId(userId);
            log.setValuationId(0L);
            log.setPathADaily(pathA);
            log.setPathBDaily(pathB);
            log.setDiff(diff);
            log.setAlerted(diff.abs().compareTo(TOLERANCE) <= 0 ? 0 : 1);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("beginAssetCny", beginAsset);
            detail.put("endAssetCny", endAsset);
            detail.put("externalNetCny", flows.externalNetCny());
            detail.put("beginCapturedAt", previous.getCapturedAt());
            detail.put("endCapturedAt", capturedAt);
            log.setDetail(writeJson(detail));
            reconciliationMapper.insert(log);
            valuation.setCorrectionOf(previous.getId());
        }

        valuationMapper.insert(valuation);
        for (ValHoldingSnapshot holding : holdings) {
            holding.setUserId(userId);
            holdingMapper.insert(holding);
        }
        if (valuation.getId() != null) {
            reconciliationMapper.selectList(new QueryWrapper<ValReconciliationLog>()
                            .eq("user_id", userId).eq("valuation_id", 0L)).stream()
                    .filter(item -> item.getId() != null)
                    .reduce((first, second) -> second)
                    .ifPresent(item -> {
                        item.setValuationId(valuation.getId());
                        reconciliationMapper.updateById(item);
                    });
        }
        return new SnapshotBundle(valuation, holdings, fx,
                previous == null ? BigDecimal.ZERO : nullSafe(previous.getDailyPnl()),
                valuation.getDailyPnl() == null ? BigDecimal.ZERO : valuation.getDailyPnl(),
                valuation.getDailyPnl() == null ? BigDecimal.ZERO : valuation.getDailyPnl(), BigDecimal.ZERO);
    }

    @Transactional
    public void publishCandidate(ValValuationSnapshot valuation, List<ValHoldingSnapshot> holdings) {
        ValValuationSnapshot previous = valuationMapper.selectOne(new QueryWrapper<ValValuationSnapshot>()
                .eq("user_id", valuation.getUserId()).eq("is_current", 1)
                .eq("captured_at", valuation.getCapturedAt()).last("LIMIT 1"));
        deactivateCurrent(valuation.getUserId(), valuation.getCapturedAt());
        valuation.setIsCurrent(1);
        valuation.setCurKey(valuation.getCapturedAt());
        if (previous != null && Integer.valueOf(1).equals(previous.getIsEod())) {
            valuation.setIsEod(1);
            valuation.setCurEodDate(previous.getCurEodDate());
        }
        valuationMapper.updateById(valuation);
        holdings.forEach(item -> {
            item.setIsCurrent(1);
            item.setCurKey(valuation.getCapturedAt());
            holdingMapper.updateById(item);
        });
    }

    private void deactivateCurrent(long userId, LocalDateTime capturedAt) {
        ValValuationSnapshot active = valuationMapper.selectOne(new QueryWrapper<ValValuationSnapshot>()
                .eq("user_id", userId).eq("is_current", 1).eq("captured_at", capturedAt).last("LIMIT 1"));
        if (active != null) {
            valuationMapper.update(null, new UpdateWrapper<ValValuationSnapshot>()
                    .eq("id", active.getId()).eq("user_id", userId)
                    .set("is_current", 0).set("cur_key", null).set("cur_eod_date", null));
            }
        List<ValHoldingSnapshot> oldHoldings = holdingMapper.selectList(new QueryWrapper<ValHoldingSnapshot>()
                .eq("user_id", userId).eq("is_current", 1).eq("captured_at", capturedAt));
        for (ValHoldingSnapshot holding : oldHoldings) {
            holdingMapper.update(null, new UpdateWrapper<ValHoldingSnapshot>()
                    .eq("id", holding.getId()).eq("user_id", userId)
                    .set("is_current", 0).set("cur_key", null));
        }
    }

    private LedgerCalculationService.ReplayResult replayUntil(List<LedgerCalculationService.LedgerEvent> events,
                                                              List<AstCashAccount> accounts,
                                                              LocalDateTime at) {
        Map<Long, BigDecimal> openings = new HashMap<>();
        Map<Long, LocalDateTime> opened = new HashMap<>();
        accounts.forEach(item -> {
            openings.put(item.getId(), item.getOpeningBalance());
            opened.put(item.getId(), item.getOpenedAt());
        });
        List<LedgerCalculationService.LedgerEvent> bounded = events.stream()
                .filter(item -> !item.occurredAt().isAfter(at)).toList();
        return new LedgerCalculationService().replay(bounded, openings, opened, Map.of());
    }

    /**
     * begin 资产按重放状态同源计算：持仓取 previous 时点的重放仓位并用 stored 价估值，
     * 现金直接取重放余额。这样后补事件不会造成「现金已扣、持仓未加」的口径错位。
     * 任一标的历史价缺失时回退「存量持仓 + 重放现金」旧口径，不阻塞估值发布。
     */
    /**
     * begin 持仓按重放状态同源构建：previous 时点的重放仓位 + stored 价估值。
     * 后补事件（traded_at 早于既有快照）不再造成「现金已扣、持仓未加」的口径错位；
     * 任一标的历史价缺失时回退存量持仓口径，不阻塞估值发布。
     */
    private List<ValHoldingSnapshot> replayConsistentBeginHoldings(List<AstAsset> assets,
                                                                   List<ValHoldingSnapshot> storedHoldings,
                                                                   LedgerCalculationService.ReplayResult previousState,
                                                                   LocalDateTime capturedAt,
                                                                   Map<String, BigDecimal> fx) {
        try {
            Map<Long, AstAsset> assetById = new HashMap<>();
            for (AstAsset asset : assets) {
                if (asset.getId() != null) assetById.put(asset.getId(), asset);
            }
            List<ValHoldingSnapshot> result = new ArrayList<>();
            for (var entry : previousState.assets().entrySet()) {
                AstAsset asset = assetById.get(entry.getKey());
                BigDecimal qty = entry.getValue() == null ? BigDecimal.ZERO : entry.getValue().quantity;
                if (asset == null || qty.signum() == 0) continue;
                BigDecimal rate = fx.getOrDefault(asset.getCurrency().toUpperCase(), BigDecimal.ONE);
                BigDecimal price;
                try {
                    PriceService.ResolvedPrice resolved = resolveStored(asset, capturedAt);
                    price = resolved.price();
                } catch (BizException | java.util.NoSuchElementException missingPrice) {
                    // 新登记的期初基线可能没有历史价；用基线成本作期初值，避免把初始转入误算成收益。
                    price = entry.getValue().avgCost;
                }
                if (price == null || price.signum() < 0) price = entry.getValue().avgCost;
                ValHoldingSnapshot row = new ValHoldingSnapshot();
                row.setAssetId(entry.getKey());
                row.setQuantity(qty);
                row.setPrice(price);
                row.setPriceCurrency(asset.getCurrency());
                row.setFxRate(rate);
                row.setMarketValue(scale(qty.multiply(price).multiply(rate)));
                result.add(row);
            }
            return result;
        } catch (Exception broken) {
            return storedHoldings;
        }
    }

    private BigDecimal totalAssetCny(List<ValHoldingSnapshot> holdings,
                                     LedgerCalculationService.ReplayResult state,
                                     List<AstCashAccount> accounts,
                                     Map<String, BigDecimal> fx) {
        BigDecimal total = holdings.stream()
                .map(item -> nullSafe(item.getMarketValue()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        for (AstCashAccount account : accounts) {
            var position = state.cash().get(account.getId());
            BigDecimal balance = position == null ? BigDecimal.ZERO : position.balance;
            total = total.add(balance.multiply(fx.getOrDefault(account.getCurrency().toUpperCase(), BigDecimal.ONE)));
        }
        return scale(total);
    }

    private record Flows(BigDecimal externalNetCny, Map<Long, BigDecimal> externalByAccount,
                         Map<Long, BigDecimal> tradeNetByAccount,
                         Map<Long, BigDecimal> anchorByAsset) {}

    private Flows externalFlowsBetween(List<LedgerCalculationService.LedgerEvent> events,
                                       List<AstAsset> assets,
                                       List<AstCashAccount> accounts,
                                       List<ValHoldingSnapshot> beginHoldings,
                                       List<ValHoldingSnapshot> endHoldings,
                                       LocalDateTime from,
                                       LocalDateTime to,
                                       Map<String, BigDecimal> fx) {
        Map<Long, BigDecimal> external = new HashMap<>();
        Map<Long, BigDecimal> anchorByAsset = new HashMap<>();
        Map<Long, ValHoldingSnapshot> beginByAsset = new HashMap<>();
        Map<Long, ValHoldingSnapshot> endByAsset = new HashMap<>();
        beginHoldings.forEach(item -> beginByAsset.put(item.getAssetId(), item));
        endHoldings.forEach(item -> endByAsset.put(item.getAssetId(), item));
        Map<Long, BigDecimal> trade = new HashMap<>();
        Map<Long, AstAsset> assetById = assets.stream()
                .filter(item -> item.getId() != null)
                .collect(java.util.stream.Collectors.toMap(AstAsset::getId, item -> item));
        accounts.forEach(item -> {
            external.put(item.getId(), BigDecimal.ZERO);
            trade.put(item.getId(), BigDecimal.ZERO);
        });
        BigDecimal anchorContributions = BigDecimal.ZERO;
        for (var event : events) {
            if (event.occurredAt().isBefore(from) || event.occurredAt().isAfter(to)
                    || event.voidedAt() != null || event.reverseOf() != null) {
                continue;
            }
            // 开户注资和期初持仓基线是外部转入/账本基线，不得作为市场收益。
            if (LedgerCalculationService.LedgerEvent.OPENING.equals(event.source())) {
                var account = accounts.stream()
                        .filter(item -> item.getId().equals(event.cashAccountId())).findFirst();
                if (account.isPresent()) {
                    BigDecimal rate = fx.getOrDefault(account.get().getCurrency().toUpperCase(), BigDecimal.ONE);
                    external.merge(event.cashAccountId(), nullSafe(event.quantity()).multiply(rate), BigDecimal::add);
                }
                continue;
            }
            if (LedgerCalculationService.LedgerEvent.POSITION_ANCHOR.equals(event.source())) {
                AstAsset asset = assetById.get(event.assetId());
                if (asset != null && event.quantity() != null && event.price() != null) {
                    BigDecimal rate = fx.getOrDefault(asset.getCurrency().toUpperCase(), BigDecimal.ONE);
                    ValHoldingSnapshot begin = beginByAsset.get(event.assetId());
                    ValHoldingSnapshot end = endByAsset.get(event.assetId());
                    BigDecimal beginValue = begin == null ? BigDecimal.ZERO : nullSafe(begin.getMarketValue());
                    BigDecimal endValue = end == null ? BigDecimal.ZERO : nullSafe(end.getMarketValue());
                    BigDecimal contribution = endValue.subtract(beginValue);
                    anchorByAsset.merge(event.assetId(), contribution, BigDecimal::add);
                    anchorContributions = anchorContributions.add(contribution);
                }
                continue;
            }
            // 期初 OPEN 是普通持仓流水，但代表外部转入成本：不产生现金结算，也不算市场收益。
            if (LedgerCalculationService.LedgerEvent.TRADE.equals(event.source())
                    && "OPEN".equals(event.action())) {
                AstAsset asset = assetById.get(event.assetId());
                if (asset != null && event.quantity() != null && event.price() != null) {
                    BigDecimal rate = fx.getOrDefault(asset.getCurrency().toUpperCase(), BigDecimal.ONE);
                    BigDecimal contribution = event.quantity().multiply(event.price())
                            .add(nullSafe(event.fee())).multiply(rate);
                    anchorByAsset.merge(event.assetId(), contribution, BigDecimal::add);
                    anchorContributions = anchorContributions.add(contribution);
                }
                continue;
            }
            var account = accounts.stream().filter(item -> item.getId().equals(event.cashAccountId())).findFirst();
            if (account.isEmpty()) {
                continue;
            }
            String currency = account.get().getCurrency().toUpperCase();
            BigDecimal rate = fx.getOrDefault(currency, BigDecimal.ONE);
            if (LedgerCalculationService.LedgerEvent.CASH_FLOW.equals(event.source())) {
                BigDecimal signed = "DEPOSIT".equals(event.action()) ? event.quantity() : event.quantity().negate();
                external.merge(event.cashAccountId(), signed.multiply(rate), BigDecimal::add);
            } else if (LedgerCalculationService.LedgerEvent.TRADE.equals(event.source())) {
                BigDecimal amount = event.quantity().multiply(event.price());
                BigDecimal signed = "BUY".equals(event.action())
                        ? amount.add(event.fee()).negate()
                        : amount.subtract(event.fee());
                trade.merge(event.cashAccountId(), signed.multiply(rate), BigDecimal::add);
            }
        }
        BigDecimal net = external.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).add(anchorContributions);
        return new Flows(scale(net), external, trade, anchorByAsset);
    }

    private BigDecimal cashFlowBetween(List<LedgerCalculationService.LedgerEvent> events,
                                       List<AstAsset> assets,
                                       List<AstCashAccount> accounts,
                                       List<ValHoldingSnapshot> beginHoldings,
                                       List<ValHoldingSnapshot> endHoldings,
                                       LocalDateTime from,
                                       LocalDateTime to,
                                       Map<String, BigDecimal> fx) {
        return externalFlowsBetween(events, assets, accounts, List.of(), List.of(), from, to, fx).externalNetCny();
    }

    private BigDecimal attribution(List<LedgerCalculationService.LedgerEvent> events,
                                   List<AstCashAccount> accounts,
                                   LocalDateTime from,
                                   LocalDateTime to,
                                   List<ValHoldingSnapshot> beginHoldings,
                                   List<ValHoldingSnapshot> endHoldings,
                                   LedgerCalculationService.ReplayResult beginState,
                                   LedgerCalculationService.ReplayResult endState,
                                   BigDecimal beginAsset,
                                   BigDecimal endAsset,
                                   Flows flows, Map<String, BigDecimal> fx) {
        Map<Long, BigDecimal> beginMv = new HashMap<>();
        beginHoldings.forEach(item -> beginMv.merge(item.getAssetId(), nullSafe(item.getMarketValue()), BigDecimal::add));
        Map<Long, BigDecimal> endMv = new HashMap<>();
        endHoldings.forEach(item -> endMv.merge(item.getAssetId(), nullSafe(item.getMarketValue()), BigDecimal::add));

        Map<Long, BigDecimal> assetPnl = new HashMap<>();
        endMv.keySet().stream().distinct().forEach(assetId -> assetPnl.put(assetId, BigDecimal.ZERO));
        beginMv.keySet().stream().distinct().forEach(assetId -> assetPnl.put(assetId, BigDecimal.ZERO));
        assetPnl.replaceAll((assetId, old) -> nullSafe(endMv.get(assetId)).subtract(nullSafe(beginMv.get(assetId))));
        // 期初/校准锚点造成的市值变化是外部转入或账本重置，不计入区间收益。
        flows.anchorByAsset().forEach((assetId, contribution) ->
                assetPnl.merge(assetId, nullSafe(contribution).negate(), BigDecimal::add));

        // 持仓市值变化需要扣除买入投入、加回卖出回款；对应现金侧已剔除交易结算。
        for (var event : events) {
            if (!LedgerCalculationService.LedgerEvent.TRADE.equals(event.source())
                    || "OPEN".equals(event.action())
                    || event.occurredAt().isBefore(from) || event.occurredAt().isAfter(to)
                    || event.voidedAt() != null || event.reverseOf() != null) continue;
            AstCashAccount account = accounts.stream()
                    .filter(item -> item.getId().equals(event.cashAccountId())).findFirst().orElse(null);
            if (account == null) continue;
            BigDecimal amount = event.quantity().multiply(event.price());
            BigDecimal signed = "BUY".equals(event.action())
                    ? amount.add(event.fee()).negate() : amount.subtract(event.fee());
            BigDecimal rate = fx.getOrDefault(account.getCurrency().toUpperCase(), BigDecimal.ONE);
            assetPnl.merge(event.assetId(), signed.multiply(rate), BigDecimal::add);
        }

        BigDecimal total = BigDecimal.ZERO;
        for (BigDecimal value : assetPnl.values()) {
            total = total.add(value);
        }
        for (AstCashAccount account : accounts) {
            var begin = beginState.cash().get(account.getId());
            var end = endState.cash().get(account.getId());
            BigDecimal beginBalance = begin == null ? BigDecimal.ZERO : begin.balance;
            BigDecimal endBalance = end == null ? BigDecimal.ZERO : end.balance;
            BigDecimal rate = fx.getOrDefault(account.getCurrency().toUpperCase(), BigDecimal.ONE);
            BigDecimal cashPnl = endBalance.multiply(rate).subtract(beginBalance.multiply(rate))
                    .subtract(flows.externalByAccount().getOrDefault(account.getId(), BigDecimal.ZERO))
                    .subtract(flows.tradeNetByAccount().getOrDefault(account.getId(), BigDecimal.ZERO));
            total = total.add(cashPnl);
        }
        return scale(total);
    }

    private BigDecimal scale(BigDecimal value) {
        return value.setScale(18, RoundingMode.HALF_UP);
    }

    private BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

}





