package org.chamber.app.asset;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import org.chamber.app.fx.FxRateService;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.ledger.AstCashFlow;
import org.chamber.dao.ledger.AstCashFlowMapper;
import org.chamber.dao.ledger.AstLedgerBaseline;
import org.chamber.dao.ledger.AstLedgerBaselineMapper;
import org.chamber.dao.ledger.AstLedgerBatch;
import org.chamber.dao.ledger.AstLedgerBatchMapper;
import org.chamber.dao.ledger.AstTrade;
import org.chamber.dao.ledger.AstTradeMapper;
import org.chamber.app.ledger.LedgerCalculationService;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.domain.shared.context.TenantContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.asset.AstCashAccount;
import org.chamber.dao.asset.AstCashAccountMapper;

/**
 * 051～053/066：现金账户维护与单账户资金变动。
 * 账户名用户内唯一（4018 附 existingAccountId）；余额由账本发布事务维护，接口不可直改；
 * 日变动三段式 = 外部资金 + 交易结算 + 校准调整，并输出自校验式。
 */
@Service
public class CashAccountService {

    public record CreateRequest(String currency, String accountName, BigDecimal openingBalance,
                                LocalDateTime openedAt) {}

    public record UpdateRequest(String accountName, BigDecimal openingBalance, String status,
            Boolean locked, Boolean hidden) {}

    private final AstCashAccountMapper accountMapper;
    private final MktFxCurrencyMapper currencyMapper;
    private final FxRateService fxRateService;
    private final AstTradeMapper tradeMapper;
    private final AstCashFlowMapper cashFlowMapper;
    private final AstLedgerBaselineMapper baselineMapper;
    private final AstLedgerBatchMapper batchMapper;
    private final LedgerCalculationService calculator;
    private final ObjectMapper objectMapper;

    public CashAccountService(AstCashAccountMapper accountMapper,
                              MktFxCurrencyMapper currencyMapper,
                              FxRateService fxRateService,
                              AstTradeMapper tradeMapper,
                              AstCashFlowMapper cashFlowMapper,
                              AstLedgerBaselineMapper baselineMapper,
                              AstLedgerBatchMapper batchMapper,
                              LedgerCalculationService calculator,
                              ObjectMapper objectMapper) {
        this.accountMapper = accountMapper;
        this.currencyMapper = currencyMapper;
        this.fxRateService = fxRateService;
        this.tradeMapper = tradeMapper;
        this.cashFlowMapper = cashFlowMapper;
        this.baselineMapper = baselineMapper;
        this.batchMapper = batchMapper;
        this.calculator = calculator;
        this.objectMapper = objectMapper;
    }

    /** 051：新增账户。币种准入唯一判据 = mkt_fx_currency.enabled=1（含 CNY）。 */
    @Transactional
    public Map<String, Object> create(String idempotencyKey, CreateRequest request) {
        long userId = TenantContext.requireUserId();
        if (request == null || request.currency() == null || request.currency().isBlank()) {
            throw new BizException(BizCode.PARAM_INVALID, "currency 必填");
        }
        if (request.accountName() == null || request.accountName().isBlank()) {
            throw new BizException(BizCode.PARAM_INVALID, "accountName 必填");
        }
        String accountName = request.accountName().trim();
        if (accountName.length() > 32) {
            throw new BizException(BizCode.PARAM_INVALID, "accountName 最长 32 字符");
        }
        requirePrintableKey(idempotencyKey);

        String currency = request.currency().trim().toUpperCase();
        MktFxCurrency configured = currencyMapper.selectById(currency);
        if (configured == null || !configured.enabled()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "币种不支持或未启用: " + currency);
        }

        // 幂等：同键同体重放首次响应；异体 4015。重放检查须先于唯一性校验。
        AstLedgerBatch existingBatch = idempotentBatch(userId, "OPEN_ACCOUNT", idempotencyKey, request);
        if (existingBatch != null && existingBatch.getResultBody() != null) {
            try {
                return objectMapper.readValue(existingBatch.getResultBody(), Map.class);
            } catch (Exception ignored) {
                // 结果体损坏时按新开处理不安全，直接拒绝并要求换键。
                throw new BizException(BizCode.IDEMPOTENCY_CONFLICT, "幂等键结果不可恢复，请更换键重试");
            }
        }

        AstCashAccount existing = byName(userId, accountName);
        if (existing != null) {
            throw new BizException(BizCode.ACCOUNT_NAME_EXISTS, "同名现金账户已存在",
                    Map.of("existingAccountId", existing.getId()));
        }

        LocalDateTime openedAt = request.openedAt() == null ? LocalDateTime.now() : request.openedAt();
        if (openedAt.isAfter(LocalDateTime.now())) {
            throw new BizException(BizCode.PARAM_INVALID, "openedAt 必须为当前或历史时间");
        }
        BigDecimal opening = request.openingBalance() == null ? BigDecimal.ZERO : request.openingBalance();
        if (opening.signum() < 0) {
            throw new BizException(BizCode.PARAM_INVALID, "openingBalance ≥ 0");
        }
        // 开户汇率：外币且有初始资金时按生效时点解析并物化沿用行；缺失 4013。
        FxRateService.ResolvedFx fx = "CNY".equalsIgnoreCase(currency) || opening.signum() == 0
                ? null : fxRateService.resolveAndApply(currency, LocalDate.from(openedAt), LocalDateTime.now());

        AstCashAccount account = new AstCashAccount();
        account.setUserId(userId);
        account.setCurrency(currency);
        account.setAccountName(accountName);
        account.setBalance(opening);
        account.setOpeningBalance(opening);
        account.setOpenedAt(openedAt);
        account.setOpeningFxRate(fx == null ? null : fx.rate());
        account.setOpeningFxDate(fx == null ? null : fx.sourceDate());
        account.setAdjustment(BigDecimal.ZERO);
        account.setStatus("ACTIVE");
        try {
            accountMapper.insert(account);
        } catch (DuplicateKeyException e) {
            AstCashAccount concurrent = byName(userId, accountName);
            throw new BizException(BizCode.ACCOUNT_NAME_EXISTS, "同名现金账户已存在",
                    concurrent == null ? Map.of() : Map.of("existingAccountId", concurrent.getId()));
        }

        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(userId);
        batch.setOperation("OPEN_ACCOUNT");
        batch.setIdempotencyKey(idempotencyKey.getBytes(StandardCharsets.UTF_8));
        batch.setRequestHash(sha256(writeJson(request)));
        batch.setRequestBody(writeJson(request));
        batch.setInputVersion(0L);
        batch.setState("PUBLISHED");
        batch.setInitialHttpStatus(200);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", account.getId());
        batch.setResultBody(writeJson(result));
        batchMapper.insert(batch);

        return response(account, fx);
    }

    /** 052：账户列表。按币种序（mkt_fx_currency.sort_no）再按 id 升序；折算缺失返回 null。
     *  普通模式下完全过滤 hidden=true 账户；私密模式下返回全部。 */
    @Transactional(readOnly = true)
    public Map<String, Object> list() {
        boolean privacy = TenantContext.privacyMode();
        List<AstCashAccount> accounts = accountMapper.selectList(new QueryWrapper<AstCashAccount>()
                .orderByAsc("id"));
        if (!privacy) {
            List<AstCashAccount> visible = new ArrayList<>();
            for (AstCashAccount item : accounts) {
                if (!Boolean.TRUE.equals(item.getHidden())) {
                    visible.add(item);
                }
            }
            accounts = visible;
        }
        Map<String, Integer> sortNo = new LinkedHashMap<>();
        for (MktFxCurrency currency : currencyMapper.selectList(null)) {
            sortNo.put(currency.getCurrency(), currency.getSortNo() == null ? 999 : currency.getSortNo());
        }
        accounts.sort(java.util.Comparator
                .comparing((AstCashAccount item) -> sortNo.getOrDefault(item.getCurrency(), 999))
                .thenComparing(AstCashAccount::getId));
        LocalDateTime asOf = LocalDateTime.now();
        List<Map<String, Object>> items = new ArrayList<>();
        for (AstCashAccount account : accounts) {
            items.add(view(account, asOf));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("total", accounts.size());
        data.put("asOf", asOf);
        return data;
    }

    /** 053：编辑账户名 / 期初余额 / 状态；余额列由账本维护，不可直改。 */
    @Transactional
    public Map<String, Object> update(long id, UpdateRequest request) {
        AstCashAccount account = owned(id);
        // 隐藏/取消隐藏只允许在私密模式下进行（写入层校验，不只靠前端禁用）。
        boolean targetHidden = request.hidden() != null && request.hidden();
        boolean targetUnhide = request.hidden() != null && !request.hidden();
        if ((targetHidden || targetUnhide) && !TenantContext.privacyMode()) {
            throw new BizException(BizCode.FORBIDDEN, "隐藏状态变更须在私密模式下操作");
        }
        // 锁定状态变更在普通模式即可（锁定是保护动作，取消锁定也是显式操作）。
        if (request.locked() != null) {
            account.setLocked(request.locked());
        }
        if (request.hidden() != null) {
            account.setHidden(request.hidden());
        }
        if (request.accountName() != null && !request.accountName().isBlank()) {
            String accountName = request.accountName().trim();
            if (accountName.length() > 32) {
                throw new BizException(BizCode.PARAM_INVALID, "accountName 最长 32 字符");
            }
            AstCashAccount existing = byName(TenantContext.requireUserId(), accountName);
            if (existing != null && !existing.getId().equals(account.getId())) {
                throw new BizException(BizCode.ACCOUNT_NAME_EXISTS, "同名现金账户已存在",
                        Map.of("existingAccountId", existing.getId()));
            }
            account.setAccountName(accountName);
        }
        if (request.status() != null) {
            if (!"ACTIVE".equals(request.status()) && !"DISABLED".equals(request.status())) {
                throw new BizException(BizCode.PARAM_INVALID, "status 只支持 ACTIVE|DISABLED");
            }
            account.setStatus(request.status());
        }
        if (request.openingBalance() != null) {
            if (request.openingBalance().signum() < 0) {
                throw new BizException(BizCode.PARAM_INVALID, "openingBalance ≥ 0");
            }
            if (request.openingBalance().compareTo(account.getOpeningBalance()) != 0) {
                if (hasEffectiveFlows(account.getId())) {
                    throw new BizException(BizCode.FIELD_IMMUTABLE,
                            "已有流水的账户不可修改期初余额，请通过出入金或校准调整");
                }
                account.setOpeningBalance(request.openingBalance());
                account.setBalance(request.openingBalance());
            }
        }
        accountMapper.updateById(account);
        return view(account, LocalDateTime.now());
    }

    /** 066：单账户区间资金变动三段式与自校验。 */
    @Transactional(readOnly = true)
    public Map<String, Object> dailyFlow(long id, LocalDate from, LocalDate to) {
        AstCashAccount account = owned(id);
        if (from == null || to == null) {
            throw new BizException(BizCode.PARAM_INVALID, "from/to 必填");
        }
        if (from.isAfter(to)) {
            throw new BizException(BizCode.PARAM_INVALID, "from 不可晚于 to");
        }
        if (from.plusYears(1).isBefore(to)) {
            throw new BizException(BizCode.PARAM_INVALID, "区间跨度上限 1 年");
        }
        LocalDateTime left = from.atStartOfDay();
        LocalDateTime right = to.plusDays(1).atStartOfDay();

        List<LedgerCalculationService.LedgerEvent> events = accountEvents(account);
        BigDecimal openingBalance = balanceAt(events, account, left);
        boolean provisional = !to.isBefore(LocalDate.now());
        BigDecimal closingBalance = provisional
                ? orZero(account.getBalance())
                : balanceAt(events, account, right);

        List<AstCashFlow> flows = cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                .eq("cash_account_id", account.getId())
                .gt("occurred_at", left).le("occurred_at", right)
                .isNull("voided_at").isNull("reverse_of"));
        BigDecimal deposit = flows.stream().filter(row -> "DEPOSIT".equals(row.getType()))
                .map(AstCashFlow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal withdraw = flows.stream().filter(row -> "WITHDRAW".equals(row.getType()))
                .map(AstCashFlow::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean openedInWindow = account.getOpenedAt().isAfter(left)
                && !account.getOpenedAt().isAfter(right);
        BigDecimal openingFunding = openedInWindow ? orZero(account.getOpeningBalance()) : BigDecimal.ZERO;
        BigDecimal externalNet = deposit.add(openingFunding).subtract(withdraw);

        List<AstTrade> trades = tradeMapper.selectList(new QueryWrapper<AstTrade>()
                .eq("cash_account_id", account.getId())
                .gt("traded_at", left).le("traded_at", right)
                .isNull("voided_at").isNull("reverse_of"));
        BigDecimal buyOutflow = BigDecimal.ZERO;
        BigDecimal sellInflow = BigDecimal.ZERO;
        BigDecimal feeTotal = BigDecimal.ZERO;
        for (AstTrade trade : trades) {
            feeTotal = feeTotal.add(orZero(trade.getFee()));
            if ("BUY".equals(trade.getSide())) {
                buyOutflow = buyOutflow.add(trade.getAmount().add(orZero(trade.getFee())));
            } else if ("SELL".equals(trade.getSide())) {
                sellInflow = sellInflow.add(trade.getAmount().subtract(orZero(trade.getFee())));
            }
        }
        BigDecimal settleNet = sellInflow.subtract(buyOutflow);

        BigDecimal adjustment = calibrationAdjustment(account.getId(), left, right);
        BigDecimal change = closingBalance.subtract(openingBalance);
        BigDecimal diff = externalNet.add(settleNet).add(adjustment).subtract(change)
                .setScale(2, RoundingMode.HALF_UP);
        boolean passed = diff.signum() == 0;

        FxRateService.ResolvedFx fx = null;
        BigDecimal closingCny = null;
        try {
            fx = "CNY".equalsIgnoreCase(account.getCurrency())
                    ? null : fxRateService.resolve(account.getCurrency(), to);
            closingCny = fx == null ? closingBalance.setScale(2, RoundingMode.HALF_UP)
                    : closingBalance.multiply(fx.rate()).setScale(2, RoundingMode.HALF_UP);
        } catch (BizException missing) {
            // 缺汇率时 closingBalanceCny = null，不得用 1:1 顶替。
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accountId", account.getId());
        data.put("accountName", account.getAccountName());
        data.put("currency", account.getCurrency());
        data.put("from", from);
        data.put("to", to);
        data.put("provisional", provisional);
        data.put("external", Map.of(
                "deposit", money(deposit), "withdraw", money(withdraw),
                "openingFunding", money(openingFunding), "net", money(externalNet)));
        data.put("settle", Map.of(
                "buyOutflow", money(buyOutflow), "sellInflow", money(sellInflow),
                "feeTotal", money(feeTotal), "net", money(settleNet)));
        data.put("openingBalance", money(openingBalance));
        data.put("adjustment", money(adjustment));
        data.put("closingBalance", money(closingBalance));
        data.put("change", money(change));
        data.put("check", Map.of(
                "passed", passed,
                "expr", money(externalNet) + " + " + money(settleNet) + " + " + money(adjustment)
                        + " = " + money(change),
                "diff", money(diff)));
        data.put("fxRateToCny", fx == null ? (closingCny == null ? null : BigDecimal.ONE) : fx.rate());
        data.put("fxRateDate", fx == null ? null : fx.sourceDate());
        data.put("fxRateMode", fx == null ? (closingCny == null ? null : "EXACT") : fx.mode());
        data.put("closingBalanceCny", closingCny == null ? null : closingCny.toPlainString());
        return data;
    }

    private List<LedgerCalculationService.LedgerEvent> accountEvents(AstCashAccount account) {
        List<LedgerCalculationService.LedgerEvent> events = new ArrayList<>();
        events.add(new LedgerCalculationService.LedgerEvent("OPENING", account.getId(), account.getOpenedAt(),
                "OPEN", null, account.getId(), account.getOpeningBalance(), null, null, null, null, 0));
        Set<Long> reverted = new java.util.HashSet<>();
        for (AstLedgerBaseline row : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "REVERT").isNotNull("revert_of_batch_id"))) {
            reverted.add(row.getRevertOfBatchId());
        }
        for (AstLedgerBaseline baseline : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("subject_type", "CASH").eq("subject_id", account.getId())
                .eq("action", "CALIBRATE").orderByAsc("baseline_at").orderByAsc("id"))) {
            if (reverted.contains(baseline.getBatchId())) {
                continue;
            }
            BigDecimal balance = readDecimalField(baseline.getAfterJson(), "balance");
            if (balance != null) {
                events.add(new LedgerCalculationService.LedgerEvent("CASH_ANCHOR", baseline.getId(),
                        baseline.getBaselineAt(), "ANCHOR", null, account.getId(), null, balance,
                        null, null, null, 100 + baseline.getId()));
            }
        }
        for (AstTrade trade : tradeMapper.selectList(new QueryWrapper<AstTrade>()
                .eq("cash_account_id", account.getId()).orderByAsc("traded_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent("TRADE", trade.getId(), trade.getTradedAt(),
                    trade.getSide(), trade.getAssetId(), trade.getCashAccountId(), trade.getQty(),
                    trade.getPrice(), trade.getFee(), trade.getReverseOf(), trade.getVoidedAt(), trade.getId()));
        }
        for (AstCashFlow flow : cashFlowMapper.selectList(new QueryWrapper<AstCashFlow>()
                .eq("cash_account_id", account.getId()).orderByAsc("occurred_at").orderByAsc("id"))) {
            events.add(new LedgerCalculationService.LedgerEvent("CASH_FLOW", flow.getId(), flow.getOccurredAt(),
                    flow.getType(), null, flow.getCashAccountId(), flow.getAmount(), null, null,
                    flow.getReverseOf(), flow.getVoidedAt(), flow.getId()));
        }
        return events;
    }

    /** 余额口径：单账户事件集重放至 at（含该时点）。 */
    private BigDecimal balanceAt(List<LedgerCalculationService.LedgerEvent> events,
                                 AstCashAccount account, LocalDateTime at) {
        List<LedgerCalculationService.LedgerEvent> truncated = events.stream()
                .filter(event -> !event.occurredAt().isAfter(at)).toList();
        LedgerCalculationService.ReplayResult state = calculator.replay(truncated,
                Map.of(account.getId(), account.getOpeningBalance()),
                Map.of(account.getId(), account.getOpenedAt()), Map.of());
        var position = state.cash().get(account.getId());
        return position == null ? BigDecimal.ZERO : position.balance;
    }

    private BigDecimal calibrationAdjustment(Long accountId, LocalDateTime left, LocalDateTime right) {
        Set<Long> reverted = new java.util.HashSet<>();
        for (AstLedgerBaseline row : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("action", "REVERT").isNotNull("revert_of_batch_id"))) {
            reverted.add(row.getRevertOfBatchId());
        }
        BigDecimal adjustment = BigDecimal.ZERO;
        for (AstLedgerBaseline baseline : baselineMapper.selectList(new QueryWrapper<AstLedgerBaseline>()
                .eq("subject_type", "CASH").eq("subject_id", accountId)
                .eq("action", "CALIBRATE").orderByAsc("baseline_at"))) {
            if (reverted.contains(baseline.getBatchId())
                    || baseline.getBaselineAt().isBefore(left)
                    || baseline.getBaselineAt().isAfter(right)) {
                continue;
            }
            BigDecimal after = readDecimalField(baseline.getAfterJson(), "balance");
            BigDecimal before = readDecimalField(baseline.getBeforeJson(), "balance");
            if (after != null && before != null) {
                adjustment = adjustment.add(after.subtract(before));
            }
        }
        return adjustment;
    }

    private BigDecimal readDecimalField(String json, String field) {
        if (json == null) {
            return null;
        }
        try {
            Map<?, ?> parsed = objectMapper.readValue(json, Map.class);
            Object value = parsed.get(field);
            return value == null ? null : new BigDecimal(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }


    /**
     * 解锁转出：把指定金额从锁定账户转到另一个现金账户。
     * 绕过锁定校验的合法出账路径；目标账户可为锁定/隐藏/普通账户，但必须是同用户同币种。
     * 一次事务发布两条 ast_cash_flow（WITHDRAW + DEPOSIT），remark 标记来源，便于追踪。
     */
    @Transactional
    public Map<String, Object> unlockTransfer(String idempotencyKey,
                                              UnlockTransferRequest request) {
        long userId = TenantContext.requireUserId();
        // 私密模式约束：仅私密模式下允许对账户做写入操作。
        // 但解锁转出作为绕过锁定的显式操作，普通模式也允许使用（只要来源账户可见）。
        if (request == null || request.fromAccountId() == null
                || request.toAccountId() == null || request.amount() == null) {
            throw new BizException(BizCode.PARAM_INVALID, "fromAccountId/toAccountId/amount 必填");
        }
        if (request.amount().signum() <= 0) {
            throw new BizException(BizCode.PARAM_INVALID, "amount 必须 > 0");
        }
        requirePrintableKey(idempotencyKey);

        AstCashAccount from = owned(request.fromAccountId());
        AstCashAccount to = owned(request.toAccountId());
        if (Boolean.TRUE.equals(from.getHidden()) && !TenantContext.privacyMode()) {
            throw new BizException(BizCode.NOT_FOUND, "现金账户不存在");
        }
        if (Boolean.TRUE.equals(to.getHidden()) && !TenantContext.privacyMode()) {
            throw new BizException(BizCode.NOT_FOUND, "目标现金账户不存在");
        }
        if (!from.getCurrency().equalsIgnoreCase(to.getCurrency())) {
            throw new BizException(BizCode.PARAM_INVALID, "解锁转出要求同币种账户");
        }
        if (from.getBalance().compareTo(request.amount()) < 0) {
            throw new BizException(BizCode.CASH_INSUFFICIENT, "锁定账户余额不足");
        }
        String fromName = from.getAccountName();
        String toName = to.getAccountName();
        String remark = (request.remark() == null || request.remark().isBlank())
                ? "" : request.remark().trim();
        String outRemark = ("解锁转出 → " + toName + (remark.isEmpty() ? "" : " · " + remark));
        String inRemark = ("解锁转入 ← " + fromName + (remark.isEmpty() ? "" : " · " + remark));

        // 构造一笔批量：WITHDRAW from + DEPOSIT to，走现有发布管线保证原子性。
        AstLedgerBatch batch = new AstLedgerBatch();
        batch.setUserId(userId);
        batch.setOperation("UNLOCK_TRANSFER");
        batch.setIdempotencyKey(idempotencyKey.getBytes(StandardCharsets.UTF_8));
        batch.setRequestHash(sha256(writeJson(request)));
        batch.setState("PUBLISHED"); batch.setPublishedVersion(0L); batch.setInitialHttpStatus(200);
        
        batchMapper.insert(batch);

        // WITHDRAW
        AstCashFlow outFlow = new AstCashFlow();
        outFlow.setUserId(userId);
        outFlow.setCashAccountId(from.getId());
        outFlow.setType("WITHDRAW");
        outFlow.setAmount(request.amount());
        outFlow.setCurrency(from.getCurrency());
        outFlow.setFxRate(BigDecimal.ONE);
        outFlow.setFxRateMode("EXACT");
        outFlow.setCashBalanceAfter(from.getBalance().subtract(request.amount()));
        outFlow.setOriginBatchId(batch.getId());
        outFlow.setBatchEntryNo(1);
        outFlow.setOccurredAt(LocalDateTime.now());
        outFlow.setRemark(outRemark);
        cashFlowMapper.insert(outFlow);
        // DEPOSIT
        AstCashFlow inFlow = new AstCashFlow();
        inFlow.setUserId(userId);
        inFlow.setCashAccountId(to.getId());
        inFlow.setType("DEPOSIT");
        inFlow.setAmount(request.amount());
        inFlow.setCurrency(to.getCurrency());
        inFlow.setFxRate(BigDecimal.ONE);
        inFlow.setFxRateMode("EXACT");
        inFlow.setCashBalanceAfter(to.getBalance().add(request.amount()));
        inFlow.setOriginBatchId(batch.getId());
        inFlow.setBatchEntryNo(2);
        inFlow.setOccurredAt(LocalDateTime.now());
        inFlow.setRemark(inRemark);
        cashFlowMapper.insert(inFlow);

        // 更新两边余额（原币），并刷新批次状态。
        from.setBalance(from.getBalance().subtract(request.amount()));
        to.setBalance(to.getBalance().add(request.amount()));
        accountMapper.updateById(from);
        accountMapper.updateById(to);
        
        batchMapper.updateById(batch);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fromAccountId", from.getId());
        data.put("toAccountId", to.getId());
        data.put("amount", money(request.amount()));
        data.put("fromBalance", money(from.getBalance()));
        data.put("toBalance", money(to.getBalance()));
        return data;
    }

    public record UnlockTransferRequest(Long fromAccountId, Long toAccountId,
                                        BigDecimal amount, String remark) {}

    private boolean hasEffectiveFlows(Long accountId) {
        boolean trades = tradeMapper.selectCount(new QueryWrapper<AstTrade>()
                .eq("cash_account_id", accountId).isNull("voided_at")) > 0;
        boolean flows = cashFlowMapper.selectCount(new QueryWrapper<AstCashFlow>()
                .eq("cash_account_id", accountId).isNull("voided_at")) > 0;
        return trades || flows;
    }

    private AstCashAccount owned(long id) {
        AstCashAccount account = accountMapper.selectById(id);
        if (account == null) {
            throw new BizException(BizCode.NOT_FOUND, "现金账户不存在");
        }
        return account;
    }

    private AstCashAccount byName(long userId, String name) {
        return accountMapper.selectOne(new QueryWrapper<AstCashAccount>()
                .eq("account_name", name).last("LIMIT 1"));
    }

    private Map<String, Object> view(AstCashAccount account, LocalDateTime asOf) {
        FxRateService.ResolvedFx fx = null;
        BigDecimal balanceCny = null;
        try {
            if ("CNY".equalsIgnoreCase(account.getCurrency())) {
                balanceCny = account.getBalance().setScale(2, RoundingMode.HALF_UP);
            } else {
                fx = fxRateService.resolve(account.getCurrency(), LocalDate.from(asOf));
                balanceCny = account.getBalance().multiply(fx.rate()).setScale(2, RoundingMode.HALF_UP);
            }
        } catch (BizException missing) {
            // 缺汇率时 balanceCny=null。
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", account.getId());
        data.put("currency", account.getCurrency());
        data.put("accountName", account.getAccountName());
        data.put("locked", Boolean.TRUE.equals(account.getLocked()));
        data.put("hidden", Boolean.TRUE.equals(account.getHidden()));
        data.put("balance", money(account.getBalance()));
        data.put("balanceCny", balanceCny == null ? null : balanceCny.toPlainString());
        data.put("openingBalance", money(account.getOpeningBalance()));
        data.put("status", account.getStatus());
        data.put("fxRateToCny", "CNY".equalsIgnoreCase(account.getCurrency())
                ? BigDecimal.ONE : (fx == null ? null : fx.rate()));
        data.put("fxRateDate", "CNY".equalsIgnoreCase(account.getCurrency()) ? null
                : (fx == null ? null : fx.sourceDate()));
        data.put("fxRateMode", "CNY".equalsIgnoreCase(account.getCurrency()) ? "EXACT"
                : (fx == null ? null : fx.mode()));
        data.put("asOf", asOf);
        return data;
    }

    private Map<String, Object> response(AstCashAccount account, FxRateService.ResolvedFx fx) {
        Map<String, Object> data = view(account, LocalDateTime.now());
        data.put("accountId", account.getId());
        return data;
    }

    private AstLedgerBatch idempotentBatch(long userId, String operation, String key, Object request) {
        byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
        AstLedgerBatch existing = batchMapper.selectOne(new QueryWrapper<AstLedgerBatch>()
                .eq("operation", operation).eq("idempotency_key", keyBytes).last("LIMIT 1"));
        if (existing == null) {
            return null;
        }
        if (!sha256(writeJson(request)).equals(existing.getRequestHash())) {
            throw new BizException(BizCode.IDEMPOTENCY_CONFLICT, "幂等键已用于不同请求体");
        }
        return existing;
    }

    private void requirePrintableKey(String key) {
        if (key == null || key.isBlank()) {
            throw new BizException(BizCode.PARAM_INVALID, "Idempotency-Key 必填");
        }
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > 64) {
            throw new BizException(BizCode.PARAM_INVALID, "Idempotency-Key 长度须为 1～64 字节");
        }
        for (byte item : bytes) {
            if (item < 0x21 || item > 0x7E) {
                throw new BizException(BizCode.PARAM_INVALID, "Idempotency-Key 仅允许可打印 ASCII");
            }
        }
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static String money(BigDecimal value) {
        return value == null ? "0.00" : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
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
