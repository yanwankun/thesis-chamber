package org.chamber.app.fx;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxRateMapper;

/** 029：业务时刻对应日期的历史汇率唯一读取入口。 */
@Service
public class FxRateService {
    public record ResolvedFx(String currency, String quoteCurrency, LocalDate businessDate,
                             LocalDate sourceDate, java.math.BigDecimal rate, String mode,
                             boolean carried, MktFxRate row) {}

    private final MktFxCurrencyMapper currencyMapper;
    private final MktFxRateMapper rateMapper;
    private final FxRateWriter rateWriter;

    public FxRateService(MktFxCurrencyMapper currencyMapper,
                         MktFxRateMapper rateMapper,
                         FxRateWriter rateWriter) {
        this.currencyMapper = currencyMapper;
        this.rateMapper = rateMapper;
        this.rateWriter = rateWriter;
    }

    public ResolvedFx resolve(String currency, LocalDate businessDate) {
        String code = currency == null ? "" : currency.trim().toUpperCase();
        MktFxCurrency configured = currencyMapper.selectById(code);
        if (businessDate == null || configured == null || configured.base()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "仅支持已登记外币对 CNY: " + currency);
        }

        Optional<MktFxRate> latest = Optional.ofNullable(rateMapper.selectOne(new QueryWrapper<MktFxRate>()
                .eq("base_ccy", code)
                .eq("quote_ccy", "CNY")
                .le("rate_date", businessDate)
                .orderByDesc("rate_date")
                .orderByDesc("id")
                .last("LIMIT 1")));
        if (latest.isEmpty()) {
            throw new BizException(BizCode.FX_MISSING,
                    "业务日期 " + businessDate + " 及以前没有 " + code + "/CNY 汇率；"
                            + "请管理员在管理台「现金 · 币种 > 汇率」补录，"
                            + "或配置 FX_HTTP_* 后同步");
        }

        MktFxRate row = latest.get();
        boolean exact = businessDate.equals(row.getRateDate()) && !row.carried();
        LocalDate sourceDate = row.carried() ? row.getCarriedFrom() : row.getRateDate();
        if (sourceDate == null) {
            // 检查约束会拦住新数据；这里防御历史脏数据，不静默当作真实价。
            throw new BizException(BizCode.FX_MISSING, "沿用汇率缺少来源日: id=" + row.getId());
        }
        String mode = exact ? "EXACT" : "FALLBACK";
        return new ResolvedFx(code, "CNY", businessDate, sourceDate, row.getRate(), mode, row.carried(), row);
    }

    /** 记账采用入口：当日缺行但有历史价时物化沿用行，并立刻冻结。 */
    @Transactional
    public ResolvedFx resolveAndApply(String currency, LocalDate businessDate, LocalDateTime appliedAt) {
        ResolvedFx resolved = resolve(currency, businessDate);
        rateWriter.markApplied(resolved.row(), appliedAt);
        return resolved;
    }
}
