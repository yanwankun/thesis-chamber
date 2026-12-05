package org.chamber.app.market;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.springframework.stereotype.Service;
import org.chamber.dao.market.MktKline;
import org.chamber.dao.market.MktKlineMapper;

/** 目录/收藏列表的批量实时价：先渲染本地价，再由前端异步刷新本接口。 */
@Service
public class LivePriceBatchService {
    private static final int MAX_ASSETS = 100;

    private final PriceService priceService;
    private final TradingSessionRegistry sessions;
    private final MktKlineMapper klineMapper;

    public LivePriceBatchService(PriceService priceService,
                                 TradingSessionRegistry sessions,
                                 MktKlineMapper klineMapper) {
        this.priceService = priceService;
        this.sessions = sessions;
        this.klineMapper = klineMapper;
    }

    public record PriceRef(String marketCode, String assetType, String symbol, String currency) {}

    public record BatchRequest(List<PriceRef> assets) {}

    public record LivePrice(String marketCode, String assetType, String symbol, String currency,
                            String lastPrice, String priceAt, Boolean priceStale, Boolean sessionOpen,
                            String prevClose, String prevCloseAt, String priceChangeRate) {}

    /** 单个标的失败只让该行价格为空，不影响整批。 */
    public List<LivePrice> resolve(BatchRequest request) {
        if (request == null || request.assets() == null || request.assets().isEmpty()) {
            throw new BizException(BizCode.PARAM_INVALID, "assets 不能为空");
        }
        if (request.assets().size() > MAX_ASSETS) {
            throw new BizException(BizCode.PARAM_INVALID, "单次最多查询 " + MAX_ASSETS + " 个标的");
        }
        LocalDateTime now = LocalDateTime.now();
        return request.assets().stream()
                .map(ref -> resolveOne(normalize(ref), now))
                .toList();
    }

    private PriceRef normalize(PriceRef ref) {
        if (ref == null || isBlank(ref.marketCode()) || isBlank(ref.symbol())) {
            throw new BizException(BizCode.PARAM_INVALID, "marketCode/symbol 不能为空");
        }
        return new PriceRef(ref.marketCode().trim(), blankToNull(ref.assetType()),
                ref.symbol().trim(), blankToNull(ref.currency()));
    }

    private LivePrice resolveOne(PriceRef ref, LocalDateTime now) {
        boolean sessionOpen;
        try {
            sessionOpen = sessions.resolve(ref.marketCode(), ref.assetType(), now).open();
        } catch (RuntimeException e) {
            sessionOpen = false;
        }
        String lastPrice = null;
        String priceAt = null;
        Boolean priceStale = null;
        BigDecimal latest = null;
        try {
            PriceService.ResolvedPrice price = priceService.resolveLive(
                    ref.marketCode(), ref.assetType(), ref.symbol(),
                    ref.currency(), now, sessionOpen);
            latest = price.price();
            if (latest != null) {
                lastPrice = latest.setScale(8, RoundingMode.HALF_UP).toPlainString();
            }
            priceAt = price.capturedAt() == null ? null : price.capturedAt().toString();
            priceStale = price.stale();
        } catch (BizException missing) {
            // 保持 null，前端继续显示原值/占位。
        }
        MktKline previousDay = previousDailyClose(ref, now);
        String prevClose = null;
        String prevCloseAt = null;
        String priceChangeRate = null;
        if (previousDay != null) {
            prevClose = previousDay.getClose().setScale(8, RoundingMode.HALF_UP).toPlainString();
            prevCloseAt = previousDay.getBucketStart().toString();
            if (latest != null && previousDay.getClose().signum() > 0) {
                priceChangeRate = latest.subtract(previousDay.getClose())
                        .divide(previousDay.getClose(), 6, RoundingMode.HALF_UP)
                        .movePointRight(2)
                        .setScale(2, RoundingMode.HALF_UP)
                        .toPlainString();
            }
        }
        return new LivePrice(ref.marketCode(), ref.assetType(), ref.symbol(), ref.currency(),
                lastPrice, priceAt, priceStale, sessionOpen, prevClose, prevCloseAt, priceChangeRate);
    }

    private MktKline previousDailyClose(PriceRef ref, LocalDateTime at) {
        try {
            QueryWrapper<MktKline> query = new QueryWrapper<MktKline>()
                    .eq("market_code", ref.marketCode())
                    .eq("symbol", ref.symbol())
                    .eq("interval_code", "1D");
            if (ref.currency() != null) {
                query.eq("currency", ref.currency());
            }
            return klineMapper.selectOne(query
                    .eq("closed", 1)
                    .lt("bucket_start", at.toLocalDate().atStartOfDay())
                    .orderByDesc("bucket_start")
                    .last("LIMIT 1"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }
}
