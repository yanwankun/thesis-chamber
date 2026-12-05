package org.chamber.app.ledger;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstCashAccountMapper;
import org.chamber.app.fx.FxRateService;
import org.chamber.app.market.PriceService;
import org.chamber.app.market.TradingSessionRegistry;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.dao.valuation.ValValuationSnapshot;
import org.chamber.dao.valuation.ValValuationSnapshotMapper;
import org.chamber.app.valuation.ValuationSnapshotService;
import org.chamber.app.valuation.HourlyValuationWorker;
import org.chamber.app.valuation.ValuationTaskLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstLedgerBaseline;
import org.chamber.dao.ledger.AstLedgerBaselineMapper;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.dao.ledger.AstLedgerBatchMapper;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.dao.ledger.AstTradeRevision;
import org.chamber.dao.ledger.AstTradeRevisionMapper;
import org.chamber.dao.ledger.LedgerUserLockMapper;
import org.chamber.app.asset.CashAccountService;

/**
 * 045～049：统一预检、幂等批次和用户级发布锁。
 * 051～060：扩展更正（AMEND_*）、批量（BATCH）、撤销落库、锚点冻结与补录窗口。
 * 预检失败不建批次；发布事务内复核版本，流水、末态、对账、快照和版本一次提交。
 */
@Service
public class LedgerPublishService {
    private static final Logger log = LoggerFactory.getLogger(LedgerPublishService.class);
    public static final int BATCH_MAX_ENTRIES = 200;
    public static final int AMEND_WINDOW_DAYS = 30;

    public record TradeCommand(Long assetId, Long cashAccountId, String side, BigDecimal qty,
                               BigDecimal price, BigDecimal fee, LocalDateTime tradedAt, String remark) {}
    public record CashFlowCommand(Long cashAccountId, String type, BigDecimal amount,
                                  LocalDateTime occurredAt, String remark) {}
    /** 057：交易更正白名单 tradedAt/qty/price/fee/remark；方向、标的与结算账户不可改。 */
    public record AmendTradeCommand(Long targetId, String ifMatch, String reason,
                                    LocalDateTime tradedAt, BigDecimal qty, BigDecimal price,
                                    BigDecimal fee, String remark) {}
    /** 058：出入金更正白名单 occurredAt/amount/remark；账户与方向不可改。 */
    public record AmendCashFlowCommand(Long targetId, String ifMatch, String reason,
                                       LocalDateTime occurredAt, BigDecimal amount, String remark) {}
    /** 056：批量补录条目；TRADE 用 side/qty/price/fee/tradedAt，CASH_FLOW 用 flowType/amount/occurredAt。 */
    public record BatchEntry(String type, Long assetId, Long cashAccountId, String side,
                             BigDecimal qty, BigDecimal price, BigDecimal fee, LocalDateTime tradedAt,
                             String flowType, BigDecimal amount, LocalDateTime occurredAt, String remark) {}
    public record LedgerWriteRequest(String operation, String idempotencyKey,
                                     TradeCommand trade, CashFlowCommand cashFlow,
                                     AmendTradeCommand amendTrade, AmendCashFlowCommand amendCashFlow,
                                     List<BatchEntry> entries,
                                     Long targetId, String reason, String ifMatch) {}
    public record Conflict(String source, Long entryId, LocalDateTime occurredAt, String reason) {}
    public record PrecheckResult(boolean valid, String operation, LocalDateTime impactFrom,
                                 FinancialDayService.FinancialBoundary boundary,
                                 List<Conflict> conflicts, List<String> missingMarketData,
                                 Map<String, BigDecimal> fxRatesCny) {}
    /** 发布结果：批次 + 本次落库流水行（054/055 同步响应需要行级派生值）。 */
    public record PublishOutcome(AstLedgerBatch batch, List<Object> rows) {}

    private static final Set<String> OPERATIONS = Set.of(
            "TRADE", "CASH_FLOW", "REVERSE_TRADE", "REVERSE_CASH_FLOW",
            "AMEND_TRADE", "AMEND_CASH_FLOW", "BATCH");

    /** 重放中每条有效事件应用后的状态快照，用于派生列（账后值）精确回填。 */
    record CapturedState(long key, LedgerCalculationService.LedgerEvent event,
                         Map<Long, BigDecimal> cashBalances,
                         Map<Long, LedgerCalculationService.AssetPosition> assets) {}

    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;
    private final AstLedgerBatchMapper batchMapper;
    private final AstLedgerBaselineMapper baselineMapper;
    private final AstTradeRevisionMapper revisionMapper;
    private final LedgerUserLockMapper lockMapper;
    private final LedgerCalculationService calculator;
    private final FinancialDayService financialDayService;
    private final TradingSessionRegistry sessionRegistry;
    private final PriceService priceService;
    private final FxRateService fxRateService;
    private final ValuationSnapshotService snapshotService;
    private final ValValuationSnapshotMapper valuationMapper;
    private final HourlyValuationWorker valuationWorker;
    private final ValuationTaskLock valuationTaskLock;
    private final ObjectMapper objectMapper;

    public LedgerPublishService(AstTradeMapper tradeMapper,
                                AstCashFlowMapper cashFlowMapper,
                                AstAssetMapper assetMapper,
                                AstCashAccountMapper accountMapper,
                                AstLedgerBatchMapper batchMapper,
                                AstLedgerBaselineMapper baselineMapper,
                                AstTradeRevisionMapper revisionMapper,
                                LedgerUserLockMapper lockMapper,
                                LedgerCalculationService calculator,
                                FinancialDayService financialDayService,
                                TradingSessionRegistry sessionRegistry,
                                PriceService priceService,
                                FxRateService fxRateService,
                                ValuationSnapshotService snapshotService,
                                ValValuationSnapshotMapper valuationMapper,
                                HourlyValuationWorker valuationWorker,
                                ValuationTaskLock valuationTaskLock,
                                ObjectMapper objectMapper) {
        this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper;
        this.assetMapper = assetMapper;
        this.accountMapper = accountMapper;
        this.batchMapper = batchMapper;
        this.baselineMapper = baselineMapper;
        this.revisionMapper = revisionMapper;
        this.lockMapper = lockMapper;
        this.calculator = calculator;
        this.financialDayService = financialDayService;
        this.sessionRegistry = sessionRegistry;
        this.priceService = priceService;
        this.fxRateService = fxRateService;
        this.snapshotService = snapshotService;
        this.valuationMapper = valuationMapper;
        this.valuationWorker = valuationWorker;
        this.valuationTaskLock = valuationTaskLock;
        this.objectMapper = objectMapper;
    }

    public PrecheckResult precheck(LedgerWriteRequest request) {
        long userId = TenantContext.requireUserId();
        validateOperation(request);
        Workspace workspace = loadWorkspace(userId, request);
        try {
            replay(workspace, true, null);
        } catch (LedgerCalculationService.LedgerValidationException expected) {
            return new PrecheckResult(false, request.operation(), workspace.impactFrom(), workspace.boundary,
                    workspace.conflict(), collectRequiredMarketData(workspace, request, false), workspace.fx);
        }
        List<String> missing = collectRequiredMarketData(workspace, request, false);
        return new PrecheckResult(true, request.operation(), workspace.impactFrom(), workspace.boundary,
                List.of(), missing, workspace.fx);
    }

    @Transactional
    public AstLedgerBatch publish(LedgerWriteRequest request) {
        return doPublish(request, null).batch();
    }

    @Transactional
    public AstLedgerBatch publish(LedgerWriteRequest request, String leaseToken) {
        return doPublish(request, leaseToken).batch();
    }

    /** 同步发布并返回落库行，供 200 响应构造（§4.3.4-E）。 */
    @Transactional
    public PublishOutcome publishAndReturn(LedgerWriteRequest request) {
        return doPublish(request, null);
    }

    /**
     * 056：异步入队。预检通过后只登记 PENDING 批次，重算由租约工作器执行；
     * 校验失败直接抛业务异常，不产生批次（整批拒绝语义）。
     */
    @Transactional
    public AstLedgerBatch enqueue(LedgerWriteRequest request) {
        long userId = TenantContext.requireUserId();
        validateOperation(request);
        byte[] key = idempotencyKey(request.idempotencyKey());
        String body = writeJson(request);
        String hash = sha256(body);
        AstLedgerBatch existing = findBatch(request.operation(), key);
        if (existing != null) {
            if (!hash.equals(existing.getRequestHash())) {
                throw new BizException(BizCode.IDEMPOTENCY_CONFLICT, "幂等键已用于不同请求体");
            }
            return existing;
        }
        LedgerUserLockMapper.LedgerUserLock lock = lockMapper.lockForPublish(userId);
        if (lock == null) {
            throw new BizException(BizCode.NOT_FOUND, "用户不存在");
        }
        // 入队前做同一套校验，保证"任一条无效整批拒绝"同步反馈。
        Workspace workspace = loadWorkspace(userId, request);
        try {
            replay(workspace, true, null);
        } catch (LedgerCalculationService.LedgerValidationException validation) {
            Conflict first = workspace.conflict().isEmpty() ? new Conflict(validation.conflict().source(),
                    validation.conflict().id(), validation.conflict().occurredAt(), validation.getMessage())
                    : workspace.conflict().get(0);
            throw new BizException("现金余额不足".equals(first.reason())
                    ? BizCode.CASH_INSUFFICIENT : BizCode.SELL_OVER_POSITION,
                    first.reason(), Map.of("conflict", first));
        }
        List<String> missing = collectRequiredMarketData(workspace, request, true);
        if (!missing.isEmpty()) {
            throw new BizException(BizCode.MARKET_DATA_INCOMPLETE, "估值行情不完整", Map.of("missing", missing));
        }
        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(userId);
        batch.setOperation(request.operation());
        batch.setIdempotencyKey(key);
        batch.setRequestHash(hash);
        batch.setRequestBody(body);
        batch.setInputVersion(lock.getLedgerVersion());
        batch.setState("PENDING");
        batchMapper.insert(batch);
        return batch;
    }

    private AstLedgerBatch findBatch(String operation, byte[] key) {
        return batchMapper.selectOne(new QueryWrapper<AstLedgerBatch>()
                .eq("operation", operation).eq("idempotency_key", key).last("LIMIT 1"));
    }

    private PublishOutcome doPublish(LedgerWriteRequest request, String leaseToken) {
        long userId = TenantContext.requireUserId();
        validateOperation(request);
        byte[] key = idempotencyKey(request.idempotencyKey());
        String body = writeJson(request);
        String hash = sha256(body);

        AstLedgerBatch existing = findBatch(request.operation(), key);
        if (existing != null) {
            if (leaseToken != null && !leaseToken.equals(existing.getLeaseToken())) {
                throw new BizException(BizCode.VERSION_CONFLICT, "批次租约已失效");
            }
            if (!hash.equals(existing.getRequestHash())) {
                throw new BizException(BizCode.IDEMPOTENCY_CONFLICT, "幂等键已用于不同请求体");
            }
            if ("PUBLISHED".equals(existing.getState()) && existing.getResultBody() != null) {
                return new PublishOutcome(existing, List.of());
            }
            if ("FAILED".equals(existing.getState()) && existing.getErrorBody() != null) {
                Map<?, ?> stored = readJson(existing.getErrorBody(), Map.class);
                throw new BizException(BizCode.MARKET_DATA_INCOMPLETE, String.valueOf(stored.get("message")), stored);
            }
        }

        LedgerUserLockMapper.LedgerUserLock lock = lockMapper.lockForPublish(userId);
        if (lock == null) {
            throw new BizException(BizCode.NOT_FOUND, "用户不存在");
        }
        Long inputVersion = lock.getLedgerVersion();

        AstLedgerBatch batch = existing == null ? new AstLedgerBatch() : existing;
        batch.setUserId(userId);
        batch.setOperation(request.operation());
        batch.setIdempotencyKey(key);
        batch.setRequestHash(hash);
        batch.setRequestBody(body);
        batch.setInputVersion(inputVersion);
        batch.setState("PENDING");
        if (batch.getId() == null) {
            batchMapper.insert(batch);
        } else {
            batchMapper.updateById(batch);
        }

        Workspace workspace = loadWorkspace(userId, request);
        List<CapturedState> captured = new ArrayList<>();
        LedgerCalculationService.ReplayResult state;
        try {
            state = replay(workspace, true, (event, cashState, assetState) ->
                    captured.add(new CapturedState(event.id() != null ? event.id() : -event.sequence(),
                            event, copyCash(cashState), copyAssets(assetState))));
        } catch (LedgerCalculationService.LedgerValidationException validation) {
            Conflict first = workspace.conflict().isEmpty() ? new Conflict(validation.conflict().source(),
                    validation.conflict().id(), validation.conflict().occurredAt(), validation.getMessage())
                    : workspace.conflict().get(0);
            throw new BizException("现金余额不足".equals(first.reason())
                    ? BizCode.CASH_INSUFFICIENT : BizCode.SELL_OVER_POSITION, first.reason(), Map.of("conflict", first));
        }
        if (!workspace.conflict().isEmpty()) {
            Conflict first = workspace.conflict().get(0);
            throw new BizException("现金余额不足".equals(first.reason())
                    ? BizCode.CASH_INSUFFICIENT : BizCode.SELL_OVER_POSITION,
                    first.reason(), Map.of("conflict", first));
        }
        materializeTradePriceFallbacks(workspace);
        List<String> missing = collectRequiredMarketData(workspace, request, true);
        if (!missing.isEmpty()) {
            throw new BizException(BizCode.MARKET_DATA_INCOMPLETE, "估值行情不完整", Map.of("missing", missing));
        }

        LocalDateTime now = LocalDateTime.now();
        List<Object> persisted = persistCommands(userId, batch.getId(), request, state, captured);
        applyEndStates(workspace, state, resolveEndAsset(workspace, request));
        ValuationSnapshotService.SnapshotBundle snapshot = snapshotService.buildAndPublish(
                userId, batch.getId(), now, workspace.assets, workspace.accounts,
                mergeEvents(workspace.historical(), workspace.candidateEvents()), state);

        Long publishedVersion = inputVersion + 1;
        batch.setState("PUBLISHED");
        batch.setImpactFrom(workspace.impactFrom());
        batch.setPublishedVersion(publishedVersion);
        batch.setInitialHttpStatus(200);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchId", batch.getId());
        result.put("state", "PUBLISHED");
        result.put("ledgerVersion", publishedVersion);
        result.put("valuationId", snapshot.valuation().getId());
        result.put("reconcileStatus", snapshot.valuation().getReconcileStatus());
        result.put("entries", persisted.size());
        result.put("entryIds", persisted.stream()
                .map(row -> row instanceof AstTrade trade ? trade.getId() : ((AstCashFlow) row).getId())
                .toList());
        batch.setInitialResponse(writeJson(result));
        batch.setResultBody(writeJson(result));
        if (leaseToken != null) {
            batchMapper.finish(batch.getId(), leaseToken, "PUBLISHED", batch.getResultBody(), null, publishedVersion);
        } else {
            batchMapper.updateById(batch);
        }
        if (lockMapper.incrementLedgerVersion(userId) != 1) {
            throw new BizException(BizCode.VERSION_CONFLICT, "发布版本更新失败");
        }
        if (workspace.impactFrom().isBefore(now) && TransactionSynchronizationManager.isSynchronizationActive()) {
            long publishedBatchId = batch.getId();
            LocalDateTime impactFrom = workspace.impactFrom();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        valuationTaskLock.runExclusive(() -> valuationWorker.backfillUser(
                                userId, publishedBatchId, impactFrom, now));
                    } catch (Exception failure) {
                        log.error("historical valuation backfill failed user={} batch={} from={}",
                                userId, publishedBatchId, impactFrom, failure);
                    }
                }
            });
        }
        return new PublishOutcome(batch, persisted);
    }

    private AstAsset resolveEndAsset(Workspace workspace, LedgerWriteRequest request) {
        Long assetId = null;
        if (request.trade() != null) {
            assetId = request.trade().assetId();
        } else if (request.amendTrade() != null) {
            AstTrade amended = tradeMapper.selectById(request.amendTrade().targetId());
            assetId = amended == null ? null : amended.getAssetId();
        } else if (request.entries() != null) {
            assetId = request.entries().stream()
                    .filter(entry -> "TRADE".equals(entry.type()))
                    .map(BatchEntry::assetId).findFirst().orElse(null);
        } else if ("REVERSE_TRADE".equals(request.operation()) && request.targetId() != null) {
            AstTrade original = tradeMapper.selectById(request.targetId());
            assetId = original == null ? null : original.getAssetId();
        }
        Long resolvedId = assetId;
        return resolvedId == null ? null : workspace.assets.stream()
                .filter(item -> item.getId().equals(resolvedId)).findFirst().orElse(null);
    }

    /** 一致性读载体：工作区 + 指定时点重放状态。 */
    public record ReplayState(List<AstAsset> assets, List<AstCashAccount> accounts,
                              LedgerCalculationService.ReplayResult state) {}

    /**
     * 重放至 at 时点（含该时点事件），返回各账户/标的在该时刻的状态。
     * 校准上下文（063）、单账户日变动（066）与锚点状态推导共用同一实现。
     */
    public ReplayState replayAt(LocalDateTime at) {
        List<AstAsset> assets = assetMapper.selectList(null);
        List<AstCashAccount> accounts = accountMapper.selectList(null);
        List<LedgerCalculationService.LedgerEvent> events = toEvents(TenantContext.requireUserId(), accounts)
                .stream().filter(event -> !event.occurredAt().isAfter(at)).toList();
        Map<Long, BigDecimal> openings = new HashMap<>();
        Map<Long, LocalDateTime> opened = new HashMap<>();
        accounts.forEach(account -> {
            openings.put(account.getId(), account.getOpeningBalance());
            opened.put(account.getId(), account.getOpenedAt());
        });
        LedgerCalculationService.ReplayResult state = calculator.replay(events, openings, opened, Map.of());
        return new ReplayState(assets, accounts, state);
    }

    /**
     * 撤销校准资格重放：剔除指定批次的锚点事件后重放至 at。
     * 后续流水越权/越余额时抛 LedgerValidationException，调用方保留原状态。
     */
    public LedgerCalculationService.ReplayResult replayAtExcludingBatch(LocalDateTime at, Long excludeBatchId) {
        List<AstAsset> assets = assetMapper.selectList(null);
        List<AstCashAccount> accounts = accountMapper.selectList(null);
        Set<Long> excludeBaselineIds = baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("batch_id", excludeBatchId).eq("action", "CALIBRATE"))
                .stream().map(AstLedgerBaseline::getId)
                .collect(java.util.stream.Collectors.toSet());
        List<LedgerCalculationService.LedgerEvent> events = toEvents(TenantContext.requireUserId(), accounts)
                .stream()
                .filter(event -> {
                    boolean isAnchor = "CASH_ANCHOR".equals(event.source()) || "POSITION_ANCHOR".equals(event.source());
                    return !isAnchor || !excludeBaselineIds.contains(event.id());
                })
                .filter(event -> !event.occurredAt().isAfter(at))
                .toList();
        Map<Long, BigDecimal> openings = new HashMap<>();
        Map<Long, LocalDateTime> opened = new HashMap<>();
        accounts.forEach(account -> {
            openings.put(account.getId(), account.getOpeningBalance());
            opened.put(account.getId(), account.getOpenedAt());
        });
        return calculator.replay(events, openings, opened, Map.of());
    }

    /** 读取当前账本版本（一致性读入口，不加发布锁）。 */
    public long currentLedgerVersion() {
        LedgerUserLockMapper.LedgerUserLock lock = lockMapper.readVersion(TenantContext.requireUserId());
        return lock == null ? 0L : lock.getLedgerVersion();
    }

    /** 末态回写：标的按候选主体优先，现金账户全量刷新。 */
    private void applyEndStates(Workspace workspace, LedgerCalculationService.ReplayResult state, AstAsset endAsset) {
        if (endAsset != null) {
            var position = state.assets().get(endAsset.getId());
            if (position != null) {
                endAsset.setQuantity(position.quantity);
                endAsset.setAvgCost(position.avgCost.setScale(6, RoundingMode.HALF_UP));
                endAsset.setCostBasis(position.costBasis);
                endAsset.setRealizedPnl(position.realizedPnl);
                assetMapper.updateById(endAsset);
            }
        }
        for (AstCashAccount account : workspace.accounts) {
            var position = state.cash().get(account.getId());
            if (position != null) {
                account.setBalance(position.balance);
                accountMapper.updateById(account);
            }
        }
    }

    public record BatchLease(Long batchId, String token) {}

    public Optional<BatchLease> claimNextBatch(LocalDateTime now) {
        AstLedgerBatch next = batchMapper.selectOne(new QueryWrapper<AstLedgerBatch>()
                .in("state", "PENDING", "REPLAYING", "REBUILDING", "RECONCILING")
                .and(wrapper -> wrapper.isNull("lease_until").or().lt("lease_until", now))
                .orderByAsc("id").last("LIMIT 1"));
        if (next == null) {
            return Optional.empty();
        }
        String token = UUID.randomUUID().toString();
        int claimed = batchMapper.claim(next.getId(), token, now.plusMinutes(5), now);
        return claimed == 1 ? Optional.of(new BatchLease(next.getId(), token)) : Optional.empty();
    }

    public AstLedgerBatch getBatch(long batchId) {
        AstLedgerBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BizException(BizCode.NOT_FOUND, "批次不存在");
        }
        return batch;
    }

    /** 049：租约领取；到期任务可重试，旧令牌不能推进状态。 */
    public String claimNext(LocalDateTime now) {
        AstLedgerBatch next = batchMapper.selectOne(new QueryWrapper<AstLedgerBatch>()
                .in("state", "PENDING", "REPLAYING", "REBUILDING", "RECONCILING")
                .and(wrapper -> wrapper.isNull("lease_until").or().lt("lease_until", now))
                .orderByAsc("id").last("LIMIT 1"));
        if (next == null) {
            return null;
        }
        String token = UUID.randomUUID().toString();
        int claimed = batchMapper.claim(next.getId(), token, now.plusMinutes(5), now);
        return claimed == 1 ? token : null;
    }

    public boolean finishBatch(long batchId, String token, boolean success, Long publishedVersion, String body) {
        return batchMapper.finish(batchId, token, success ? "PUBLISHED" : "FAILED",
                success ? body : null, success ? null : body, publishedVersion) == 1;
    }

    /** 040：已发布 EOD 是固定边界；新增市场导致 cutoff 变化时拒绝，纯现金首笔也不能移动已确定边界。 */
    private void guardPublishedBoundary(long userId, FinancialDayService.FinancialBoundary newBoundary) {
        if (newBoundary == null) {
            return;
        }
        // cur_eod_date 才是被结算的财务日；business_date 是快照生成时点所属的财务日，
        // 跨零点市场会把上一日 EOD 落在下一自然日，不能用它查已发布边界。
        ValValuationSnapshot publishedEod = valuationMapper.selectOne(new QueryWrapper<ValValuationSnapshot>()
                .eq("user_id", userId).eq("is_current", 1).eq("is_eod", 1)
                .eq("cur_eod_date", newBoundary.businessDate())
                .orderByDesc("captured_at").last("LIMIT 1"));
        if (publishedEod == null) {
            return;
        }
        LocalDate publishedDate = publishedEod.getCurEodDate() == null
                ? publishedEod.getBusinessDate() : publishedEod.getCurEodDate();
        // capturedAt 存的是服务端时区本地时间，newBoundary 是市场时区本地时间；必须按绝对时刻比较。
        boolean sameBoundary = newBoundary.instant().equals(publishedEod.getCapturedAt()
                .atZone(ZoneId.systemDefault()).toInstant())
                && newBoundary.businessDate().equals(publishedDate);
        if (!sameBoundary) {
            throw new BizException(BizCode.FINANCIAL_DAY_CHANGED,
                    "已确定财务日截止点不可改变", Map.of(
                            "publishedAt", publishedEod.getCapturedAt(),
                            "publishedDate", publishedDate,
                            "newAt", newBoundary.capturedAt(),
                            "newDate", newBoundary.businessDate()));
        }
    }

    /**
     * 单笔交易的市场结算点不能直接代表用户组合边界。
     * 同一业务日内取所有有效市场的最晚结算点，与 EOD 发布口径保持一致。
     */
    private FinancialDayService.FinancialBoundary portfolioBoundary(
            List<AstAsset> assets,
            LocalDateTime eventAt,
            FinancialDayService.FinancialBoundary candidate) {
        if (candidate == null) {
            return null;
        }
        return assets.stream()
                .filter(asset -> "ACTIVE".equals(asset.getStatus()))
                .filter(asset -> "ACTIVE".equals(asset.getFeedStatus()))
                .map(asset -> financialDayService.settlementAtOrAfter(
                        asset.getMarketCode(), asset.getClassCode(), eventAt).orElse(null))
                .filter(item -> item != null && candidate.businessDate().equals(item.businessDate()))
                .max(java.util.Comparator.comparing(FinancialDayService.FinancialBoundary::instant))
                .orElse(candidate);
    }

    private record Workspace(long userId, List<AstAsset> assets, List<AstCashAccount> accounts,
                             List<LedgerCalculationService.LedgerEvent> historical,
                             List<LedgerCalculationService.LedgerEvent> candidateEvents,
                             LocalDateTime impactFrom, FinancialDayService.FinancialBoundary boundary,
                             List<Conflict> conflict, Map<String, BigDecimal> fx) {}

    private Workspace loadWorkspace(long userId, LedgerWriteRequest request) {
        List<AstAsset> assets = assetMapper.selectList(null);
        List<AstCashAccount> accounts = accountMapper.selectList(null);
        List<LedgerCalculationService.LedgerEvent> events = toEvents(userId, accounts);

        long sequence = 1_000_000L;
        List<LedgerCalculationService.LedgerEvent> candidates = new ArrayList<>();
        LocalDateTime impactFrom = null;
        FinancialDayService.FinancialBoundary boundary = null;

        switch (request.operation()) {
            case "TRADE" -> {
                TradeCommand command = request.trade();
                AstAsset asset = owned(assets, command.assetId());
                AstCashAccount account = ownedAccount(accounts, command.cashAccountId());
                validateCommand(command.tradedAt(), command.side(), command.qty(), command.price(), command.fee());
                if (!asset.getCurrency().equalsIgnoreCase(account.getCurrency())) {
                    throw new BizException(BizCode.PARAM_INVALID, "交易计价币种与结算账户币种不一致");
                }
                requireWithinWindow(command.tradedAt(), firstPositionExempt(asset.getId()), BizCode.WINDOW_EXCEEDED);
                requireAfterAnchor(asset.getId(), account.getId(), command.tradedAt());
                // 期初持仓可以发生在系统启用前的任意历史时刻，不按当前交易时段拦截。
                if (!"OPEN".equals(command.side())) {
                    checkTradingSession(asset, command.tradedAt());
                }
                boundary = portfolioBoundary(assets, command.tradedAt(),
                        financialDayService.settlementAtOrAfter(asset.getMarketCode(), asset.getClassCode(),
                                command.tradedAt()).orElse(null));
                guardPublishedBoundary(userId, boundary);
                impactFrom = command.tradedAt();
                candidates.add(tradeEvent(null, command, sequence++));
            }
            case "CASH_FLOW" -> {
                CashFlowCommand command = request.cashFlow();
                AstCashAccount account = ownedAccount(accounts, command.cashAccountId());
                validateCashFlowCommand(command, account);
                requireWithinWindow(command.occurredAt(), false, BizCode.WINDOW_EXCEEDED);
                requireAfterAnchor(null, account.getId(), command.occurredAt());
                impactFrom = command.occurredAt();
                candidates.add(new LedgerCalculationService.LedgerEvent("CASH_FLOW", null, command.occurredAt(),
                        command.type(), null, account.getId(), command.amount(), null, null, null, null, sequence++));
            }
            case "AMEND_TRADE" -> {
                AmendTradeCommand command = request.amendTrade();
                if (command == null || command.targetId() == null) {
                    throw new BizException(BizCode.PARAM_INVALID, "amendTrade.targetId 必填");
                }
                AstTrade original = ownedTrade(command.targetId());
                if (original.getVoidedAt() != null) {
                    throw new BizException(BizCode.ENTRY_VOIDED, "目标流水已作废");
                }
                if (original.getReverseOf() != null) {
                    throw new BizException(BizCode.FIELD_IMMUTABLE, "反向行不可更正");
                }
                requireVersionMatch(command.ifMatch(), original.getRevisionNo());
                LocalDateTime oldAt = original.getTradedAt();
                LocalDateTime newAt = command.tradedAt() == null ? oldAt : command.tradedAt();
                BigDecimal qty = command.qty() == null ? original.getQty() : command.qty();
                BigDecimal price = command.price() == null ? original.getPrice() : command.price();
                BigDecimal fee = command.fee() == null ? original.getFee() : command.fee();
                validateCommand(newAt, original.getSide(), qty, price, fee);
                requireWithinWindow(oldAt, false, BizCode.WINDOW_EXCEEDED);
                requireWithinWindow(newAt, false, BizCode.WINDOW_EXCEEDED);
                requireAfterAnchor(original.getAssetId(), original.getCashAccountId(), min(oldAt, newAt));
                AstAsset asset = owned(assets, original.getAssetId());
                checkTradingSession(asset, newAt);
                boundary = portfolioBoundary(assets, newAt,
                        financialDayService.settlementAtOrAfter(asset.getMarketCode(), asset.getClassCode(),
                                newAt).orElse(null));
                guardPublishedBoundary(userId, boundary);
                impactFrom = min(oldAt, newAt);
                replaceEvent(events, "TRADE", original.getId(), event -> new LedgerCalculationService.LedgerEvent(
                        event.source(), event.id(), newAt, event.action(), event.assetId(), event.cashAccountId(),
                        qty, price, fee, event.reverseOf(), event.voidedAt(), event.sequence()));
            }
            case "AMEND_CASH_FLOW" -> {
                AmendCashFlowCommand command = request.amendCashFlow();
                if (command == null || command.targetId() == null) {
                    throw new BizException(BizCode.PARAM_INVALID, "amendCashFlow.targetId 必填");
                }
                AstCashFlow original = ownedCashFlow(command.targetId());
                if (original.getVoidedAt() != null) {
                    throw new BizException(BizCode.ENTRY_VOIDED, "目标流水已作废");
                }
                if (original.getReverseOf() != null) {
                    throw new BizException(BizCode.FIELD_IMMUTABLE, "反向行不可更正");
                }
                requireVersionMatch(command.ifMatch(), original.getRevisionNo());
                LocalDateTime oldAt = original.getOccurredAt();
                LocalDateTime newAt = command.occurredAt() == null ? oldAt : command.occurredAt();
                BigDecimal amount = command.amount() == null ? original.getAmount() : command.amount();
                if (amount == null || amount.signum() <= 0) {
                    throw new BizException(BizCode.PARAM_INVALID, "amount 不合法");
                }
                if (newAt.isAfter(LocalDateTime.now())) {
                    throw new BizException(BizCode.PARAM_INVALID, "occurredAt 必须为当前或历史时间");
                }
                AstCashAccount account = accounts.stream()
                        .filter(item -> item.getId().equals(original.getCashAccountId())).findFirst().orElse(null);
                if (account == null) {
                    throw new BizException(BizCode.NOT_FOUND, "现金账户不存在");
                }
                if (newAt.isBefore(account.getOpenedAt())) {
                    throw new BizException(BizCode.PARAM_INVALID, "流水早于账户生效时间");
                }
                requireWithinWindow(oldAt, false, BizCode.WINDOW_EXCEEDED);
                requireWithinWindow(newAt, false, BizCode.WINDOW_EXCEEDED);
                requireAfterAnchor(null, original.getCashAccountId(), min(oldAt, newAt));
                impactFrom = min(oldAt, newAt);
                replaceEvent(events, "CASH_FLOW", original.getId(), event -> new LedgerCalculationService.LedgerEvent(
                        event.source(), event.id(), newAt, event.action(), event.assetId(), event.cashAccountId(),
                        amount, event.price(), event.fee(), event.reverseOf(), event.voidedAt(), event.sequence()));
            }
            case "REVERSE_TRADE", "REVERSE_CASH_FLOW" -> {
                String source = "REVERSE_TRADE".equals(request.operation()) ? "TRADE" : "CASH_FLOW";
                Object original = source.equals("TRADE")
                        ? ownedTrade(request.targetId())
                        : ownedCashFlow(request.targetId());
                LocalDateTime occurredAt = source.equals("TRADE")
                        ? ((AstTrade) original).getTradedAt() : ((AstCashFlow) original).getOccurredAt();
                boolean alreadyReversed = source.equals("TRADE")
                        ? !tradeMapper.selectList(new QueryWrapper<AstTrade>().eq("reverse_of", request.targetId())).isEmpty()
                        : !cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>().eq("reverse_of", request.targetId())).isEmpty();
                if (alreadyReversed) {
                    throw new BizException(BizCode.ALREADY_REVERSED, "目标流水已被红冲");
                }
                if (source.equals("TRADE") && ((AstTrade) original).getReverseOf() != null) {
                    throw new BizException(BizCode.PARAM_INVALID, "反向行不可再次撤销");
                }
                if (source.equals("CASH_FLOW") && ((AstCashFlow) original).getReverseOf() != null) {
                    throw new BizException(BizCode.PARAM_INVALID, "反向行不可再次撤销");
                }
                if (occurredAt.isBefore(LocalDateTime.now().minusDays(AMEND_WINDOW_DAYS))) {
                    throw new BizException(BizCode.WINDOW_EXCEEDED, "撤销窗口为 30 天");
                }
                if (source.equals("TRADE")) {
                    requireAfterAnchor(((AstTrade) original).getAssetId(),
                            ((AstTrade) original).getCashAccountId(), occurredAt);
                } else {
                    requireAfterAnchor(null, ((AstCashFlow) original).getCashAccountId(), occurredAt);
                }
                events = LedgerCalculationService.withoutReversal(events, source, request.targetId());
                impactFrom = occurredAt;
            }
            case "BATCH" -> {
                List<BatchEntry> entries = request.entries();
                if (entries == null || entries.isEmpty()) {
                    throw new BizException(BizCode.PARAM_INVALID, "entries 不能为空");
                }
                if (entries.size() > BATCH_MAX_ENTRIES) {
                    throw new BizException(BizCode.BATCH_LIMIT, "批量条目超上限 " + BATCH_MAX_ENTRIES);
                }
                LocalDateTime earliest = null;
                for (BatchEntry entry : entries) {
                    if ("TRADE".equals(entry.type())) {
                        AstAsset asset = owned(assets, entry.assetId());
                        AstCashAccount account = ownedAccount(accounts, entry.cashAccountId());
                        validateCommand(entry.tradedAt(), entry.side(), entry.qty(), entry.price(), entry.fee());
                        if (!asset.getCurrency().equalsIgnoreCase(account.getCurrency())) {
                            throw new BizException(BizCode.PARAM_INVALID, "交易计价币种与结算账户币种不一致");
                        }
                        requireWithinWindow(entry.tradedAt(), firstPositionExempt(asset.getId()),
                                BizCode.BATCH_WINDOW_EXCEEDED);
                        requireAfterAnchor(asset.getId(), account.getId(), entry.tradedAt());
                        checkTradingSession(asset, entry.tradedAt());
                        candidates.add(tradeEvent(null, new TradeCommand(entry.assetId(), entry.cashAccountId(),
                                entry.side(), entry.qty(), entry.price(), entry.fee(), entry.tradedAt(),
                                entry.remark()), sequence++));
                        earliest = min(earliest, entry.tradedAt());
                    } else if ("CASH_FLOW".equals(entry.type())) {
                        AstCashAccount account = ownedAccount(accounts, entry.cashAccountId());
                        CashFlowCommand command = new CashFlowCommand(entry.cashAccountId(), entry.flowType(),
                                entry.amount(), entry.occurredAt(), entry.remark());
                        validateCashFlowCommand(command, account);
                        requireWithinWindow(entry.occurredAt(), false, BizCode.BATCH_WINDOW_EXCEEDED);
                        requireAfterAnchor(null, account.getId(), entry.occurredAt());
                        candidates.add(new LedgerCalculationService.LedgerEvent("CASH_FLOW", null, entry.occurredAt(),
                                entry.flowType(), null, account.getId(), entry.amount(), null, null, null, null,
                                sequence++));
                        earliest = min(earliest, entry.occurredAt());
                    } else {
                        throw new BizException(BizCode.PARAM_INVALID, "批量条目 type 仅支持 TRADE/CASH_FLOW");
                    }
                }
                impactFrom = earliest;
            }
            default -> throw new BizException(BizCode.PARAM_INVALID, "operation 不支持");
        }

        return new Workspace(userId, assets, accounts, events, candidates, impactFrom, boundary,
                new ArrayList<>(), resolveFx(accounts, impactFrom == null ? LocalDateTime.now() : impactFrom));
    }

    private LocalDateTime min(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isBefore(b) ? a : b;
    }

    private LedgerCalculationService.LedgerEvent tradeEvent(Long id, TradeCommand command, long sequence) {
        return new LedgerCalculationService.LedgerEvent("TRADE", id, command.tradedAt(), command.side(),
                command.assetId(), command.cashAccountId(), command.qty(), command.price(), command.fee(),
                null, null, sequence);
    }

    private void replaceEvent(List<LedgerCalculationService.LedgerEvent> events, String source, Long id,
                              java.util.function.UnaryOperator<LedgerCalculationService.LedgerEvent> mapper) {
        for (int i = 0; i < events.size(); i++) {
            LedgerCalculationService.LedgerEvent event = events.get(i);
            if (source.equals(event.source()) && id.equals(event.id())) {
                events.set(i, mapper.apply(event));
                return;
            }
        }
        throw new BizException(BizCode.NOT_FOUND, "目标流水不存在");
    }

    /** 首笔持仓豁免补录窗口：该标的无有效买入/期初时豁免日期限制。 */
    private boolean firstPositionExempt(Long assetId) {
        return tradeMapper.selectCount(new QueryWrapper<AstTrade>()
                .eq("asset_id", assetId)
                .in("side", "BUY", "OPEN")
                .isNull("voided_at").isNull("reverse_of")) == 0;
    }

    /** 055/056：补录窗口。豁免仅用于首笔买入；违反返回调用方指定的业务码。 */
    private void requireWithinWindow(LocalDateTime at, boolean exempt, BizCode code) {
        if (exempt || at == null) {
            return;
        }
        if (at.isBefore(LocalDateTime.now().minusDays(AMEND_WINDOW_DAYS))) {
            throw new BizException(code, "补录窗口为 30 个自然日");
        }
    }

    /** 055/064：校准锚点冻结。新流水早于主体最近一次有效校准锚点时拒绝。 */
    private void requireAfterAnchor(Long assetId, Long accountId, LocalDateTime at) {
        if (at == null) {
            return;
        }
        if (assetId != null) {
            LocalDateTime anchor = latestAnchorAt("POSITION", assetId);
            if (anchor != null && at.isBefore(anchor)) {
                throw new BizException(BizCode.BEFORE_ANCHOR, "该时段已冻结，请撤销校准或改用锚点之后的时刻");
            }
        }
        if (accountId != null) {
            LocalDateTime anchor = latestAnchorAt("CASH", accountId);
            if (anchor != null && at.isBefore(anchor)) {
                throw new BizException(BizCode.BEFORE_ANCHOR, "该时段已冻结，请撤销校准或改用锚点之后的时刻");
            }
        }
    }

    private void requireVersionMatch(String ifMatch, Integer revisionNo) {
        if (ifMatch == null || ifMatch.isBlank()
                || !ifMatch.replace("\"", "").equals(String.valueOf(revisionNo))) {
            throw new BizException(BizCode.VERSION_CONFLICT, "版本已变化，请刷新后重试");
        }
    }

    private AstTrade ownedTrade(Long id) {
        AstTrade trade = id == null ? null : tradeMapper.selectById(id);
        if (trade == null) {
            throw new BizException(BizCode.NOT_FOUND, "目标流水不存在");
        }
        return trade;
    }

    private AstCashFlow ownedCashFlow(Long id) {
        AstCashFlow flow = id == null ? null : cashFlowMapper.selectById(id);
        if (flow == null) {
            throw new BizException(BizCode.NOT_FOUND, "目标流水不存在");
        }
        return flow;
    }

    private void validateCashFlowCommand(CashFlowCommand command, AstCashAccount account) {
        if (command.occurredAt() == null || command.occurredAt().isAfter(LocalDateTime.now())) {
            throw new BizException(BizCode.PARAM_INVALID, "occurredAt 必须为当前或历史时间");
        }
        if (command.amount() == null || command.amount().signum() <= 0
                || (!"DEPOSIT".equals(command.type()) && !"WITHDRAW".equals(command.type()))) {
            throw new BizException(BizCode.PARAM_INVALID, "amount/type 不合法");
        }
        if (command.occurredAt().isBefore(account.getOpenedAt())) {
            throw new BizException(BizCode.PARAM_INVALID, "流水早于账户生效时间");
        }
        // 锁定账户：普通 WITHDRAW 拒绝（唯一合法出账路径 = CashAccountService.unlockTransfer，不经过本方法）。
        if ("WITHDRAW".equals(command.type()) && Boolean.TRUE.equals(account.getLocked())) {
            throw new BizException(BizCode.STATE_TRANSITION_INVALID, "账户已锁定，普通出账被拒绝；请通过解锁转出功能操作");
        }
        // 隐藏账户：普通模式下拒绝所有写入（不只前端禁用）。
        if (Boolean.TRUE.equals(account.getHidden()) && !TenantContext.privacyMode()) {
            throw new BizException(BizCode.FORBIDDEN, "隐藏账户须在私密模式下操作");
        }
    }

    private LedgerCalculationService.ReplayResult replay(Workspace workspace, boolean withCandidate,
                                                         LedgerCalculationService.EventStateListener listener) {
        List<LedgerCalculationService.LedgerEvent> all = new ArrayList<>(workspace.historical());
        if (withCandidate) {
            all.addAll(workspace.candidateEvents());
        }
        Map<Long, BigDecimal> openings = new HashMap<>();
        Map<Long, LocalDateTime> opened = new HashMap<>();
        workspace.accounts.forEach(account -> {
            openings.put(account.getId(), account.getOpeningBalance());
            opened.put(account.getId(), account.getOpenedAt());
        });
        try {
            return calculator.replay(all, openings, opened, Map.of(), listener);
        } catch (LedgerCalculationService.LedgerValidationException error) {
            workspace.conflict().add(new Conflict(error.conflict().source(), error.conflict().id(),
                    error.conflict().occurredAt(), error.getMessage()));
            throw error;
        }
    }

    private List<Object> persistCommands(long userId,
                                         long batchId,
                                         LedgerWriteRequest request,
                                         LedgerCalculationService.ReplayResult state,
                                         List<CapturedState> captured) {
        List<Object> rows = new ArrayList<>();
        if (request.trade() != null) {
            rows.add(persistTrade(userId, batchId, 1, request.trade(), state, captured));
        } else if (request.cashFlow() != null) {
            rows.add(persistCashFlow(userId, batchId, 1, request.cashFlow(), state, captured));
        } else if (request.amendTrade() != null) {
            rows.add(persistAmendTrade(userId, batchId, request.amendTrade(), state, captured));
        } else if (request.amendCashFlow() != null) {
            rows.add(persistAmendCashFlow(userId, batchId, request.amendCashFlow(), state, captured));
        } else if ("REVERSE_TRADE".equals(request.operation())) {
            rows.add(persistReverseTrade(userId, batchId, request.targetId(), state));
        } else if ("REVERSE_CASH_FLOW".equals(request.operation())) {
            rows.add(persistReverseCashFlow(userId, batchId, request.targetId(), state));
        } else if (request.entries() != null) {
            int entryNo = 1;
            for (BatchEntry entry : request.entries()) {
                if ("TRADE".equals(entry.type())) {
                    rows.add(persistTrade(userId, batchId, entryNo++, new TradeCommand(entry.assetId(),
                            entry.cashAccountId(), entry.side(), entry.qty(), entry.price(), entry.fee(),
                            entry.tradedAt(), entry.remark()), state, captured));
                } else {
                    rows.add(persistCashFlow(userId, batchId, entryNo++, new CashFlowCommand(entry.cashAccountId(),
                            entry.flowType(), entry.amount(), entry.occurredAt(), entry.remark()), state, captured));
                }
            }
        }
        return rows;
    }

    private Map<Long, BigDecimal> copyCash(Map<Long, LedgerCalculationService.CashPosition> cash) {
        Map<Long, BigDecimal> copy = new LinkedHashMap<>();
        cash.forEach((accountId, position) -> copy.put(accountId, position.balance));
        return copy;
    }

    private Map<Long, LedgerCalculationService.AssetPosition> copyAssets(
            Map<Long, LedgerCalculationService.AssetPosition> assets) {
        Map<Long, LedgerCalculationService.AssetPosition> copy = new LinkedHashMap<>();
        assets.forEach((assetId, position) -> {
            LedgerCalculationService.AssetPosition item = new LedgerCalculationService.AssetPosition();
            item.quantity = position.quantity;
            item.avgCost = position.avgCost;
            item.costBasis = position.costBasis;
            item.realizedPnl = position.realizedPnl;
            copy.put(assetId, item);
        });
        return copy;
    }

    /** 候选事件 key：新候选 = -sequence；历史行 = 主键。 */
    private long candidateKey(int entryNo) {
        return -1_000_000L - (entryNo - 1);
    }

    private int indexOfCapture(List<CapturedState> captured, long key) {
        for (int i = 0; i < captured.size(); i++) {
            if (captured.get(i).key() == key) {
                return i;
            }
        }
        return -1;
    }

    private LedgerCalculationService.AssetPosition stateBefore(List<CapturedState> captured, int index) {
        if (index <= 0) {
            return new LedgerCalculationService.AssetPosition();
        }
        Long assetId = captured.get(index).event().assetId();
        LedgerCalculationService.AssetPosition prior = assetId == null
                ? null : captured.get(index - 1).assets().get(assetId);
        return prior == null ? new LedgerCalculationService.AssetPosition() : prior;
    }

    private LedgerCalculationService.AssetPosition capturedAsset(List<CapturedState> captured, int index, Long assetId) {
        LedgerCalculationService.AssetPosition at = captured.get(index).assets().get(assetId);
        return at == null ? new LedgerCalculationService.AssetPosition() : at;
    }

    private Object persistTrade(long userId, long batchId, int entryNo, TradeCommand command,
                                LedgerCalculationService.ReplayResult state, List<CapturedState> captured) {
        AstAsset asset = assetMapper.selectById(command.assetId());
        int captureIndex = indexOfCapture(captured, candidateKey(entryNo));
        LedgerCalculationService.AssetPosition before = stateBefore(captured, captureIndex);
        LedgerCalculationService.AssetPosition after = captureIndex >= 0
                ? capturedAsset(captured, captureIndex, asset.getId())
                : state.assets().getOrDefault(asset.getId(), new LedgerCalculationService.AssetPosition());
        BigDecimal amount = command.qty().multiply(command.price()).setScale(18, RoundingMode.HALF_UP);
        AstTrade row = new AstTrade();
        row.setUserId(userId);
        row.setAssetId(command.assetId());
        row.setCashAccountId(command.cashAccountId());
        row.setSide(command.side());
        row.setQty(command.qty().setScale(6, RoundingMode.HALF_UP));
        row.setPrice(command.price().setScale(6, RoundingMode.HALF_UP));
        row.setFee(command.fee().setScale(18, RoundingMode.HALF_UP));
        row.setAmount(amount);
        boolean buy = "BUY".equals(command.side());
        boolean open = "OPEN".equals(command.side());
        row.setRealizedPnl(buy || open ? null : after.realizedPnl.subtract(before.realizedPnl));
        row.setAvgCostAfter(after.avgCost.setScale(6, RoundingMode.HALF_UP));
        row.setCostBasisAfter(after.costBasis);
        row.setRealizedPnlAfter(after.realizedPnl);
        BigDecimal costDelta = buy || open
                ? amount.add(row.getFee()) : before.costBasis.subtract(after.costBasis);
        row.setCostDelta(costDelta);
        FxRateService.ResolvedFx tradeFx = "CNY".equalsIgnoreCase(asset.getCurrency())
                ? null : fxRateService.resolveAndApply(asset.getCurrency(),
                        LocalDate.from(command.tradedAt()), LocalDateTime.now());
        row.setFxRate(tradeFx == null ? BigDecimal.ONE : tradeFx.rate());
        row.setFxRateDate(tradeFx == null ? null : tradeFx.sourceDate());
        row.setFxRateMode(tradeFx == null ? "EXACT" : tradeFx.mode());
        var cash = state.cash().get(command.cashAccountId());
        row.setCashBalanceAfter(cash == null ? BigDecimal.ZERO : cash.balance);
        row.setOriginBatchId(batchId);
        row.setBatchEntryNo(entryNo);
        row.setTradedAt(command.tradedAt());
        row.setRemark(command.remark());
        row.setRevisionNo(0);
        tradeMapper.insert(row);
        return row;
    }

    private Object persistCashFlow(long userId, long batchId, int entryNo, CashFlowCommand command,
                                   LedgerCalculationService.ReplayResult state, List<CapturedState> captured) {
        AstCashAccount account = accountMapper.selectById(command.cashAccountId());
        AstCashFlow row = new AstCashFlow();
        row.setUserId(userId);
        row.setCashAccountId(command.cashAccountId());
        row.setType(command.type());
        row.setAmount(command.amount().setScale(18, RoundingMode.HALF_UP));
        row.setCurrency(account.getCurrency());
        FxRateService.ResolvedFx fx = "CNY".equalsIgnoreCase(account.getCurrency())
                ? null
                : fxRateService.resolveAndApply(account.getCurrency(), LocalDate.from(command.occurredAt()),
                        LocalDateTime.now());
        row.setFxRate(fx == null ? BigDecimal.ONE : fx.rate());
        row.setFxRateDate(fx == null ? null : fx.sourceDate());
        row.setFxRateMode(fx == null ? "EXACT" : fx.mode());
        var cash = state.cash().get(command.cashAccountId());
        row.setCashBalanceAfter(cash == null ? BigDecimal.ZERO : cash.balance);
        row.setOriginBatchId(batchId);
        row.setBatchEntryNo(entryNo);
        row.setOccurredAt(command.occurredAt());
        row.setRevisionNo(0);
        row.setRemark(command.remark());
        cashFlowMapper.insert(row);
        return row;
    }

    /** 057：原地更正交易并写修订快照；派生列由本次重算覆写。 */
    private Object persistAmendTrade(long userId, long batchId, AmendTradeCommand command,
                                     LedgerCalculationService.ReplayResult state, List<CapturedState> captured) {
        AstTrade original = tradeMapper.selectById(command.targetId());
        String beforeJson = writeJson(original);
        int captureIndex = indexOfCapture(captured, original.getId());
        LedgerCalculationService.AssetPosition before = stateBefore(captured, captureIndex);
        LedgerCalculationService.AssetPosition after = captureIndex >= 0
                ? capturedAsset(captured, captureIndex, original.getAssetId())
                : state.assets().getOrDefault(original.getAssetId(), new LedgerCalculationService.AssetPosition());
        LocalDateTime newAt = command.tradedAt() == null ? original.getTradedAt() : command.tradedAt();
        BigDecimal newQty = command.qty() == null ? original.getQty() : command.qty().setScale(6, RoundingMode.HALF_UP);
        BigDecimal newPrice = command.price() == null ? original.getPrice()
                : command.price().setScale(6, RoundingMode.HALF_UP);
        BigDecimal newFee = command.fee() == null ? original.getFee() : command.fee().setScale(18, RoundingMode.HALF_UP);
        String newRemark = command.remark() == null ? original.getRemark() : command.remark();

        List<String> changed = new ArrayList<>();
        if (!newAt.equals(original.getTradedAt())) changed.add("tradedAt");
        if (newQty.compareTo(original.getQty()) != 0) changed.add("qty");
        if (newPrice.compareTo(original.getPrice()) != 0) changed.add("price");
        if (newFee.compareTo(original.getFee()) != 0) changed.add("fee");
        if (!java.util.Objects.equals(newRemark, original.getRemark())) changed.add("remark");

        BigDecimal newAmount = newQty.multiply(newPrice).setScale(18, RoundingMode.HALF_UP);
        boolean buy = "BUY".equals(original.getSide());
        boolean open = "OPEN".equals(original.getSide());
        original.setTradedAt(newAt);
        original.setQty(newQty);
        original.setPrice(newPrice);
        original.setFee(newFee);
        original.setAmount(newAmount);
        original.setRealizedPnl(buy || open ? null : after.realizedPnl.subtract(before.realizedPnl));
        original.setAvgCostAfter(after.avgCost.setScale(6, RoundingMode.HALF_UP));
        original.setCostBasisAfter(after.costBasis);
        original.setRealizedPnlAfter(after.realizedPnl);
        BigDecimal costDelta = buy || open
                ? newAmount.add(newFee) : before.costBasis.subtract(after.costBasis);
        original.setCostDelta(costDelta);
        AstAsset asset = assetMapper.selectById(original.getAssetId());
        FxRateService.ResolvedFx fx = asset != null && "CNY".equalsIgnoreCase(asset.getCurrency())
                ? null : fxRateService.resolveAndApply(original2Currency(asset, original),
                        LocalDate.from(newAt), LocalDateTime.now());
        original.setFxRate(fx == null ? BigDecimal.ONE : fx.rate());
        original.setFxRateDate(fx == null ? null : fx.sourceDate());
        original.setFxRateMode(fx == null ? "EXACT" : fx.mode());
        var cash = state.cash().get(original.getCashAccountId());
        original.setCashBalanceAfter(cash == null ? BigDecimal.ZERO : cash.balance);
        original.setRemark(newRemark);
        original.setRevisionNo(original.getRevisionNo() + 1);
        original.setUpdatedAt(LocalDateTime.now());
        tradeMapper.updateById(original);

        AstTradeRevision revision = new AstTradeRevision();
        revision.setUserId(userId);
        revision.setSubjectType("TRADE");
        revision.setSubjectId(original.getId());
        revision.setRevisionNo(original.getRevisionNo());
        revision.setAction("AMEND");
        revision.setBeforeJson(beforeJson);
        revision.setAfterJson(writeJson(original));
        revision.setChangedFields(String.join(",", changed));
        revision.setReason(command.reason());
        revision.setBatchId(batchId);
        revision.setOperatorId(userId);
        revisionMapper.insert(revision);
        return original;
    }

    private String original2Currency(AstAsset asset, AstTrade original) {
        if (asset != null) {
            return asset.getCurrency();
        }
        AstCashAccount account = accountMapper.selectById(original.getCashAccountId());
        return account == null ? "CNY" : account.getCurrency();
    }

    /** 058：原地更正出入金并写修订快照；新旧较早时点参与重放。 */
    private Object persistAmendCashFlow(long userId, long batchId, AmendCashFlowCommand command,
                                        LedgerCalculationService.ReplayResult state, List<CapturedState> captured) {
        AstCashFlow original = cashFlowMapper.selectById(command.targetId());
        String beforeJson = writeJson(original);
        LocalDateTime newAt = command.occurredAt() == null ? original.getOccurredAt() : command.occurredAt();
        BigDecimal newAmount = command.amount() == null ? original.getAmount()
                : command.amount().setScale(18, RoundingMode.HALF_UP);
        String newRemark = command.remark() == null ? original.getRemark() : command.remark();

        List<String> changed = new ArrayList<>();
        if (!newAt.equals(original.getOccurredAt())) changed.add("occurredAt");
        if (newAmount.compareTo(original.getAmount()) != 0) changed.add("amount");
        if (!java.util.Objects.equals(newRemark, original.getRemark())) changed.add("remark");

        original.setOccurredAt(newAt);
        original.setAmount(newAmount);
        AstCashAccount account = accountMapper.selectById(original.getCashAccountId());
        boolean cny = account == null || "CNY".equalsIgnoreCase(account.getCurrency());
        FxRateService.ResolvedFx fx = cny ? null
                : fxRateService.resolveAndApply(original.getCurrency(), LocalDate.from(newAt), LocalDateTime.now());
        original.setFxRate(fx == null ? BigDecimal.ONE : fx.rate());
        original.setFxRateDate(fx == null ? null : fx.sourceDate());
        original.setFxRateMode(fx == null ? "EXACT" : fx.mode());
        var cash = state.cash().get(original.getCashAccountId());
        original.setCashBalanceAfter(cash == null ? BigDecimal.ZERO : cash.balance);
        original.setRemark(newRemark);
        original.setRevisionNo(original.getRevisionNo() + 1);
        cashFlowMapper.updateById(original);

        AstTradeRevision revision = new AstTradeRevision();
        revision.setUserId(userId);
        revision.setSubjectType("CASH_FLOW");
        revision.setSubjectId(original.getId());
        revision.setRevisionNo(original.getRevisionNo());
        revision.setAction("AMEND");
        revision.setBeforeJson(beforeJson);
        revision.setAfterJson(writeJson(original));
        revision.setChangedFields(String.join(",", changed));
        revision.setReason(command.reason());
        revision.setBatchId(batchId);
        revision.setOperatorId(userId);
        revisionMapper.insert(revision);
        return original;
    }

    /** 059：红冲交易 = 追加反向行 + 原行作废；两行均退出有效集，留痕可查。 */
    private Object persistReverseTrade(long userId, long batchId, Long targetId,
                                       LedgerCalculationService.ReplayResult state) {
        AstTrade original = tradeMapper.selectById(targetId);
        AstTrade reverse = new AstTrade();
        reverse.setUserId(userId);
        reverse.setAssetId(original.getAssetId());
        reverse.setCashAccountId(original.getCashAccountId());
        reverse.setSide(switch (original.getSide()) {
            case "BUY" -> "REVERSE_SELL";
            case "OPEN" -> "REVERSE_OPEN";
            default -> "REVERSE_BUY";
        });
        reverse.setQty(original.getQty());
        reverse.setPrice(original.getPrice());
        reverse.setFee(original.getFee());
        reverse.setAmount(original.getAmount().negate());
        reverse.setRealizedPnl(original.getRealizedPnl() == null ? null : original.getRealizedPnl().negate());
        reverse.setAvgCostAfter(original.getAvgCostAfter());
        reverse.setCostBasisAfter(original.getCostBasisAfter());
        reverse.setRealizedPnlAfter(original.getRealizedPnlAfter());
        reverse.setCostDelta(original.getCostDelta().negate());
        reverse.setFxRate(original.getFxRate());
        reverse.setFxRateDate(original.getFxRateDate());
        reverse.setFxRateMode(original.getFxRateMode());
        var cash = state.cash().get(original.getCashAccountId());
        reverse.setCashBalanceAfter(cash == null ? BigDecimal.ZERO : cash.balance);
        reverse.setOriginBatchId(batchId);
        reverse.setBatchEntryNo(1);
        reverse.setTradedAt(original.getTradedAt());
        reverse.setRemark(original.getRemark());
        reverse.setRevisionNo(0);
        reverse.setReverseOf(original.getId());
        tradeMapper.insert(reverse);
        original.setVoidedAt(LocalDateTime.now());
        original.setUpdatedAt(LocalDateTime.now());
        tradeMapper.updateById(original);
        return reverse;
    }

    /** 060：红冲出入金 = 追加反向行 + 原行作废；只改目标账户及受影响历史。 */
    private Object persistReverseCashFlow(long userId, long batchId, Long targetId,
                                          LedgerCalculationService.ReplayResult state) {
        AstCashFlow original = cashFlowMapper.selectById(targetId);
        AstCashFlow reverse = new AstCashFlow();
        reverse.setUserId(userId);
        reverse.setCashAccountId(original.getCashAccountId());
        reverse.setType("DEPOSIT".equals(original.getType()) ? "WITHDRAW" : "DEPOSIT");
        reverse.setAmount(original.getAmount());
        reverse.setCurrency(original.getCurrency());
        reverse.setFxRate(original.getFxRate());
        reverse.setFxRateDate(original.getFxRateDate());
        reverse.setFxRateMode(original.getFxRateMode());
        var cash = state.cash().get(original.getCashAccountId());
        reverse.setCashBalanceAfter(cash == null ? BigDecimal.ZERO : cash.balance);
        reverse.setOriginBatchId(batchId);
        reverse.setBatchEntryNo(1);
        reverse.setOccurredAt(original.getOccurredAt());
        reverse.setRevisionNo(0);
        reverse.setReverseOf(original.getId());
        reverse.setRemark(original.getRemark());
        cashFlowMapper.insert(reverse);
        original.setVoidedAt(LocalDateTime.now());
        cashFlowMapper.updateById(original);
        return reverse;
    }

    private List<LedgerCalculationService.LedgerEvent> toEvents(long userId,
                                                                List<AstCashAccount> accounts) {
        List<LedgerCalculationService.LedgerEvent> events = new ArrayList<>();
        for (AstCashAccount account : accounts) {
            events.add(new LedgerCalculationService.LedgerEvent("OPENING", account.getId(), account.getOpenedAt(),
                    "OPEN", null, account.getId(), account.getOpeningBalance(), null, null, null, null, 0));
        }
        // 064：有效校准锚点参与重放；被撤销的校准恢复为上一锚点或期初状态。
        for (AstLedgerBaseline baseline : effectiveBaselines()) {
            Map<?, ?> after = baseline.getAfterJson() == null
                    ? Map.of() : readJson(baseline.getAfterJson(), Map.class);
            if ("CASH".equals(baseline.getSubjectType())) {
                events.add(new LedgerCalculationService.LedgerEvent("CASH_ANCHOR", baseline.getId(),
                        baseline.getBaselineAt(), "ANCHOR", null, baseline.getSubjectId(), null,
                        toDecimal(after.get("balance")), null, null, null, 100 + baseline.getId()));
            } else {
                events.add(new LedgerCalculationService.LedgerEvent("POSITION_ANCHOR", baseline.getId(),
                        baseline.getBaselineAt(), "ANCHOR", baseline.getSubjectId(), null,
                        toDecimal(after.get("qty")), toDecimal(after.get("avgCost")), null, null, null,
                        100 + baseline.getId()));
            }
        }
        for (AstTrade row : tradeMapper.selectList(new QueryWrapper<AstTrade>().orderByAsc("traded_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent("TRADE", row.getId(), row.getTradedAt(), row.getSide(),
                    row.getAssetId(), row.getCashAccountId(), row.getQty(), row.getPrice(), row.getFee(),
                    row.getReverseOf(), row.getVoidedAt(), row.getId()));
        }
        for (AstCashFlow row : cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>().orderByAsc("occurred_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent("CASH_FLOW", row.getId(), row.getOccurredAt(), row.getType(),
                    null, row.getCashAccountId(), row.getAmount(), null, null,
                    row.getReverseOf(), row.getVoidedAt(), row.getId()));
        }
        return events;
    }

    /** 有效校准锚点：未撤销的 CALIBRATE 行，按 (baseline_at, id) 升序。 */
    public List<AstLedgerBaseline> effectiveBaselines() {
        List<AstLedgerBaseline> all = baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "CALIBRATE").orderByAsc("baseline_at").orderByAsc("id"));
        if (all.isEmpty()) {
            return all;
        }
        Set<Long> reverted = baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "REVERT").isNotNull("revert_of_batch_id"))
                .stream().map(AstLedgerBaseline::getRevertOfBatchId)
                .collect(java.util.stream.Collectors.toSet());
        List<AstLedgerBaseline> result = new ArrayList<>();
        for (AstLedgerBaseline baseline : all) {
            if (!reverted.contains(baseline.getBatchId())) {
                result.add(baseline);
            }
        }
        return result;
    }

    private LocalDateTime latestAnchorAt(String subjectType, Long subjectId) {
        List<AstLedgerBaseline> anchors = effectiveBaselines().stream()
                .filter(item -> subjectType.equals(item.getSubjectType()) && subjectId.equals(item.getSubjectId()))
                .toList();
        return anchors.isEmpty() ? null : anchors.get(anchors.size() - 1).getBaselineAt();
    }

    private static BigDecimal toDecimal(Object value) {
        return value == null ? null : new BigDecimal(String.valueOf(value));
    }

    private List<String> collectRequiredMarketData(Workspace workspace,
                                                   LedgerWriteRequest request,
                                                   boolean allowFetch) {
        List<String> missing = new ArrayList<>();
        List<Long> assetIds = new ArrayList<>();
        if (request.trade() != null) {
            assetIds.add(request.trade().assetId());
        } else if (request.entries() != null) {
            request.entries().stream().filter(entry -> "TRADE".equals(entry.type()))
                    .forEach(entry -> assetIds.add(entry.assetId()));
        } else if ("REVERSE_TRADE".equals(request.operation()) && request.targetId() != null) {
            AstTrade row = tradeMapper.selectById(request.targetId());
            if (row != null) assetIds.add(row.getAssetId());
        } else if ("AMEND_TRADE".equals(request.operation()) && request.amendTrade() != null) {
            AstTrade row = tradeMapper.selectById(request.amendTrade().targetId());
            if (row != null) assetIds.add(row.getAssetId());
        }
        if (assetIds.isEmpty()) {
            return missing;
        }
        LocalDateTime at = workspace.impactFrom();
        for (Long assetId : assetIds) {
            AstAsset asset = workspace.assets.stream().filter(item -> item.getId().equals(assetId)).findFirst().orElse(null);
            if (asset == null || asset.getQuantity().signum() <= 0) {
                continue;
            }
            try {
                priceService.resolve(asset.getMarketCode(), asset.getClassCode(), asset.getSymbol(),
                        asset.getCurrency(), at, allowFetch);
            } catch (BizException error) {
                // 有对应小时 K 线时由 PriceService 直接返回；没有时按业务要求不再拦截。
                if (error.bizCode() != BizCode.MARKET_DATA_INCOMPLETE) {
                    throw error;
                }
            }
        }
        return missing;
    }

    private void materializeTradePriceFallbacks(Workspace workspace) {
        for (LedgerCalculationService.LedgerEvent event : workspace.candidateEvents()) {
            if (!LedgerCalculationService.LedgerEvent.TRADE.equals(event.source())
                    || event.assetId() == null || event.price() == null
                    || event.quantity() == null || event.quantity().signum() <= 0) {
                continue;
            }
            AstAsset asset = workspace.assets.stream()
                    .filter(item -> item.getId().equals(event.assetId()))
                    .findFirst().orElse(null);
            if (asset == null) {
                continue;
            }
            priceService.resolveForTrade(asset.getMarketCode(), asset.getClassCode(), asset.getSymbol(),
                    asset.getCurrency(), event.occurredAt(), event.price());
        }
    }

    private Map<String, BigDecimal> resolveFx(List<AstCashAccount> accounts, LocalDateTime at) {
        Map<String, BigDecimal> result = new LinkedHashMap<>();
        result.put("CNY", BigDecimal.ONE);
        for (AstCashAccount account : accounts) {
            String currency = account.getCurrency().toUpperCase();
            if (!result.containsKey(currency)) {
                result.put(currency, fxRateService.resolve(currency, LocalDate.from(at)).rate());
            }
        }
        return result;
    }

    private void checkTradingSession(AstAsset asset, LocalDateTime at) {
        var offset = java.time.ZoneId.systemDefault().getRules().getOffset(at);
        var session = sessionRegistry.resolve(asset.getMarketCode(), asset.getClassCode(),
                at.toInstant(offset));
        if (!session.open()) {
            throw new BizException(BizCode.SESSION_INVALID, "不在交易时段");
        }
    }

    private void validateCommand(LocalDateTime at, String side, BigDecimal qty, BigDecimal price, BigDecimal fee) {
        if (at == null || at.isAfter(LocalDateTime.now())) {
            throw new BizException(BizCode.PARAM_INVALID, "tradedAt 必须为当前或历史时间");
        }
        if (!"BUY".equals(side) && !"SELL".equals(side) && !"OPEN".equals(side)) {
            throw new BizException(BizCode.PARAM_INVALID, "side 仅支持 BUY/SELL/OPEN");
        }
        if (qty == null || qty.signum() <= 0 || price == null || price.signum() <= 0
                || fee == null || fee.signum() < 0) {
            throw new BizException(BizCode.PARAM_INVALID, "qty/price/fee 不合法");
        }
    }

    private AstAsset owned(List<AstAsset> assets, Long id) {
        AstAsset asset = id == null ? null : assets.stream().filter(item -> item.getId().equals(id)).findFirst().orElse(null);
        if (asset == null || !"ACTIVE".equals(asset.getStatus())) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        return asset;
    }

    private AstCashAccount ownedAccount(List<AstCashAccount> accounts, Long id) {
        AstCashAccount account = id == null ? null : accounts.stream().filter(item -> item.getId().equals(id)).findFirst().orElse(null);
        if (account == null || !"ACTIVE".equals(account.getStatus())) {
            throw new BizException(BizCode.NOT_FOUND, "现金账户不存在");
        }
        return account;
    }

    private void validateOperation(LedgerWriteRequest request) {
        if (request == null || request.operation() == null || !OPERATIONS.contains(request.operation())) {
            throw new BizException(BizCode.PARAM_INVALID, "operation 不支持");
        }
        if (request.idempotencyKey() == null || request.idempotencyKey().isBlank()) {
            throw new BizException(BizCode.PARAM_INVALID, "idempotencyKey 必填");
        }
        byte[] keyBytes = request.idempotencyKey().getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 1 || keyBytes.length > 64) {
            throw new BizException(BizCode.PARAM_INVALID, "idempotencyKey 长度须为 1～64 字节");
        }
        for (byte item : keyBytes) {
            if (item < 0x21 || item > 0x7E) {
                throw new BizException(BizCode.PARAM_INVALID, "idempotencyKey 仅允许可打印 ASCII");
            }
        }
    }

    private List<LedgerCalculationService.LedgerEvent> mergeEvents(
            List<LedgerCalculationService.LedgerEvent> historical,
            List<LedgerCalculationService.LedgerEvent> candidates) {
        List<LedgerCalculationService.LedgerEvent> all = new ArrayList<>(historical);
        all.addAll(candidates);
        return all;
    }

    private byte[] idempotencyKey(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    public Object readJson(String value) {
        return readJson(value, Object.class);
    }

    @SuppressWarnings("unchecked")
    private <T> T readJson(String value, Class<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (Exception e) {
            throw new IllegalStateException("JSON deserialization failed", e);
        }
    }
}
