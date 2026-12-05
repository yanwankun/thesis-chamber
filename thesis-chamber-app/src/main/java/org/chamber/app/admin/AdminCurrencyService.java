package org.chamber.app.admin;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.chamber.app.admin.dto.AdminCurrencyListResponse;
import org.chamber.app.admin.dto.AdminCurrencyUpsertRequest;
import org.chamber.app.audit.AuditService;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.chamber.domain.shared.value.Currency;

/** 100～103 管理台币种写入口；用户建户候选由 enabled=1 实时读取。 */
@Service
public class AdminCurrencyService {
    private static final int MIN_SCALE = 0;
    private static final int MAX_SCALE = 8;

    private final MktFxCurrencyMapper currencyMapper;
    private final AuditService auditService;
    private final JdbcTemplate jdbcTemplate;

    public AdminCurrencyService(MktFxCurrencyMapper currencyMapper,
                                AuditService auditService,
                                JdbcTemplate jdbcTemplate) {
        this.currencyMapper = currencyMapper;
        this.auditService = auditService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public AdminCurrencyListResponse list() {
        List<MktFxCurrency> rows = currencyMapper.selectList(new QueryWrapper<MktFxCurrency>()
                .orderByAsc("sort_no", "currency"));
        Map<String, Long> accountCounts = counts("SELECT currency, COUNT(*) AS count FROM ast_cash_account GROUP BY currency");
        Map<String, Long> flowCounts = counts("SELECT currency, COUNT(*) AS count FROM ast_cash_flow GROUP BY currency");
        Map<String, Long> rateCounts = counts("SELECT base_ccy AS currency, COUNT(*) AS count FROM mkt_fx_rate GROUP BY base_ccy");
        Map<String, LatestRate> latestRates = latestRates();
        List<AdminCurrencyListResponse.Currency> items = rows.stream()
                .map(row -> toCurrency(
                        row,
                        accountCounts.getOrDefault(row.getCurrency(), 0L),
                        flowCounts.getOrDefault(row.getCurrency(), 0L),
                        rateCounts.getOrDefault(row.getCurrency(), 0L),
                        latestRates.get(row.getCurrency())))
                .toList();
        return new AdminCurrencyListResponse(items, items.size());
    }

    @Transactional
    public AdminCurrencyListResponse.Currency create(AdminCurrencyUpsertRequest request, long operatorId, String ip) {
        String code = normalizedCode(request == null ? null : request.code());
        validatePayload(code, request, false);
        MktFxCurrency row = new MktFxCurrency();
        apply(row, code, request);
        row.setIsBase(0);

        row.setEnabled(request.enabled() == null || request.enabled() ? 1 : 0);
        try {
            currencyMapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw currencyExists(code);
        }
        audit(operatorId, ip, null, row, "SUCCESS");
        return toCurrency(row, 0, 0, 0, null);
    }

    @Transactional
    public AdminCurrencyListResponse.Currency update(String pathCode,
                                                     AdminCurrencyUpsertRequest request,
                                                     long operatorId,
                                                     String ip) {
        String code = normalizedCode(pathCode);
        if (request != null && request.code() != null && !normalizedCode(request.code()).equals(code)) {
            throw new BizException(BizCode.FIELD_IMMUTABLE, "币种代码不可修改");
        }
        MktFxCurrency row = currencyMapper.selectById(code);
        if (row == null) {
            throw notFound();
        }
        if (row.base() && request != null && Boolean.FALSE.equals(request.enabled())) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "本位币不可停用");
        }
        MktFxCurrency before = copy(row);
        row.setBaseGuard(null);
        validatePayload(code, request, true);
        applyMutable(row, request);
        try {
            currencyMapper.updateById(row);
        } catch (DuplicateKeyException e) {
            throw currencyExists(code);
        }
        audit(operatorId, ip, before, row, "SUCCESS");
        return toCurrency(row, 0, 0, 0, null);
    }

    @Transactional
    public void delete(String pathCode, long operatorId, String ip) {
        String code = normalizedCode(pathCode);
        MktFxCurrency row = currencyMapper.selectById(code);
        if (row == null) {
            throw notFound();
        }
        if (row.base()) {
            throw new BizException(BizCode.CURRENCY_UNSUPPORTED, "本位币不可删除");
        }
        Long accounts = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ast_cash_account WHERE currency = ?", Long.class, code);
        Long flows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ast_cash_flow WHERE currency = ?", Long.class, code);
        Long rates = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM mkt_fx_rate WHERE base_ccy = ?", Long.class, code);
        if (accounts > 0 || flows > 0 || rates > 0) {
            throw new BizException(BizCode.CURRENCY_IN_USE, "币种有引用不可删除",
                    Map.of("code", code, "accountCount", accounts, "cashFlowCount", flows, "fxRateCount", rates));
        }
        currencyMapper.deleteById(code);
        audit(operatorId, ip, row, null, "SUCCESS");
    }

    private void validatePayload(String code, AdminCurrencyUpsertRequest request, boolean update) {
        if (request == null) {
            throw new BizException(BizCode.PARAM_INVALID, "请求体不能为空");
        }
        if (!code.matches("^[A-Z][A-Z0-9]{1,15}$")) {
            throw new BizException(BizCode.PARAM_INVALID, "币种代码格式非法");
        }
        if (!update || request.name() != null) {
            if (request.name() == null || request.name().isBlank() || request.name().length() > 64) {
                throw new BizException(BizCode.PARAM_INVALID, "name 必须为 1～64 个字符");
            }
        }
        if (!update || request.symbol() != null) {
            if (request.symbol() == null || request.symbol().isBlank() || request.symbol().length() > 16) {
                throw new BizException(BizCode.PARAM_INVALID, "symbol 必须为 1～16 个字符");
            }
        }
        if (request.rateScale() != null && (request.rateScale() < MIN_SCALE || request.rateScale() > MAX_SCALE)) {
            throw new BizException(BizCode.PARAM_INVALID, "rateScale 必须在 0～8 之间");
        }
        if (request.sortNo() != null && (request.sortNo() < 0 || request.sortNo() > 999999)) {
            throw new BizException(BizCode.PARAM_INVALID, "sortNo 必须在 0～999999 之间");
        }
        if (!update || request.providerKey() != null) {
            if (request.providerKey() != null && request.providerKey().length() > 64) {
                throw new BizException(BizCode.PARAM_INVALID, "providerKey 最长 64 个字符");
            }
        }
    }

    private void apply(MktFxCurrency row, String code, AdminCurrencyUpsertRequest request) {
        row.setCurrency(code);
        applyMutable(row, request);
    }

    private void applyMutable(MktFxCurrency row, AdminCurrencyUpsertRequest request) {
        if (request.name() != null) row.setName(request.name().trim());
        if (request.symbol() != null) row.setSymbol(request.symbol().trim());
        if (request.rateScale() != null) row.setRateScale(request.rateScale());
        if (request.providerKey() != null) row.setProviderKey(request.providerKey().isBlank() ? null : request.providerKey().trim());
        if (request.enabled() != null) row.setEnabled(request.enabled() ? 1 : 0);
        if (request.sortNo() != null) row.setSortNo(request.sortNo());
        if (row.getRateScale() == null) row.setRateScale(4);
        if (row.getSortNo() == null) row.setSortNo(999);
        if (row.getEnabled() == null) row.setEnabled(1);
    }

    private Map<String, Long> counts(String sql) {
        return jdbcTemplate.query(sql, rs -> {
            Map<String, Long> result = new HashMap<>();
            while (rs.next()) {
                result.put(rs.getString("currency"), rs.getLong("count"));
            }
            return result;
        });
    }

    private Map<String, LatestRate> latestRates() {
        return jdbcTemplate.query("""
                SELECT r.base_ccy, CAST(r.rate AS CHAR) AS latest_rate, r.rate_date
                FROM mkt_fx_rate r
                JOIN (
                    SELECT base_ccy, MAX(rate_date) AS rate_date
                    FROM mkt_fx_rate
                    GROUP BY base_ccy
                ) latest
                  ON latest.base_ccy = r.base_ccy
                 AND latest.rate_date = r.rate_date
                """, rs -> {
            Map<String, LatestRate> result = new HashMap<>();
            while (rs.next()) {
                result.put(rs.getString("base_ccy"), new LatestRate(
                        rs.getString("latest_rate"),
                        rs.getObject("rate_date", LocalDate.class)));
            }
            return result;
        });
    }

    private AdminCurrencyListResponse.Currency toCurrency(MktFxCurrency row, long accounts, long flows,
                                                           long rates, LatestRate latestRate) {
        String latest = row.base() ? "1" : latestRate == null ? null : latestRate.rate();
        LocalDate rateDate = row.base() ? null : latestRate == null ? null : latestRate.rateDate();
        boolean deletable = !row.base() && accounts == 0 && flows == 0 && rates == 0;
        return new AdminCurrencyListResponse.Currency(row.getCurrency(), row.getName(), row.getSymbol(),
                row.getRateScale(), row.getProviderKey(), row.base(), row.enabled(), row.getSortNo(),
                accounts, flows, rates, latest, rateDate, deletable);
    }

    private MktFxCurrency copy(MktFxCurrency source) {
        MktFxCurrency target = new MktFxCurrency();
        target.setCurrency(source.getCurrency());
        target.setName(source.getName());
        target.setSymbol(source.getSymbol());
        target.setRateScale(source.getRateScale());
        target.setProviderKey(source.getProviderKey());
        target.setIsBase(source.getIsBase());
        target.setEnabled(source.getEnabled());
        target.setSortNo(source.getSortNo());
        target.setBaseGuard(source.getBaseGuard());
        return target;
    }

    private String normalizedCode(String value) {
        if (value == null) {
            throw new BizException(BizCode.PARAM_INVALID, "币种代码不能为空");
        }
        return value.trim().toUpperCase();
    }

    private BizException notFound() {
        return new BizException(BizCode.NOT_FOUND, "币种不存在");
    }

    private BizException currencyExists(String code) {
        return new BizException(BizCode.CURRENCY_EXISTS, "币种已存在", Map.of("code", code));
    }

    private void audit(long operatorId, String ip, MktFxCurrency before,
                       MktFxCurrency after, String result) {
        String action = before == null ? "CURRENCY_CREATE"
                : after == null ? "CURRENCY_DELETE" : "CURRENCY_UPDATE";
        auditService.record(operatorId, "ADMIN", null, action, before, after, result, null, ip);
    }

    private record LatestRate(String rate, LocalDate rateDate) {
    }
}


