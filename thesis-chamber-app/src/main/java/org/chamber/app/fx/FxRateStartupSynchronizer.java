package org.chamber.app.fx;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;
import org.chamber.dao.fx.MktFxRate;
import org.chamber.dao.fx.MktFxRateMapper;
import org.chamber.infra.fx.FxHttpProvider;

/**
 * 启动时检查每个启用外币最近 N 天的缺口并逐日补齐。
 * 外部源未启用时保持空表，由管理台人工补录，不伪造本位币汇率。
 */
@Component
public class FxRateStartupSynchronizer {
    private static final Logger log = LoggerFactory.getLogger(FxRateStartupSynchronizer.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final MktFxCurrencyMapper currencyMapper;
    private final MktFxRateMapper rateMapper;
    private final FxRateSyncService syncService;
    private final FxHttpProvider httpProvider;
    private final boolean enabled;
    private final int lookbackDays;

    public FxRateStartupSynchronizer(MktFxCurrencyMapper currencyMapper,
                                     MktFxRateMapper rateMapper,
                                     FxRateSyncService syncService,
                                     FxHttpProvider httpProvider,
                                     @Value("${fx.sync.startup-enabled:true}") boolean enabled,
                                     @Value("${fx.sync.startup-days:30}") int lookbackDays) {
        this.currencyMapper = currencyMapper;
        this.rateMapper = rateMapper;
        this.syncService = syncService;
        this.httpProvider = httpProvider;
        this.enabled = enabled;
        this.lookbackDays = Math.max(1, Math.min(lookbackDays, 31));
    }

    @EventListener(ApplicationReadyEvent.class)
    @Async("klineTaskExecutor")
    public void initializeMissingRates() {
        if (!enabled) {
            return;
        }
        if (!httpProvider.enabled()) {
            log.warn("fx startup sync skipped: fx.http.enabled=false; "
                    + "configure FX_HTTP_* or add rates from ADMIN > 现金·币种 > 汇率");
            return;
        }

        LocalDate today = LocalDate.now(ZONE);
        List<MktFxCurrency> currencies = currencyMapper.selectList(new QueryWrapper<MktFxCurrency>()
                .eq("enabled", 1).eq("is_base", 0).orderByAsc("sort_no", "currency"));
        for (MktFxCurrency currency : currencies) {
            int synced = 0;
            int failed = 0;
            String lastError = null;
            for (int offset = 0; offset < lookbackDays; offset++) {
                LocalDate date = today.minusDays(offset);
                boolean exists = rateMapper.exists(new QueryWrapper<MktFxRate>()
                        .eq("base_ccy", currency.getCurrency())
                        .eq("quote_ccy", "CNY")
                        .eq("rate_date", date));
                if (exists) {
                    continue;
                }
                try {
                    syncService.syncCurrency(currency, date);
                    synced++;
                    lastError = null;
                } catch (Exception error) {
                    failed++;
                    lastError = error.getMessage() == null || error.getMessage().isBlank()
                            ? error.getClass().getSimpleName() : error.getMessage();
                }
            }
            if (failed > 0) {
                log.warn("fx startup backfill partial currency={} days={} synced={} failed={} reason={}",
                        currency.getCurrency(), lookbackDays, synced, failed, lastError);
            } else {
                log.info("fx startup backfill checked currency={} days={} synced={}",
                        currency.getCurrency(), lookbackDays, synced);
            }
        }
    }
}
