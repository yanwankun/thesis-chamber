 package org.chamber.app.fx;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.chamber.app.fx.dto.FxCurrencyListResponse;
import org.chamber.app.fx.dto.FxRateHistoryResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxRateMapper;
import org.chamber.domain.shared.value.Currency;

/** 032/033：用户端只读汇率与币种。 */
@Service
public class FxQueryService {
    private final MktFxCurrencyMapper currencyMapper;
    private final MktFxRateMapper rateMapper;
    private final FxRateService rateService;
    private final JdbcTemplate jdbcTemplate;

    public FxQueryService(MktFxCurrencyMapper currencyMapper,
                          MktFxRateMapper rateMapper,
                          FxRateService rateService,
                          JdbcTemplate jdbcTemplate) {
        this.currencyMapper = currencyMapper;
        this.rateMapper = rateMapper;
        this.rateService = rateService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public FxCurrencyListResponse currencies(long userId, LocalDate today) {
        List<MktFxCurrency> rows = currencyMapper.selectList(new QueryWrapper<MktFxCurrency>()
                .eq("enabled", 1)
                .orderByAsc("sort_no")
                .orderByAsc("currency"));
        MktFxCurrency base = rows.stream().filter(MktFxCurrency::base).findFirst()
                .orElseThrow(() -> new BizException(BizCode.INTERNAL_ERROR, "本位币配置缺失"));

        Map<String, Long> counts = jdbcTemplate.query(
                        "SELECT currency, COUNT(*) AS count FROM ast_cash_account " +
                                "WHERE user_id = ? AND status = 'ACTIVE' GROUP BY currency",
                        rs -> {
                            Map<String, Long> result = new HashMap<>();
                            while (rs.next()) {
                                result.put(rs.getString("currency"), rs.getLong("count"));
                            }
                            return result;
                        }, userId);

        List<FxCurrencyListResponse.Currency> currencies = rows.stream().map(row -> {
            if (row.base()) {
                return new FxCurrencyListResponse.Currency(row.getCurrency(), row.getName(), row.getSymbol(),
                        row.getRateScale(), true, counts.getOrDefault(row.getCurrency(), 0L), null, null, null);
            }
            FxRateService.ResolvedFx resolved;
            try {
                resolved = rateService.resolve(row.getCurrency(), today);
            } catch (BizException e) {
                if (e.bizCode() == BizCode.FX_MISSING) {
                    resolved = null;
                } else {
                    throw e;
                }
            }
            return new FxCurrencyListResponse.Currency(row.getCurrency(), row.getName(), row.getSymbol(),
                    row.getRateScale(), false, counts.getOrDefault(row.getCurrency(), 0L),
                    resolved == null ? null : resolved.rate().toPlainString(),
                    resolved == null ? null : resolved.sourceDate().toString(),
                    resolved == null ? null : resolved.mode());
        }).toList();
        return new FxCurrencyListResponse(new FxCurrencyListResponse.BaseCurrency(base.getCurrency(),
                base.getName(), base.getSymbol(), base.getRateScale()), currencies);
    }

    public FxRateHistoryResponse history(String currency, LocalDate from, LocalDate to) {
        String code = currency == null ? "" : currency.trim().toUpperCase();
        MktFxCurrency configured = currencyMapper.selectById(code);
        if (configured == null || configured.base()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "仅支持已登记外币对 CNY");
        }
        LocalDate safeTo = to == null ? LocalDate.now(ZoneOffset.of("+08:00")) : to;
        LocalDate safeFrom = from == null ? safeTo.minusDays(29) : from;
        if (safeFrom.isAfter(safeTo) || ChronoUnit.DAYS.between(safeFrom, safeTo) >= 366) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "日期区间非法或超过 366 天");
        }

        List<MktFxRate> rows = rateMapper.selectList(new QueryWrapper<MktFxRate>()
                .eq("base_ccy", code)
                .eq("quote_ccy", "CNY")
                .ge("rate_date", safeFrom)
                .le("rate_date", safeTo)
                .orderByAsc("rate_date"));
        List<FxRateHistoryResponse.Item> items = rows.stream()
                .map(row -> new FxRateHistoryResponse.Item(row.getRateDate().toString(),
                        row.getRate().toPlainString(), row.carried(),
                        row.getCarriedFrom() == null ? null : row.getCarriedFrom().toString()))
                .toList();
        long carriedDays = rows.stream().filter(MktFxRate::carried).count();
        String ratio = items.isEmpty() ? null : BigDecimal.valueOf(carriedDays)
                .divide(BigDecimal.valueOf(items.size()), 6, RoundingMode.HALF_UP).toPlainString();
        FxRateHistoryResponse.Latest latest = items.isEmpty() ? null
                : new FxRateHistoryResponse.Latest(items.get(items.size() - 1).date(),
                items.get(items.size() - 1).rate());
        String firstDate = rows.stream().map(MktFxRate::getRateDate).min(LocalDate::compareTo)
                .map(LocalDate::toString).orElse(null);
        String lastDate = rows.stream().map(MktFxRate::getRateDate).max(LocalDate::compareTo)
                .map(LocalDate::toString).orElse(null);
        long missingDays = ChronoUnit.DAYS.between(safeFrom, safeTo) + 1 - items.size();
        String lastFetched = rows.stream().map(MktFxRate::getFetchedAt).max(LocalDateTime::compareTo)
                .map(this::isoShanghai).orElse(null);
        return new FxRateHistoryResponse(code, "CNY", configured.enabled(),
                new FxRateHistoryResponse.Coverage(firstDate, lastDate, missingDays),
                safeFrom.toString(), safeTo.toString(), items, latest, carriedDays, ratio, lastFetched);
    }

    private String isoShanghai(LocalDateTime value) {
        return value.atOffset(ZoneOffset.of("+08:00")).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

}




