package org.chamber.app.fx;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.chamber.dao.fx.MktFxCurrency;
import org.chamber.dao.fx.MktFxCurrencyMapper;

/** 启动自检：必须恰好有一行启用本位币，且为 CNY。 */
@Component
public class FxCurrencyStartupValidator implements ApplicationRunner {
    private final MktFxCurrencyMapper currencyMapper;

    public FxCurrencyStartupValidator(MktFxCurrencyMapper currencyMapper) {
        this.currencyMapper = currencyMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        long baseCount = currencyMapper.selectCount(new QueryWrapper<MktFxCurrency>().eq("is_base", 1));
        MktFxCurrency base = baseCount == 1
                ? currencyMapper.selectOne(new QueryWrapper<MktFxCurrency>().eq("is_base", 1))
                : null;
        if (baseCount != 1 || base == null || !"CNY".equals(base.getCurrency()) || !base.enabled()) {
            throw new IllegalStateException("币种字典配置非法：必须恰好一行启用的 CNY 本位币");
        }
    }
}
