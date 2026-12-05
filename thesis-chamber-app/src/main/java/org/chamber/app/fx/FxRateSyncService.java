package org.chamber.app.fx;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxRateMapper;
import org.chamber.infra.fx.FxHttpProvider;

/** 030：启用外币的每日单日同步；失败不阻断其他币种，下一轮调度重试。 */
@Service
public class FxRateSyncService {
    private static final Logger log = LoggerFactory.getLogger(FxRateSyncService.class);
    private final MktFxCurrencyMapper currencyMapper;
    private final MktFxRateMapper rateMapper;
    private final FxRateWriter rateWriter;
    private final FxHttpProvider httpProvider;

    @Value("${fx.sync.retry:3}")
    private int retry;

    public FxRateSyncService(MktFxCurrencyMapper currencyMapper,
                             MktFxRateMapper rateMapper,
                             FxRateWriter rateWriter,
                             FxHttpProvider httpProvider) {
        this.currencyMapper = currencyMapper;
        this.rateMapper = rateMapper;
        this.rateWriter = rateWriter;
        this.httpProvider = httpProvider;
    }

    @Scheduled(cron = "${fx.sync.cron:0 20 0 * * *}", zone = "Asia/Shanghai")
    public void syncToday() {
        sync(LocalDate.now(ZoneId.of("Asia/Shanghai")));
    }

    public boolean sync(LocalDate rateDate) {
        boolean allOk = true;
        List<MktFxCurrency> currencies = currencyMapper.selectList(new QueryWrapper<MktFxCurrency>()
                .eq("enabled", 1)
                .eq("is_base", 0)
                .orderByAsc("sort_no"));
        for (MktFxCurrency currency : currencies) {
            try {
                syncCurrency(currency, rateDate);
            } catch (Exception e) {
                allOk = false;
                log.warn("fx sync failed currency={} date={} reason={}",
                        currency.getCurrency(), rateDate, e.getMessage());
            }
        }
        return allOk;
    }

    public MktFxRate syncCurrency(MktFxCurrency currency, LocalDate rateDate) {
        if (!currency.enabled() || currency.base()) {
            throw new IllegalArgumentException("币种未启用或是本位币");
        }
        OptionalRate fetched = fetchWithRetry(currency, rateDate);
        LocalDateTime now = LocalDateTime.now();
        if (fetched.rate().isPresent()) {
            return rateWriter.upsert(currency.getCurrency(), rateDate, fetched.rate().get(),
                    false, null, "FxHttpProvider", now).row();
        }

        // 源无数据时找最近真实行，不链式沿用；周末所有 carried 行指向同一个周五。
        MktFxRate previous = rateMapper.selectOne(new QueryWrapper<MktFxRate>()
                .eq("base_ccy", currency.getCurrency())
                .eq("quote_ccy", "CNY")
                .lt("rate_date", rateDate)
                .eq("is_carried", 0)
                .orderByDesc("rate_date")
                .last("LIMIT 1"));
        if (previous == null) {
            throw new IllegalStateException("没有可沿用的历史汇率");
        }
        return rateWriter.upsert(currency.getCurrency(), rateDate, previous.getRate(),
                true, previous.getRateDate(), "CARRIED", now).row();
    }

    private OptionalRate fetchWithRetry(MktFxCurrency currency, LocalDate rateDate) {
        int attempts = Math.max(1, retry);
        for (int i = 1; i <= attempts; i++) {
            try {
                return new OptionalRate(httpProvider.fetchRate(currency.getProviderKey(), currency.getCurrency(), rateDate));
            } catch (Exception e) {
                if (i == attempts) {
                    log.debug("fx provider unavailable currency={} attempts={} reason={}",
                            currency.getCurrency(), attempts, e.getMessage());
                } else {
                    try {
                        Thread.sleep(50L * i);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        return new OptionalRate(java.util.Optional.empty());
    }

    private record OptionalRate(java.util.Optional<java.math.BigDecimal> rate) {}
}

