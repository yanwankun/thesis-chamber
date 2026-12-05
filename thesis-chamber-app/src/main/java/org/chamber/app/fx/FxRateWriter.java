package org.chamber.app.fx;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxRateMapper;

/**
 * 029 写入规则唯一入口：未采用行可被同步更新；applied_at 非空后保留原值。
 * carried_from 必须指向真实报价日，禁止链式沿用。
 */
@Service
public class FxRateWriter {
    private final MktFxRateMapper rateMapper;

    public FxRateWriter(MktFxRateMapper rateMapper) {
        this.rateMapper = rateMapper;
    }

    public record UpsertResult(MktFxRate row, boolean inserted, boolean retained) {}

    @Transactional
    public UpsertResult upsert(String baseCcy, LocalDate rateDate, java.math.BigDecimal rate,
                               boolean carried, LocalDate carriedFrom, String source,
                               LocalDateTime fetchedAt) {
        if ("CNY".equals(baseCcy)) {
            throw new IllegalArgumentException("mkt_fx_rate 不接受 CNY 作为 base_ccy");
        }
        if (carried && carriedFrom == null) {
            throw new IllegalArgumentException("沿用行必须携带 carried_from");
        }
        if (rate == null || rate.signum() <= 0) {
            throw new IllegalArgumentException("汇率必须大于零");
        }

        MktFxRate existing = findByPairDate(baseCcy, rateDate).orElse(null);
        if (existing == null) {
            MktFxRate row = new MktFxRate();
            row.setBaseCcy(baseCcy);
            row.setQuoteCcy("CNY");
            row.setRateDate(rateDate);
            row.setRate(rate);
            row.setIsCarried(carried ? 1 : 0);
            row.setCarriedFrom(carriedFrom);
            row.setSource(source);
            row.setFetchedAt(fetchedAt);
            try {
                rateMapper.insert(row);
                return new UpsertResult(row, true, false);
            } catch (DuplicateKeyException e) {
                existing = findByPairDate(baseCcy, rateDate).orElseThrow();
            }
        }
        if (existing.getAppliedAt() != null) {
            return new UpsertResult(existing, false, true);
        }
        existing.setRate(rate);
        existing.setIsCarried(carried ? 1 : 0);
        existing.setCarriedFrom(carriedFrom);
        existing.setSource(source);
        existing.setFetchedAt(fetchedAt);
        rateMapper.updateById(existing);
        return new UpsertResult(existing, false, false);
    }

    @Transactional
    public void markApplied(MktFxRate row, LocalDateTime appliedAt) {
        if (row.getAppliedAt() == null) {
            row.setAppliedAt(appliedAt);
            rateMapper.updateById(row);
        }
    }

    private Optional<MktFxRate> findByPairDate(String baseCcy, LocalDate rateDate) {
        return Optional.ofNullable(rateMapper.selectOne(new QueryWrapper<MktFxRate>()
                .eq("base_ccy", baseCcy)
                .eq("quote_ccy", "CNY")
                .eq("rate_date", rateDate)));
    }
}
