package org.chamber.app.valuation;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstCashAccountMapper;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstLedgerBaseline;
import org.chamber.dao.ledger.AstLedgerBaselineMapper;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.app.ledger.FinancialDayService;
import org.chamber.app.ledger.LedgerCalculationService;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;
import org.chamber.domain.shared.context.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.chamber.dao.valuation.ValValuationSnapshot;
import org.chamber.dao.valuation.ValValuationSnapshotMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;

/**
 * 077/078：整点估值与用户级 EOD。
 * 两个用户同一标的共用 PriceService 的全局快照；PAUSED/DISABLED 不参与本轮取价。
 */
@Service
public class HourlyValuationWorker {
    private static final Logger log = LoggerFactory.getLogger(HourlyValuationWorker.class);

    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstLedgerBaselineMapper baselineMapper;
    private final ValuationSnapshotService valuationService;
    private final ValValuationSnapshotMapper valuationMapper;
    private final FinancialDayService financialDayService;
    private final LedgerCalculationService calculator;
    private final ValuationTaskLock taskLock;
    private final ObjectMapper objectMapper;
    private final MktKlineMapper klineMapper;

    public HourlyValuationWorker(AstAssetMapper assetMapper,
                                 AstCashAccountMapper accountMapper,
                                 AstTradeMapper tradeMapper,
                                 AstCashFlowMapper cashFlowMapper,
                                 AstLedgerBaselineMapper baselineMapper,
                                 ValuationSnapshotService valuationService,
                                 ValValuationSnapshotMapper valuationMapper,
                                 FinancialDayService financialDayService,
                                 LedgerCalculationService calculator,
                                 ValuationTaskLock taskLock, ObjectMapper objectMapper,
                                 MktKlineMapper klineMapper) {
        this.assetMapper = assetMapper;
        this.accountMapper = accountMapper;
        this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper;
        this.baselineMapper = baselineMapper;
        this.valuationService = valuationService;
        this.valuationMapper = valuationMapper;
        this.financialDayService = financialDayService;
        this.calculator = calculator;
        this.taskLock = taskLock;
        this.objectMapper = objectMapper;
        this.klineMapper = klineMapper;
    }

    /*
     * 当前小时 HH:12 先发布进行中估值；下一小时 HH:12 用已收盘 K 线刷新同一点。
     * 这样服务重启错过 HH:12 后，启动补偿也能恢复当前小时数据，而不是等到下一小时才可见。
     */
    @Scheduled(cron = "${market.valuation.hourly-cron:0 12 * * * *}", zone = "Asia/Shanghai")
    @Transactional
    public void hourly() {
        LocalDateTime currentHour = LocalDateTime.now()
                .truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        boolean accepted = taskLock.tryRun(() -> {
            publish(currentHour, false);
            publish(currentHour.minusHours(1), false);
        });
        if (!accepted) {
            log.info("hourly valuation skipped: another valuation task holds the lock");
        }
    }

    @Scheduled(cron = "${market.valuation.eod-cron:0 */10 * * * *}", zone = "Asia/Shanghai")
    @Transactional
    public void publishDueEod() {
        boolean accepted = taskLock.tryRun(() -> publish(LocalDateTime.now(), true));
        if (!accepted) {
            log.info("EOD valuation skipped: another valuation task holds the lock");
        }
    }

    @Transactional
    public boolean publish(LocalDateTime at, boolean eodOnly) {
        List<Long> userIds = assetMapper.selectActiveUserIds().stream().distinct().toList();
        boolean allOk = true;
        for (Long userId : userIds) {
            TenantContext.set(userId);
            try {
                publishUser(userId, at, eodOnly);
            } catch (Exception failure) {
                allOk = false;
                log.warn("hourly valuation failed user={} reason={}", userId, failure.getMessage());
            } finally {
                TenantContext.clear();
            }
        }
        return allOk;
    }

    /** 098 历史重算入口：只复用已锁定行情/汇率，禁止实时 Provider 补数。 */
    @Transactional
    public boolean publishHistorical(LocalDateTime at) {
        List<Long> userIds = assetMapper.selectActiveUserIds().stream().distinct().toList();
        boolean allOk = true;
        for (Long userId : userIds) {
            TenantContext.set(userId);
            try {
                List<AstAsset> assets = assetMapper.selectList(new QueryWrapper<AstAsset>()
                        .eq("status", "ACTIVE").orderByAsc("id"));
                assets = assets.stream().filter(item -> !"DISABLED".equals(item.getFeedStatus())).toList();
                List<AstCashAccount> accounts = accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                        .orderByAsc("id"));
                if (assets.isEmpty() && accounts.isEmpty()) {
                    continue;
                }
                var events = events(userId);
                if (!hasTradingBar(assets, events, accounts, at.truncatedTo(java.time.temporal.ChronoUnit.HOURS))
                        && valuationMapper.selectCount(new QueryWrapper<ValValuationSnapshot>()
                        .eq("is_current", 1).eq("captured_at", at)) == 0) {
                    continue;
                }
                var state = replayUntil(events, accounts, at);
                publishHistoricalUser(userId, 0L, at, assets, accounts, events, state);
            } catch (Exception failure) {
                allOk = false;
                log.warn("historical valuation failed user={} at={} reason={}",
                        userId, at, failure.getMessage());
                throw failure;
            } finally {
                TenantContext.clear();
            }
        }
        return allOk;
    }

    /** 补录发布后重算现有时点，只在已有已收盘小时 K 线的交易时段新增整点。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = org.chamber.app.web.BizException.class)
    public void backfillUser(long userId, long batchId, LocalDateTime from, LocalDateTime to) {
        Long previousUserId = TenantContext.currentUserIdOrNull();
        TenantContext.set(userId);
        try {
            List<AstAsset> assets = assetMapper.selectList(new QueryWrapper<AstAsset>()
                    .eq("status", "ACTIVE").orderByAsc("id"));
            assets = assets.stream().filter(item -> !"DISABLED".equals(item.getFeedStatus())).toList();
            List<AstCashAccount> accounts = accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                    .orderByAsc("id"));
            if (assets.isEmpty() && accounts.isEmpty()) return;
            List<LedgerCalculationService.LedgerEvent> events = events(userId);
            java.util.SortedSet<LocalDateTime> times = new java.util.TreeSet<>();
            List<ValValuationSnapshot> existing = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                    .eq("is_current", 1).ge("captured_at", from.truncatedTo(java.time.temporal.ChronoUnit.HOURS))
                    .le("captured_at", to));
            existing.forEach(snapshot -> times.add(snapshot.getCapturedAt()));
            Set<LocalDateTime> valuedHours = existing.stream()
                    .map(ValValuationSnapshot::getCapturedAt)
                    .filter(at -> at.getMinute() == 0 && at.getSecond() == 0)
                    .map(at -> at.truncatedTo(java.time.temporal.ChronoUnit.HOURS))
                    .collect(Collectors.toSet());
            LocalDateTime hour = from.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            LocalDateTime lastClosedHour = to.truncatedTo(java.time.temporal.ChronoUnit.HOURS);
            while (hour.isBefore(lastClosedHour)) {
                if (!valuedHours.contains(hour) && hasTradingBar(assets, events, accounts, hour)) {
                    times.add(hour);
                }
                hour = hour.plusHours(1);
            }
            for (LocalDateTime at : times) {
                try {
                    publishHistoricalUser(userId, batchId, at, assets, accounts, events,
                            replayUntil(events, accounts, at));
                } catch (org.chamber.app.web.BizException missingQuote) {
                    if (missingQuote.bizCode() != org.chamber.app.web.BizCode.MARKET_DATA_INCOMPLETE) throw missingQuote;
                    log.info("historical valuation skipped user={} at={} reason={}", userId, at,
                            missingQuote.getMessage());
                }
            }
        } finally {
            if (previousUserId == null) TenantContext.clear();
            else TenantContext.set(previousUserId);
        }
    }

    private boolean hasTradingBar(List<AstAsset> assets,
                                  List<LedgerCalculationService.LedgerEvent> events,
                                  List<AstCashAccount> accounts, LocalDateTime hour) {
        return hasHourlyBar(assets, events, accounts, hour, true);
    }

    private boolean hasAnyHourlyBar(List<AstAsset> assets,
                                    List<LedgerCalculationService.LedgerEvent> events,
                                    List<AstCashAccount> accounts, LocalDateTime hour) {
        return hasHourlyBar(assets, events, accounts, hour, false);
    }

    private boolean hasHourlyBar(List<AstAsset> assets,
                                 List<LedgerCalculationService.LedgerEvent> events,
                                 List<AstCashAccount> accounts, LocalDateTime hour, boolean closedOnly) {
        var state = replayUntil(events, accounts, hour.plusHours(1).minusNanos(1));
        for (AstAsset asset : assets) {
            var position = state.assets().get(asset.getId());
            if (position == null || position.quantity.signum() <= 0) continue;
            QueryWrapper<MktKline> query = new QueryWrapper<MktKline>()
                    .eq("market_code", asset.getMarketCode()).eq("symbol", asset.getSymbol())
                    .eq("interval_code", "1H").eq("bucket_start", hour);
            if (closedOnly) query.eq("closed", 1);
            if (klineMapper.selectCount(query) > 0) {
                return true;
            }
        }
        return false;
    }

    private void publishHistoricalUser(long userId, long batchId, LocalDateTime at,
                                       List<AstAsset> assets, List<AstCashAccount> accounts,
                                       List<LedgerCalculationService.LedgerEvent> events,
                                       LedgerCalculationService.ReplayResult state) {
        List<AstAsset> historicalAssets = assetsAt(assets, state);
        if (historicalAssets.stream().filter(asset -> asset.getQuantity().signum() > 0)
                .anyMatch(asset -> !valuationService.canResolveStored(asset, at))) {
            log.debug("historical valuation skipped for missing stored price user={} at={}", userId, at);
            return;
        }
        int attempt = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("user_id", userId).eq("captured_at", at).eq("batch_id", batchId))
                .stream().map(ValValuationSnapshot::getAttemptNo).max(Integer::compareTo).orElse(-1) + 1;
        var bundle = valuationService.buildCandidate(userId, batchId, attempt, at,
                historicalAssets, accounts, events, state);
        valuationService.publishCandidate(bundle.valuation(), bundle.holdings());
    }

    private List<AstAsset> assetsAt(List<AstAsset> assets, LedgerCalculationService.ReplayResult state) {
        List<AstAsset> historicalAssets = new ArrayList<>();
        for (AstAsset asset : assets) {
            AstAsset copy = new AstAsset();
            copy.setId(asset.getId());
            copy.setMarketCode(asset.getMarketCode());
            copy.setClassCode(asset.getClassCode());
            copy.setSymbol(asset.getSymbol());
            copy.setCurrency(asset.getCurrency());
            copy.setFeedStatus(asset.getFeedStatus());
            var position = state.assets().get(asset.getId());
            copy.setQuantity(position == null ? BigDecimal.ZERO : position.quantity);
            copy.setAvgCost(position == null ? BigDecimal.ZERO : position.avgCost);
            copy.setCostBasis(position == null ? BigDecimal.ZERO : position.costBasis);
            historicalAssets.add(copy);
        }
        return historicalAssets;
    }

    private void publishUser(long userId, LocalDateTime requestedAt, boolean eodOnly) {
        List<AstAsset> assets = assetMapper.selectList(new QueryWrapper<AstAsset>()
                .eq("status", "ACTIVE").orderByAsc("id"));
        assets = assets.stream().filter(item -> !"DISABLED".equals(item.getFeedStatus())).toList();
        List<AstCashAccount> accounts = accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                .orderByAsc("id"));
        if (assets.isEmpty() && accounts.isEmpty()) {
            return;
        }
        LocalDateTime capturedAt = requestedAt;
        LocalDate eodBusinessDate = null;
        if (eodOnly) {
            // 040/049：与交易守卫同口径——候选业务日全部市场结算点的最大绝对时刻到了才定型。
            EodPlan plan = pendingEod(assets, requestedAt);
            if (plan == null) {
                return;
            }
            if (hasEod(assets, plan.businessDate())) {
                return;
            }
            capturedAt = plan.capturedAt();
            eodBusinessDate = plan.businessDate();
            // 截止点与整点重合时快照已存在，直接补标 EOD。
            if (valuationMapper.selectCount(new QueryWrapper<ValValuationSnapshot>()
                    .eq("is_current", 1).eq("captured_at", capturedAt)) > 0) {
                markEod(capturedAt, eodBusinessDate);
                return;
            }
        }
        boolean currentHourly = !eodOnly
                && (capturedAt.equals(LocalDateTime.now().truncatedTo(java.time.temporal.ChronoUnit.HOURS))
                || capturedAt.equals(LocalDateTime.now().minusHours(1)
                .truncatedTo(java.time.temporal.ChronoUnit.HOURS)));
        if (valuationMapper.selectCount(new QueryWrapper<ValValuationSnapshot>()
                .eq("captured_at", capturedAt)) > 0 && !currentHourly) {
            return;
        }
        var events = events(userId);
        if (!eodOnly && !hasAnyHourlyBar(assets, events, accounts,
                capturedAt.truncatedTo(java.time.temporal.ChronoUnit.HOURS))) return;
        var state = replayUntil(events, accounts, capturedAt);
        List<AstAsset> valuedAssets = assetsAt(assets, state);
        if (!eodOnly && valuedAssets.stream().noneMatch(item -> item.getQuantity().signum() > 0)) return;
        int attempt = valuationMapper.selectList(new QueryWrapper<ValValuationSnapshot>()
                .eq("user_id", userId).eq("captured_at", capturedAt).eq("batch_id", 0L))
                .stream().map(ValValuationSnapshot::getAttemptNo).max(Integer::compareTo).orElse(-1) + 1;
        var bundle = valuationService.buildCandidate(userId, 0L, attempt, capturedAt,
                valuedAssets, accounts, events, state);
        valuationService.publishCandidate(bundle.valuation(), bundle.holdings());
        if (eodOnly) {
            markEod(capturedAt, eodBusinessDate);
        }
    }

    /**
     * 040/049：与交易守卫 portfolioBoundary 同口径。
     * 候选业务日 = 各市场最近已结算边界中最大的业务日；
     * 组合截止点 = 该业务日所有市场结算边界的最大绝对时刻（跨时区按 Instant 比较）。
     * 未到截止点返回 null，当天不定型。
     */
    private EodPlan pendingEod(List<AstAsset> assets, LocalDateTime now) {
        java.time.Instant nowInstant = now.atZone(ZoneId.systemDefault()).toInstant();
        LocalDate candidate = null;
        for (AstAsset asset : assets) {
            var boundary = financialDayService.latestSettlement(
                    asset.getMarketCode(), asset.getClassCode(), now).orElse(null);
            if (boundary != null && (candidate == null || boundary.businessDate().isAfter(candidate))) {
                candidate = boundary.businessDate();
            }
        }
        if (candidate == null) {
            return null;
        }
        java.time.Instant cutoff = null;
        for (AstAsset asset : assets) {
            var boundary = financialDayService.settlementForBusinessDate(
                    asset.getMarketCode(), asset.getClassCode(), candidate).orElse(null);
            if (boundary != null) {
                java.time.Instant instant = boundary.instant();
                if (cutoff == null || instant.isAfter(cutoff)) {
                    cutoff = instant;
                }
            }
        }
        if (cutoff == null || cutoff.isAfter(nowInstant)) {
            return null;
        }
        return new EodPlan(LocalDateTime.ofInstant(cutoff, ZoneId.systemDefault()), candidate);
    }

    record EodPlan(LocalDateTime capturedAt, LocalDate businessDate) {
    }

    private boolean hasEod(List<AstAsset> assets, java.time.LocalDate businessDate) {
        return valuationMapper.selectCount(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).eq("is_eod", 1).eq("cur_eod_date", businessDate)) > 0;
    }

    private void markEod(LocalDateTime capturedAt, LocalDate businessDate) {
        ValValuationSnapshot latest = valuationMapper.selectOne(new QueryWrapper<ValValuationSnapshot>()
                .eq("is_current", 1).eq("captured_at", capturedAt)
                .orderByDesc("id").last("LIMIT 1"));
        if (latest != null) {
            latest.setIsEod(1);
            // 跨零点市场的快照可能已进入下一自然日，但 EOD 必须标记给待结算财务日。
            latest.setCurEodDate(businessDate);
            valuationMapper.updateById(latest);
        }
    }

    private List<LedgerCalculationService.LedgerEvent> events(long userId) {
        List<LedgerCalculationService.LedgerEvent> events = new ArrayList<>();
        for (AstCashAccount account : accountMapper.selectList(new QueryWrapper<AstCashAccount>().orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent(LedgerCalculationService.LedgerEvent.OPENING,
                    account.getId(), account.getOpenedAt(), "OPENING", null, account.getId(),
                    account.getOpeningBalance(), null, null, null, null, account.getId()));
        }
        List<AstTrade> trades = tradeMapper.selectList(new QueryWrapper<AstTrade>()
                .orderByAsc("traded_at").orderByAsc("id"));
        for (AstTrade row : trades) {
            events.add(new LedgerCalculationService.LedgerEvent(
                    LedgerCalculationService.LedgerEvent.TRADE, row.getId(), row.getTradedAt(), row.getSide(),
                    row.getAssetId(), row.getCashAccountId(), row.getQty(), row.getPrice(), row.getFee(),
                    row.getReverseOf(), row.getVoidedAt(), row.getId()));
        }
        List<AstCashFlow> flows = cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                .orderByAsc("occurred_at").orderByAsc("id"));
        for (AstCashFlow row : flows) {
            events.add(new LedgerCalculationService.LedgerEvent(
                    LedgerCalculationService.LedgerEvent.CASH_FLOW, row.getId(), row.getOccurredAt(),
                    row.getType(), null, row.getCashAccountId(), row.getAmount(), null, null,
                    row.getReverseOf(), row.getVoidedAt(), row.getId()));
        }
        // CASH 锚点保证校准后余额重放可比；POSITION 当前数量由 ast_asset 传入。
        Set<Long> reverted = baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "REVERT").isNotNull("revert_of_batch_id")).stream()
                .map(AstLedgerBaseline::getRevertOfBatchId).collect(Collectors.toSet());
        for (AstLedgerBaseline row : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "CALIBRATE").orderByAsc("baseline_at").orderByAsc("id"))) {
            if (reverted.contains(row.getBatchId())) continue;
            try {
                var after = objectMapper.readTree(row.getAfterJson());
                boolean cash = "CASH".equals(row.getSubjectType());
                events.add(new LedgerCalculationService.LedgerEvent(
                        cash ? LedgerCalculationService.LedgerEvent.CASH_ANCHOR
                                : LedgerCalculationService.LedgerEvent.POSITION_ANCHOR,
                        row.getId(), row.getBaselineAt(), "ANCHOR",
                        cash ? null : row.getSubjectId(), cash ? row.getSubjectId() : null,
                        cash ? null : new BigDecimal(after.path("qty").asText()),
                        new BigDecimal(after.path(cash ? "balance" : "avgCost").asText()),
                        null, null, null, 100 + row.getId()));
            } catch (Exception invalid) {
                throw new IllegalStateException("校准锚点数据无效: " + row.getId(), invalid);
            }
        }
        return events;
    }

    private LedgerCalculationService.ReplayResult replayUntil(List<LedgerCalculationService.LedgerEvent> events,
                                                              List<AstCashAccount> accounts,
                                                              LocalDateTime at) {
        Map<Long, BigDecimal> openings = new HashMap<>();
        Map<Long, LocalDateTime> opened = new HashMap<>();
        for (AstCashAccount account : accounts) {
            openings.put(account.getId(), account.getOpeningBalance());
            opened.put(account.getId(), account.getOpenedAt());
        }
        List<LedgerCalculationService.LedgerEvent> bounded = events.stream()
                .filter(event -> !event.occurredAt().isAfter(at)).toList();
        return calculator.replay(bounded, openings, opened, Map.of());
    }
}







