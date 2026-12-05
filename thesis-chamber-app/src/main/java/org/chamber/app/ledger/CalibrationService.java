package org.chamber.app.ledger;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstAssetMapper;
import org.chamber.dao.asset.AstCashAccountMapper;
import org.chamber.app.valuation.ValuationSnapshotService;
import org.chamber.domain.shared.context.TenantContext;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstLedgerBaseline;
import org.chamber.dao.ledger.AstLedgerBaselineMapper;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.dao.ledger.AstLedgerBatchMapper;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.dao.ledger.LedgerUserLockMapper;

/**
 * 063～065：校准上下文、提交校准与撤销最近校准。
 * 语义为"以实盘重开账"：锚点 = 校准当日 00:00（ledger_timezone），只重置所选主体。
 * 创建校准固定同步 200；撤销走幂等批次，重放失败保留原状态。
 */
@Service
public class CalibrationService {

    public record PositionInput(Long assetId, BigDecimal qty, BigDecimal avgCost) {}
    public record CashInput(Long cashAccountId, BigDecimal balance) {}
    public record CalibrateRequest(String reason, LocalDateTime baselineAt, String ifMatch,
                                   List<PositionInput> positions, List<CashInput> cashAccounts) {}

    private final LedgerPublishService publishService;
    private final AstLedgerBaselineMapper baselineMapper;
    private final AstLedgerBatchMapper batchMapper;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstAssetMapper assetMapper;
    private final AstCashAccountMapper accountMapper;
    private final LedgerUserLockMapper lockMapper;
    private final LedgerCalculationService calculator;
    private final ValuationSnapshotService snapshotService;
    private final ObjectMapper objectMapper;

    public CalibrationService(LedgerPublishService publishService,
                              AstLedgerBaselineMapper baselineMapper,
                              AstLedgerBatchMapper batchMapper,
                              AstTradeMapper tradeMapper,
                              AstCashFlowMapper cashFlowMapper,
                              AstAssetMapper assetMapper,
                              AstCashAccountMapper accountMapper,
                              LedgerUserLockMapper lockMapper,
                              LedgerCalculationService calculator,
                              ValuationSnapshotService snapshotService,
                              ObjectMapper objectMapper) {
        this.publishService = publishService;
        this.baselineMapper = baselineMapper;
        this.batchMapper = batchMapper;
        this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper;
        this.assetMapper = assetMapper;
        this.accountMapper = accountMapper;
        this.lockMapper = lockMapper;
        this.calculator = calculator;
        this.snapshotService = snapshotService;
        this.objectMapper = objectMapper;
    }

    /** 063：表单上下文。系统值 = 本次锚点（含既有同刻校准）生效后的仓位与余额。 */
    @Transactional(readOnly = true)
    public Map<String, Object> context() {
        long userId = TenantContext.requireUserId();
        LocalDateTime anchor = LocalDateTime.now().toLocalDate().atStartOfDay();
        LedgerPublishService.ReplayState replay = publishService.replayAt(anchor);
        long ledgerVersion = publishService.currentLedgerVersion();

        List<Map<String, Object>> positions = new ArrayList<>();
        for (AstAsset asset : replay.assets()) {
            if (!"ACTIVE".equals(asset.getStatus())) {
                continue;
            }
            var state = replay.state().assets().getOrDefault(asset.getId(),
                    new LedgerCalculationService.AssetPosition());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("assetId", asset.getId());
            row.put("symbol", asset.getSymbol());
            row.put("name", asset.getName());
            row.put("unit", unitOf(asset));
            row.put("currency", asset.getCurrency());
            row.put("quantity", qty(state.quantity));
            row.put("avgCost", state.quantity.signum() == 0 ? null : money(state.avgCost));
            positions.add(row);
        }
        List<Map<String, Object>> cashAccounts = new ArrayList<>();
        for (AstCashAccount account : replay.accounts()) {
            if (!"ACTIVE".equals(account.getStatus()) || account.getOpenedAt().isAfter(anchor)) {
                continue;
            }
            var state = replay.state().cash().get(account.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("cashAccountId", account.getId());
            row.put("accountName", account.getAccountName());
            row.put("currency", account.getCurrency());
            row.put("balance", money(state == null ? BigDecimal.ZERO : state.balance));
            cashAccounts.add(row);
        }

        // 上下文只提供候选数据；是否与当日后续记账冲突，由提交时按所选主体判断。
        String blockedCode = null;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ledgerVersion", String.valueOf(ledgerVersion));
        data.put("baselineAt", anchor);
        data.put("canCalibrate", blockedCode == null);
        data.put("blockedCode", blockedCode);
        data.put("positions", positions);
        data.put("cashAccounts", cashAccounts);
        return data;
    }

    /**
     * 校准只检查本次所选标的：存在有效交易（含买入、卖出，排除已撤销/反向行）时拒绝。
     * 其他标的或现金的当日记账不应连带冻结本次校准。
     */
    private boolean hasPositionDayConflict(long userId, LocalDateTime anchor,
                                           List<PositionInput> positions) {
        if (positions == null || positions.isEmpty()) {
            return false;
        }
        for (PositionInput input : positions) {
            if (input == null || input.assetId() == null) {
                continue;
            }
            boolean assetTraded = !tradeMapper.selectList(new QueryWrapper<AstTrade>()
                    .eq("user_id", userId)
                    .eq("asset_id", input.assetId())
                    .ge("traded_at", anchor)
                    .isNull("voided_at")
                    .isNull("reverse_of")).isEmpty();
            if (assetTraded) {
                return true;
            }
        }
        return false;
    }

    /**
     * 校准只检查本次所选现金账户：存在有效出入金，或当日开户且有正额期初资金时拒绝。
     * 已撤销/反向成对的流水不再影响账本，也不应阻塞校准。
     */
    private boolean hasCashDayConflict(long userId, LocalDateTime anchor,
                                       List<CashInput> cashAccounts) {
        if (cashAccounts == null || cashAccounts.isEmpty()) {
            return false;
        }
        for (CashInput input : cashAccounts) {
            if (input == null || input.cashAccountId() == null) {
                continue;
            }
            AstCashAccount account = accountMapper.selectById(input.cashAccountId());
            if (account == null || !"ACTIVE".equals(account.getStatus())) {
                continue;
            }
            if (account.getOpenedAt() != null && !account.getOpenedAt().isBefore(anchor)
                    && account.getOpeningBalance() != null
                    && account.getOpeningBalance().signum() > 0) {
                return true;
            }
            boolean flowExists = !cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                    .eq("user_id", userId)
                    .eq("cash_account_id", input.cashAccountId())
                    .ge("occurred_at", anchor)
                    .isNull("voided_at")
                    .isNull("reverse_of")).isEmpty();
            if (flowExists) {
                return true;
            }
        }
        return false;
    }

    /** 064：提交校准，固定同步 200。 */
    @Transactional
    public Map<String, Object> calibrate(String idempotencyKey, CalibrateRequest request) {
        long userId = TenantContext.requireUserId();
        if (request == null) {
            throw new BizException(BizCode.CALIBRATION_INVALID, "请求体不能为空");
        }
        if (request.baselineAt() != null) {
            throw new BizException(BizCode.CALIBRATION_INVALID, "baselineAt 只接受 null，服务端取当日 00:00");
        }
        validateCalibrationInputs(request);

        // 幂等：同键同体重放首次响应。
        AstLedgerBatch existing = idempotentBatch(userId, "CALIBRATE", idempotencyKey, request);
        if (existing != null) {
            return readResult(existing);
        }

        LocalDateTime anchor = LocalDateTime.now().toLocalDate().atStartOfDay();
        LedgerUserLockMapper.LedgerUserLock lock = lockMapper.lockForPublish(userId);
        if (lock == null) {
            throw new BizException(BizCode.NOT_FOUND, "用户不存在");
        }
        if (hasPositionDayConflict(userId, anchor, request.positions())) {
            throw new BizException(BizCode.CALIBRATION_DAY_CONFLICT,
                    "所选标的当日已有交易，不能校准或写入期初持仓");
        }
        if (hasCashDayConflict(userId, anchor, request.cashAccounts())) {
            throw new BizException(BizCode.CALIBRATION_DAY_CONFLICT,
                    "所选现金账户当日已有出入金，不能校准");
        }
        if (request.ifMatch() != null && !request.ifMatch().isBlank()
                && !request.ifMatch().replace("\"", "").equals(String.valueOf(lock.getLedgerVersion()))) {
            throw new BizException(BizCode.VERSION_CONFLICT, "校准基准已变化，请刷新表单");
        }

        LedgerPublishService.ReplayState before = publishService.replayAt(anchor);
        LocalDateTime now = LocalDateTime.now();

        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(userId);
        batch.setOperation("CALIBRATE");
        batch.setIdempotencyKey(idempotencyKey.getBytes(StandardCharsets.UTF_8));
        batch.setRequestHash(sha256(writeJson(request)));
        batch.setRequestBody(writeJson(request));
        batch.setInputVersion(lock.getLedgerVersion());
        batch.setState("PENDING");
        batch.setImpactFrom(anchor);
        batchMapper.insert(batch);

        List<Map<String, Object>> positionResults = new ArrayList<>();
        List<Map<String, Object>> cashResults = new ArrayList<>();
        if (request.positions() != null) {
            for (PositionInput input : request.positions()) {
                AstAsset asset = ownedAsset(userId, input.assetId());
                var beforeState = before.state().assets().getOrDefault(asset.getId(),
                        new LedgerCalculationService.AssetPosition());
                writeBaseline(userId, "POSITION", asset.getId(), anchor, batch.getId(),
                        Map.of("qty", qty(beforeState.quantity), "avgCost", beforeState.avgCost.toPlainString()),
                        Map.of("qty", qty(input.qty()), "avgCost",
                                input.avgCost() == null ? "0" : input.avgCost().toPlainString()),
                        request.reason());
                // 末态直接按实盘重置；后续流水在锚点之后继续生效。
                asset.setQuantity(input.qty());
                asset.setAvgCost(input.avgCost() == null ? BigDecimal.ZERO
                        : input.avgCost().setScale(6, RoundingMode.HALF_UP));
                asset.setCostBasis(input.qty().multiply(
                        input.avgCost() == null ? BigDecimal.ZERO : input.avgCost()));
                asset.setBaselineAt(anchor);
                asset.setBaselineQty(input.qty());
                asset.setBaselineAvgCost(asset.getAvgCost());
                assetMapper.updateById(asset);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("assetId", asset.getId());
                row.put("qtyBefore", qty(beforeState.quantity));
                row.put("qtyAfter", qty(input.qty()));
                row.put("avgCostBefore", beforeState.quantity.signum() == 0 ? null : money(beforeState.avgCost));
                row.put("avgCostAfter", input.avgCost() == null ? null : money(input.avgCost()));
                row.put("delta", qty(input.qty().subtract(beforeState.quantity)));
                positionResults.add(row);
            }
        }
        if (request.cashAccounts() != null) {
            for (CashInput input : request.cashAccounts()) {
                AstCashAccount account = ownedAccount(userId, input.cashAccountId());
                var beforeState = before.state().cash().get(account.getId());
                BigDecimal beforeBalance = beforeState == null ? BigDecimal.ZERO : beforeState.balance;
                writeBaseline(userId, "CASH", account.getId(), anchor, batch.getId(),
                        Map.of("balance", beforeBalance.toPlainString()),
                        Map.of("balance", input.balance().toPlainString()),
                        request.reason());
                account.setBalance(input.balance());
                account.setBaselineAt(anchor);
                account.setBaselineBalance(input.balance());
                accountMapper.updateById(account);

                Map<String, Object> row = new LinkedHashMap<>();
                row.put("cashAccountId", account.getId());
                row.put("balanceBefore", money(beforeBalance));
                row.put("balanceAfter", money(input.balance()));
                row.put("adjustment", money(input.balance().subtract(beforeBalance)));
                cashResults.add(row);
            }
        }

        // 校准后全量重放生成末态与快照（不含新候选流水）。
        LedgerPublishService.ReplayState after = publishService.replayAt(now);
        for (AstAsset asset : after.assets()) {
            var state = after.state().assets().get(asset.getId());
            if (state != null) {
                asset.setQuantity(state.quantity);
                asset.setAvgCost(state.avgCost.setScale(6, RoundingMode.HALF_UP));
                asset.setCostBasis(state.costBasis);
                asset.setRealizedPnl(state.realizedPnl);
                assetMapper.updateById(asset);
            }
        }
        for (AstCashAccount account : after.accounts()) {
            var state = after.state().cash().get(account.getId());
            if (state != null) {
                account.setBalance(state.balance);
                accountMapper.updateById(account);
            }
        }
        ValuationSnapshotService.SnapshotBundle snapshot = snapshotService.buildAndPublish(
                userId, batch.getId(), now, after.assets(), after.accounts(), List.of(), after.state());

        long publishedVersion = lock.getLedgerVersion() + 1;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchId", batch.getId());
        result.put("state", "PUBLISHED");
        result.put("ledgerVersion", publishedVersion);
        result.put("valuationId", snapshot.valuation().getId());
        result.put("reconcileStatus", snapshot.valuation().getReconcileStatus());
        batch.setState("PUBLISHED");
        batch.setPublishedVersion(publishedVersion);
        batch.setInitialHttpStatus(200);
        batch.setResultBody(writeJson(result));
        batchMapper.updateById(batch);
        if (lockMapper.incrementLedgerVersion(userId) != 1) {
            throw new BizException(BizCode.VERSION_CONFLICT, "发布版本更新失败");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("batchId", batch.getId());
        data.put("recomputeStatus", "PUBLISHED");
        data.put("ledgerVersion", String.valueOf(publishedVersion));
        data.put("baselineAt", anchor);
        data.put("positions", positionResults);
        data.put("cashAccounts", cashResults);
        data.put("frozenBefore", anchor);
        return data;
    }

    /** 065：撤销最近一次校准。失败（重放越界/缺行情）保留原状态。 */
    @Transactional
    public Map<String, Object> revert(long batchId, String idempotencyKey, String reason) {
        long userId = TenantContext.requireUserId();
        AstLedgerBatch existing = idempotentBatch(userId, "CALIBRATE_REVERT", idempotencyKey,
                Map.of("batchId", batchId, "reason", reason == null ? "" : reason));
        if (existing != null) {
            return readResult(existing);
        }
        AstLedgerBatch target = batchMapper.selectById(batchId);
        if (target == null || !"CALIBRATE".equals(target.getOperation())
                || !"PUBLISHED".equals(target.getState())) {
            throw new BizException(BizCode.NOT_FOUND, "校准批次不存在");
        }
        Set<Long> reverted = revertedBatchIds();
        if (reverted.contains(batchId)) {
            throw new BizException(BizCode.CALIBRATION_NOT_REVERTABLE, "该校准已撤销");
        }
        // 仅允许撤销最后提交的一笔校准。
        Long latest = latestCalibrateBatchId();
        if (latest == null || !latest.equals(batchId)) {
            throw new BizException(BizCode.CALIBRATION_NOT_REVERTABLE, "仅可撤销最近一笔校准");
        }

        LedgerUserLockMapper.LedgerUserLock lock = lockMapper.lockForPublish(userId);
        if (lock == null) {
            throw new BizException(BizCode.NOT_FOUND, "用户不存在");
        }
        LocalDateTime anchor = target.getImpactFrom() == null
                ? LocalDateTime.now().toLocalDate().atStartOfDay() : target.getImpactFrom();

        // 校验后续有效流水：剔除目标校准锚点重放至今，越界/缺输入时整次拒绝且保留原状态。
        try {
            publishService.replayAtExcludingBatch(LocalDateTime.now(), batchId);
        } catch (LedgerCalculationService.LedgerValidationException invalid) {
            String reasonText = invalid.getMessage() == null ? "" : invalid.getMessage();
            BizCode code = "现金余额不足".equals(reasonText) ? BizCode.CASH_INSUFFICIENT
                    : "卖出超持仓".equals(reasonText) ? BizCode.SELL_OVER_POSITION
                    : BizCode.CALIBRATION_INVALID;
            throw new BizException(code, "撤销校准失败：" + reasonText);
        }

        List<AstLedgerBaseline> targetBaselines = baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("batch_id", batchId).eq("action", "CALIBRATE"));

        LocalDateTime now = LocalDateTime.now();
        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(userId);
        batch.setOperation("CALIBRATE_REVERT");
        batch.setIdempotencyKey(idempotencyKey.getBytes(StandardCharsets.UTF_8));
        batch.setRequestHash(sha256(writeJson(Map.of("batchId", batchId, "reason", reason == null ? "" : reason))));
        batch.setRequestBody(writeJson(Map.of("batchId", batchId, "reason", reason == null ? "" : reason)));
        batch.setInputVersion(lock.getLedgerVersion());
        batch.setState("PENDING");
        batch.setImpactFrom(anchor);
        batchMapper.insert(batch);

        for (AstLedgerBaseline baseline : targetBaselines) {
            AstLedgerBaseline revertRow = new AstLedgerBaseline();
            revertRow.setUserId(userId);
            revertRow.setSubjectType(baseline.getSubjectType());
            revertRow.setSubjectId(baseline.getSubjectId());
            revertRow.setBaselineAt(baseline.getBaselineAt());
            revertRow.setAction("REVERT");
            revertRow.setBeforeJson(baseline.getAfterJson());
            revertRow.setAfterJson(baseline.getBeforeJson());
            revertRow.setReason(reason);
            revertRow.setBatchId(batch.getId());
            revertRow.setRevertOfBatchId(batchId);
            revertRow.setOperatorId(userId);
            baselineMapper.insert(revertRow);
        }

        // 恢复上一有效锚点（或期初）重放至今，刷新末态。
        LedgerPublishService.ReplayState after = publishService.replayAt(now);
        for (AstAsset asset : after.assets()) {
            var state = after.state().assets().get(asset.getId());
            if (state != null) {
                asset.setQuantity(state.quantity);
                asset.setAvgCost(state.avgCost.setScale(6, RoundingMode.HALF_UP));
                asset.setCostBasis(state.costBasis);
                asset.setRealizedPnl(state.realizedPnl);
                assetMapper.updateById(asset);
            }
        }
        for (AstCashAccount account : after.accounts()) {
            var state = after.state().cash().get(account.getId());
            if (state != null) {
                account.setBalance(state.balance);
                accountMapper.updateById(account);
            }
        }
        ValuationSnapshotService.SnapshotBundle snapshot = snapshotService.buildAndPublish(
                userId, batch.getId(), now, after.assets(), after.accounts(), List.of(), after.state());

        long publishedVersion = lock.getLedgerVersion() + 1;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchId", batch.getId());
        result.put("state", "PUBLISHED");
        result.put("ledgerVersion", publishedVersion);
        result.put("revertedBatchId", batchId);
        result.put("valuationId", snapshot.valuation().getId());
        batch.setState("PUBLISHED");
        batch.setPublishedVersion(publishedVersion);
        batch.setInitialHttpStatus(200);
        batch.setResultBody(writeJson(result));
        batchMapper.updateById(batch);
        if (lockMapper.incrementLedgerVersion(userId) != 1) {
            throw new BizException(BizCode.VERSION_CONFLICT, "发布版本更新失败");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("batchId", batch.getId());
        data.put("recomputeStatus", "PUBLISHED");
        data.put("ledgerVersion", String.valueOf(publishedVersion));
        data.put("revertedBatchId", batchId);
        data.put("baselineAt", anchor);
        return data;
    }

    private Long latestCalibrateBatchId() {
        List<AstLedgerBaseline> anchors = publishService.effectiveBaselines();
        return anchors.isEmpty() ? null : anchors.get(anchors.size() - 1).getBatchId();
    }

    private Set<Long> revertedBatchIds() {
        Set<Long> result = new HashSet<>();
        for (AstLedgerBaseline row : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "REVERT").isNotNull("revert_of_batch_id"))) {
            result.add(row.getRevertOfBatchId());
        }
        return result;
    }

    private AstLedgerBatch idempotentBatch(long userId, String operation, String key, Object request) {
        if (key == null || key.isBlank()) {
            throw new BizException(BizCode.PARAM_INVALID, "Idempotency-Key 必填");
        }
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 1 || keyBytes.length > 64) {
            throw new BizException(BizCode.PARAM_INVALID, "Idempotency-Key 长度须为 1～64 字节");
        }
        AstLedgerBatch existing = batchMapper.selectOne(new QueryWrapper<AstLedgerBatch>()
                .eq("operation", operation).eq("idempotency_key", keyBytes).last("LIMIT 1"));
        if (existing == null) {
            return null;
        }
        String hash = sha256(writeJson(request));
        if (!hash.equals(existing.getRequestHash())) {
            throw new BizException(BizCode.IDEMPOTENCY_CONFLICT, "幂等键已用于不同请求体");
        }
        return existing;
    }

    private void validateCalibrationInputs(CalibrateRequest request) {
        boolean hasPositions = request.positions() != null && !request.positions().isEmpty();
        boolean hasCash = request.cashAccounts() != null && !request.cashAccounts().isEmpty();
        if (!hasPositions && !hasCash) {
            throw new BizException(BizCode.CALIBRATION_INVALID, "positions 与 cashAccounts 至少一项非空");
        }
        Set<Long> seenAssets = new HashSet<>();
        Set<Long> seenAccounts = new HashSet<>();
        if (hasPositions) {
            for (PositionInput input : request.positions()) {
                if (input.assetId() == null || input.qty() == null || input.qty().signum() < 0
                        || input.qty().scale() > 6) {
                    throw new BizException(BizCode.CALIBRATION_INVALID, "qty ≥ 0 且精度 ≤ 6");
                }
                if (input.qty().signum() == 0 && input.avgCost() != null) {
                    throw new BizException(BizCode.CALIBRATION_INVALID, "qty = 0 时 avgCost 必须为 null");
                }
                if (input.qty().signum() > 0
                        && (input.avgCost() == null || input.avgCost().signum() <= 0)) {
                    throw new BizException(BizCode.CALIBRATION_INVALID, "qty > 0 时 avgCost 必须大于 0");
                }
                if (!seenAssets.add(input.assetId())) {
                    throw new BizException(BizCode.CALIBRATION_INVALID, "assetId 重复: " + input.assetId());
                }
            }
        }
        if (hasCash) {
            for (CashInput input : request.cashAccounts()) {
                if (input.cashAccountId() == null || input.balance() == null || input.balance().signum() < 0) {
                    throw new BizException(BizCode.CALIBRATION_INVALID, "balance ≥ 0");
                }
                if (!seenAccounts.add(input.cashAccountId())) {
                    throw new BizException(BizCode.CALIBRATION_INVALID,
                            "cashAccountId 重复: " + input.cashAccountId());
                }
            }
        }
    }

    private AstAsset ownedAsset(long userId, Long assetId) {
        AstAsset asset = assetId == null ? null : assetMapper.selectById(assetId);
        if (asset == null || !"ACTIVE".equals(asset.getStatus())) {
            throw new BizException(BizCode.NOT_FOUND, "资产不存在");
        }
        return asset;
    }

    private AstCashAccount ownedAccount(long userId, Long accountId) {
        AstCashAccount account = accountId == null ? null : accountMapper.selectById(accountId);
        if (account == null || !"ACTIVE".equals(account.getStatus())) {
            throw new BizException(BizCode.NOT_FOUND, "现金账户不存在");
        }
        return account;
    }

    private void writeBaseline(long userId, String subjectType, Long subjectId, LocalDateTime anchor,
                               long batchId, Map<String, ?> before, Map<String, ?> after, String reason) {
        AstLedgerBaseline row = new AstLedgerBaseline();
        row.setUserId(userId);
        row.setSubjectType(subjectType);
        row.setSubjectId(subjectId);
        row.setBaselineAt(anchor);
        row.setAction("CALIBRATE");
        row.setBeforeJson(writeJson(before));
        row.setAfterJson(writeJson(after));
        row.setReason(reason);
        row.setBatchId(batchId);
        row.setOperatorId(userId);
        baselineMapper.insert(row);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readResult(AstLedgerBatch batch) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchId", batch.getId());
        result.put("recomputeStatus", batch.getState());
        if (batch.getResultBody() != null) {
            try {
                result.putAll(objectMapper.readValue(batch.getResultBody(), Map.class));
            } catch (Exception ignored) {
                // 落库 JSON 兼容旧批次；缺字段时保留基础摘要。
            }
        }
        return result;
    }

    private String unitOf(AstAsset asset) {
        return switch (asset.getType() == null ? "" : asset.getType()) {
            case "STOCK" -> "股";
            case "GOLD" -> "克";
            case "CRYPTO" -> "个";
            default -> "份";
        };
    }

    private static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String qty(BigDecimal value) {
        return value == null ? "0.000000" : value.setScale(6, RoundingMode.HALF_UP).toPlainString();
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
}
