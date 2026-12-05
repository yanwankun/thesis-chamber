package org.chamber.app.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.chamber.app.admin.dto.AdminFxRateManualRequest;
import org.chamber.app.admin.dto.AdminFxRateResponse;
import org.chamber.app.admin.dto.AdminFxRateSyncRequest;
import org.chamber.app.admin.dto.AdminFxRateSyncResponse;
import org.chamber.app.audit.AuditService;
import org.chamber.infra.fx.FxHttpProvider;
import org.chamber.app.fx.FxRateSyncService;
import org.chamber.app.fx.FxRateWriter;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxRateMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 管理台汇率同步与人工补录入口。
 * 外部同步只更新尚未被记账采用的汇率；已经 applied_at 的值不可覆盖。
 */
@Service
public class AdminFxRateService {
    private static final int MAX_SYNC_DAYS = 7;
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String MANUAL_SOURCE = "ADMIN_MANUAL";

    private final MktFxCurrencyMapper currencyMapper;
    private final MktFxRateMapper rateMapper;
    private final FxRateSyncService syncService;
    private final FxHttpProvider httpProvider;
    private final FxRateWriter rateWriter;
    private final AuditService auditService;

    public AdminFxRateService(MktFxCurrencyMapper currencyMapper,
                              MktFxRateMapper rateMapper,
                              FxRateSyncService syncService,
                              FxHttpProvider httpProvider,
                              FxRateWriter rateWriter,
                              AuditService auditService) {
        this.currencyMapper = currencyMapper;
        this.rateMapper = rateMapper;
        this.syncService = syncService;
        this.httpProvider = httpProvider;
        this.rateWriter = rateWriter;
        this.auditService = auditService;
    }

    public AdminFxRateSyncResponse sync(AdminFxRateSyncRequest request, long operatorId, String ip) {
        if (request == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        LocalDate today = LocalDate.now(ZONE);
        LocalDate to = request.to() == null ? today : request.to();
        LocalDate from = request.from() == null ? to : request.from();
        if (from.isAfter(to)) {
            throw new BizException(BizCode.PARAM_INVALID, "from 不能晚于 to");
        }
        if (to.isAfter(today)) {
            throw new BizException(BizCode.PARAM_INVALID, "不能同步未来日期");
        }
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days > MAX_SYNC_DAYS) {
            throw new BizException(BizCode.WINDOW_EXCEEDED,
                    "汇率同步区间最长 " + MAX_SYNC_DAYS + " 天");
        }

        String requestedCurrency = normalizedCurrency(request.currency());
        List<MktFxCurrency> currencies = requestedCurrency == null
                ? currencyMapper.selectList(new QueryWrapper<MktFxCurrency>()
                    .eq("enabled", 1).eq("is_base", 0).orderByAsc("sort_no", "currency"))
                : List.of(requireSyncableCurrency(requestedCurrency));
        if (currencies.isEmpty()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "没有可同步的启用外币");
        }

        boolean providerEnabled = httpProvider.enabled();
        List<AdminFxRateSyncResponse.Item> items = new ArrayList<>();
        int succeeded = 0;
        int failed = 0;
        for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
            for (MktFxCurrency currency : currencies) {
                if (!providerEnabled) {
                    failed++;
                    items.add(failedItem(currency.getCurrency(), date,
                            "fx.http.enabled=false，未配置外部汇率源"));
                    continue;
                }
                try {
                    MktFxRate row = syncService.syncCurrency(currency, date);
                    succeeded++;
                    items.add(new AdminFxRateSyncResponse.Item(
                            currency.getCurrency(), date, true, row.getRate().toPlainString(),
                            row.carried() ? "CARRIED" : "EXACT", null));
                } catch (Exception error) {
                    failed++;
                    items.add(failedItem(currency.getCurrency(), date, errorMessage(error)));
                }
            }
        }

        AdminFxRateSyncResponse response = new AdminFxRateSyncResponse(
                requestedCurrency, from, to, providerEnabled, items.size(), succeeded, failed, items);
        String result = failed == 0 ? "SUCCESS" : succeeded == 0 ? "FAILED" : "PARTIAL";
        auditService.record(operatorId, "ADMIN", null, "FX_RATE_SYNC",
                null, response, result, null, ip);
        return response;
    }

    @Transactional
    public AdminFxRateResponse upsertManual(String pathCurrency,
                                            LocalDate rateDate,
                                            AdminFxRateManualRequest request,
                                            long operatorId,
                                            String ip) {
        if (request == null || request.rate() == null) {
            throw new BizException(BizCode.PARAM_INVALID, "rate 必填");
        }
        String currency = requireForeignCurrency(normalizedCurrency(pathCurrency)).getCurrency();
        if (rateDate == null || rateDate.isAfter(LocalDate.now(ZONE))) {
            throw new BizException(BizCode.PARAM_INVALID, "rateDate 必须是当前或历史日期");
        }
        BigDecimal rate = validateRate(request.rate());
        String reason = request.reason() == null ? "" : request.reason().trim();
        if (reason.isBlank() || reason.length() > 255) {
            throw new BizException(BizCode.PARAM_INVALID, "reason 必须为 1～255 个字符");
        }

        MktFxRate before = find(currency, rateDate);
        if (before != null && before.getAppliedAt() != null) {
            auditService.record(operatorId, "ADMIN", null, "FX_RATE_MANUAL_UPSERT",
                    before, null, "FAILED", reason, ip);
            throw new BizException(BizCode.FIELD_IMMUTABLE, "该日期汇率已被记账采用，不能修改");
        }

        LocalDateTime now = LocalDateTime.now(ZONE);
        FxRateWriter.UpsertResult result = rateWriter.upsert(
                currency, rateDate, rate, false, null, MANUAL_SOURCE, now);
        AdminFxRateResponse after = toResponse(result.row());
        auditService.record(operatorId, "ADMIN", null, "FX_RATE_MANUAL_UPSERT",
                before == null ? null : toResponse(before), after, "SUCCESS", reason, ip);
        return after;
    }

    private MktFxCurrency requireSyncableCurrency(String currency) {
        MktFxCurrency row = requireForeignCurrency(currency);
        if (!row.enabled()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "币种未启用: " + currency);
        }
        return row;
    }

    private MktFxCurrency requireForeignCurrency(String currency) {
        MktFxCurrency row = currencyMapper.selectById(currency);
        if (row == null) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "币种不存在: " + currency);
        }
        if (row.base()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "本位币不需要汇率");
        }
        return row;
    }

    private BigDecimal validateRate(BigDecimal rate) {
        if (rate.signum() <= 0) {
            throw new BizException(BizCode.PARAM_INVALID, "rate 必须大于零");
        }
        BigDecimal normalized = rate.stripTrailingZeros();
        if (normalized.scale() > 8) {
            throw new BizException(BizCode.PARAM_INVALID, "rate 最多支持 8 位小数");
        }
        if (normalized.precision() - normalized.scale() > 10) {
            throw new BizException(BizCode.PARAM_INVALID, "rate 整数位最多 10 位");
        }
        try {
            return rate.setScale(8, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException error) {
            throw new BizException(BizCode.PARAM_INVALID, "rate 最多支持 8 位小数");
        }
    }

    private MktFxRate find(String currency, LocalDate rateDate) {
        return rateMapper.selectOne(new QueryWrapper<MktFxRate>()
                .eq("base_ccy", currency)
                .eq("quote_ccy", "CNY")
                .eq("rate_date", rateDate));
    }

    private AdminFxRateResponse toResponse(MktFxRate row) {
        return new AdminFxRateResponse(row.getBaseCcy(), row.getQuoteCcy(), row.getRateDate(),
                row.getRate(), row.carried(), row.getCarriedFrom(), row.getSource(),
                row.getFetchedAt(), row.getAppliedAt());
    }

    private AdminFxRateSyncResponse.Item failedItem(String currency, LocalDate date, String message) {
        return new AdminFxRateSyncResponse.Item(currency, date, false, null, null, message);
    }

    private String normalizedCurrency(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase();
    }

    private String errorMessage(Exception error) {
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName() : error.getMessage();
    }
}
