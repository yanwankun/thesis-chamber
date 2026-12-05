package org.chamber.app.ledger;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.chamber.dao.asset.AstAsset;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.domain.shared.context.TenantContext;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;

/**
 * 054～060：账本写命令入口。
 * 单笔影响 ≤1 个财务日且受影响有效流水 ≤50 条时同步发布返回 200，否则登记 PENDING 批次返回 202；
 * 批量固定 202（§4.3.4-E）。校准在 {@link CalibrationService}。
 */
@Service
public class LedgerCommandService {
    /** §5.13.5 同步发布阈值：受影响有效流水条数。 */
    static final int SYNC_MAX_AFFECTED = 50;

    private final LedgerPublishService publishService;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;

    public LedgerCommandService(LedgerPublishService publishService,
                                AstTradeMapper tradeMapper,
                                AstCashFlowMapper cashFlowMapper) {
        this.publishService = publishService;
        this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper;
    }

    /** 055：记一笔交易。 */
    @Transactional
    public Map<String, Object> submitTrade(String idempotencyKey, LedgerPublishService.TradeCommand command) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "TRADE", idempotencyKey, command, null, null, null, null, null, null, null);
        return publishOrEnqueue(request, outcome -> {
            AstTrade row = firstRow(outcome, AstTrade.class);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tradeId", row == null ? null : row.getId());
            data.put("avgCostAfter", row == null ? null : qty6(row.getAvgCostAfter()));
            data.put("realizedPnl", row == null || row.getRealizedPnl() == null
                    ? null : money(row.getRealizedPnl()));
            data.put("cashBalanceAfter", row == null ? null : money(row.getCashBalanceAfter()));
            return data;
        });
    }

    /** 054：记一笔出入金。 */
    @Transactional
    public Map<String, Object> submitCashFlow(String idempotencyKey, LedgerPublishService.CashFlowCommand command) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "CASH_FLOW", idempotencyKey, null, command, null, null, null, null, null, null);
        return publishOrEnqueue(request, outcome -> {
            AstCashFlow row = firstRow(outcome, AstCashFlow.class);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("cashFlowId", row == null ? null : row.getId());
            data.put("cashBalanceAfter", row == null ? null : money(row.getCashBalanceAfter()));
            return data;
        });
    }

    /** 057：更正交易。 */
    @Transactional
    public Map<String, Object> amendTrade(String idempotencyKey, LedgerPublishService.AmendTradeCommand command) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "AMEND_TRADE", idempotencyKey, null, null, command, null, null,
                command == null ? null : command.targetId(), command == null ? null : command.reason(),
                command == null ? null : command.ifMatch());
        return publishOrEnqueue(request, outcome -> {
            AstTrade row = firstRow(outcome, AstTrade.class);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tradeId", command == null ? null : command.targetId());
            data.put("revisionNo", row == null ? null : row.getRevisionNo());
            return data;
        });
    }

    /** 058：更正出入金。 */
    @Transactional
    public Map<String, Object> amendCashFlow(String idempotencyKey,
                                             LedgerPublishService.AmendCashFlowCommand command) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "AMEND_CASH_FLOW", idempotencyKey, null, null, null, command, null,
                command == null ? null : command.targetId(), command == null ? null : command.reason(),
                command == null ? null : command.ifMatch());
        return publishOrEnqueue(request, outcome -> {
            AstCashFlow row = firstRow(outcome, AstCashFlow.class);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("cashFlowId", command == null ? null : command.targetId());
            data.put("revisionNo", row == null ? null : row.getRevisionNo());
            return data;
        });
    }

    /** 059：撤销交易。 */
    @Transactional
    public Map<String, Object> reverseTrade(String idempotencyKey, long tradeId, String reason) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "REVERSE_TRADE", idempotencyKey, null, null, null, null, null, tradeId, reason, null);
        return publishOrEnqueue(request, outcome -> {
            AstTrade row = firstRow(outcome, AstTrade.class);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tradeId", tradeId);
            data.put("reverseTradeId", row == null ? null : row.getId());
            return data;
        });
    }

    /** 060：撤销出入金。 */
    @Transactional
    public Map<String, Object> reverseCashFlow(String idempotencyKey, long cashFlowId, String reason) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "REVERSE_CASH_FLOW", idempotencyKey, null, null, null, null, null, cashFlowId, reason, null);
        return publishOrEnqueue(request, outcome -> {
            AstCashFlow row = firstRow(outcome, AstCashFlow.class);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("cashFlowId", cashFlowId);
            data.put("reverseCashFlowId", row == null ? null : row.getId());
            return data;
        });
    }

    /** 056：批量补录，固定 202。 */
    @Transactional
    public Map<String, Object> submitBatch(String idempotencyKey, java.util.List<LedgerPublishService.BatchEntry> entries) {
        LedgerPublishService.LedgerWriteRequest request = new LedgerPublishService.LedgerWriteRequest(
                "BATCH", idempotencyKey, null, null, null, null, entries, null, null, null);
        AstLedgerBatch batch = publishService.enqueue(request);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("batchId", batch.getId());
        data.put("recomputeStatus", published(batch) ? "PUBLISHED" : "PENDING");
        return data;
    }

    private interface ResponseBuilder {
        Map<String, Object> build(LedgerPublishService.PublishOutcome outcome);
    }

    private Map<String, Object> publishOrEnqueue(LedgerPublishService.LedgerWriteRequest request,
                                                 ResponseBuilder builder) {
        LocalDateTime impactFrom = estimateImpactFrom(request);
        boolean sync = impactFrom == null || countAffected(impactFrom) <= SYNC_MAX_AFFECTED;
        if (sync) {
            LedgerPublishService.PublishOutcome outcome = publishService.publishAndReturn(request);
            Map<String, Object> data = builder.build(outcome);
            data.put("batchId", outcome.batch().getId());
            data.put("recomputeStatus", "PUBLISHED");
            data.put("ledgerVersion", outcome.batch().getPublishedVersion());
            return data;
        }
        AstLedgerBatch batch = publishService.enqueue(request);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("batchId", batch.getId());
        data.put("recomputeStatus", published(batch) ? "PUBLISHED" : "PENDING");
        return data;
    }

    private boolean published(AstLedgerBatch batch) {
        return batch != null && "PUBLISHED".equals(batch.getState());
    }

    private <T> T firstRow(LedgerPublishService.PublishOutcome outcome, Class<T> type) {
        return outcome.rows().stream().filter(type::isInstance).findFirst().map(type::cast).orElse(null);
    }

    /** 受影响有效流水估算：impactFrom 之后的交易与出入金（含本次候选）。 */
    private long countAffected(LocalDateTime impactFrom) {
        long trades = tradeMapper.selectCount(new QueryWrapper<AstTrade>()
                .ge("traded_at", impactFrom).isNull("voided_at").isNull("reverse_of"));
        long flows = cashFlowMapper.selectCount(new QueryWrapper<AstCashFlow>()
                .ge("occurred_at", impactFrom).isNull("voided_at").isNull("reverse_of"));
        return trades + flows;
    }

    private LocalDateTime estimateImpactFrom(LedgerPublishService.LedgerWriteRequest request) {
        if (request.trade() != null) {
            return request.trade().tradedAt();
        }
        if (request.cashFlow() != null) {
            return request.cashFlow().occurredAt();
        }
        if (request.amendTrade() != null) {
            AstTrade original = tradeMapper.selectById(request.amendTrade().targetId());
            return original == null ? LocalDateTime.now() : earlier(
                    original.getTradedAt(), request.amendTrade().tradedAt());
        }
        if (request.amendCashFlow() != null) {
            AstCashFlow original = cashFlowMapper.selectById(request.amendCashFlow().targetId());
            return original == null ? LocalDateTime.now() : earlier(
                    original.getOccurredAt(), request.amendCashFlow().occurredAt());
        }
        if ("REVERSE_TRADE".equals(request.operation()) && request.targetId() != null) {
            AstTrade original = tradeMapper.selectById(request.targetId());
            return original == null ? LocalDateTime.now() : original.getTradedAt();
        }
        if ("REVERSE_CASH_FLOW".equals(request.operation()) && request.targetId() != null) {
            AstCashFlow original = cashFlowMapper.selectById(request.targetId());
            return original == null ? LocalDateTime.now() : original.getOccurredAt();
        }
        return null;
    }

    private LocalDateTime earlier(LocalDateTime a, LocalDateTime b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isBefore(b) ? a : b;
    }

    private static String money(java.math.BigDecimal value) {
        return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String qty6(java.math.BigDecimal value) {
        return value == null ? null : value.setScale(6, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
