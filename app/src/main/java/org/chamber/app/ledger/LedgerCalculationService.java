package org.chamber.app.ledger;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 036～038：现金余额、持仓成本与有效流水重放的唯一会计实现。
 * 所有可比较金额保持 18 位小数；数量保持 6 位小数；最后才做 HALF_UP 展示舍入。
 * 064：新增 POSITION_ANCHOR 事件（校准锚点），并支持逐事件状态捕获供派生列回填。
 */
@Service
public class LedgerCalculationService {
    public static final MathContext MONEY = new MathContext(36, RoundingMode.HALF_UP);
    public static final int QTY_SCALE = 6;
    public static final int MONEY_SCALE = 18;

    /** 逐事件状态监听：重放每应用一条有效事件后回调一次（056/057/061 账后值口径的唯一来源）。 */
    public interface EventStateListener {
        void afterEvent(LedgerEvent event, Map<Long, CashPosition> cash, Map<Long, AssetPosition> assets);
    }

    /** 统一排序事件。sourceId 对历史行是主键，新候选使用递增 sequence。 */
    public record LedgerEvent(
            String source, Long id, LocalDateTime occurredAt, String action, Long assetId,
            Long cashAccountId, BigDecimal quantity, BigDecimal price, BigDecimal fee,
            Long reverseOf, LocalDateTime voidedAt, long sequence) {

        public static final String TRADE = "TRADE";
        public static final String CASH_FLOW = "CASH_FLOW";
        public static final String OPENING = "OPENING";
        public static final String CASH_ANCHOR = "CASH_ANCHOR";
        public static final String POSITION_ANCHOR = "POSITION_ANCHOR";

        boolean effective() {
            return voidedAt == null && reverseOf == null;
        }
        int priority() {
            return switch (source) {
                case CASH_ANCHOR -> -10;
                case POSITION_ANCHOR -> -9;
                case OPENING -> -8;
                case CASH_FLOW -> 1;
                case TRADE -> 2;
                default -> 9;
            };
        }
    }

    public static final class LedgerValidationException extends RuntimeException {
        private final LedgerEvent conflict;
        public LedgerValidationException(String message, LedgerEvent conflict) {
            super(message);
            this.conflict = conflict;
        }
        public LedgerEvent conflict() { return conflict; }
    }

    public static final class CashPosition {
        public BigDecimal balance = BigDecimal.ZERO;
    }

    public static final class AssetPosition {
        public BigDecimal quantity = BigDecimal.ZERO;
        public BigDecimal avgCost = BigDecimal.ZERO;
        public BigDecimal costBasis = BigDecimal.ZERO;
        public BigDecimal realizedPnl = BigDecimal.ZERO;
    }

    public record ReplayResult(Map<Long, CashPosition> cash, Map<Long, AssetPosition> assets) {}

    public ReplayResult replay(List<LedgerEvent> input,
                               Map<Long, BigDecimal> openingBalances,
                               Map<Long, LocalDateTime> openedAtByAccount,
                               Map<Long, AssetPosition> initialAssets) {
        return replay(input, openingBalances, openedAtByAccount, initialAssets, null);
    }

    public ReplayResult replay(List<LedgerEvent> input,
                               Map<Long, BigDecimal> openingBalances,
                               Map<Long, LocalDateTime> openedAtByAccount,
                               Map<Long, AssetPosition> initialAssets,
                               EventStateListener listener) {
        List<LedgerEvent> events = input.stream().filter(LedgerEvent::effective).toList();
        List<LedgerEvent> sorted = new ArrayList<>(events);
        sorted.sort(Comparator
                .comparing(LedgerEvent::occurredAt)
                .thenComparing(event -> event.priority())
                .thenComparing(LedgerEvent::sequence)
                .thenComparing(LedgerEvent::id, Comparator.nullsLast(Comparator.naturalOrder())));

        Map<Long, CashPosition> cash = new HashMap<>();
        openingBalances.forEach((accountId, balance) -> cash.put(accountId, new CashPosition()));
        Map<Long, LocalDateTime> openings = openedAtByAccount == null ? Map.of() : openedAtByAccount;
        Map<Long, AssetPosition> assets = new HashMap<>();
        if (initialAssets != null) {
            initialAssets.forEach((assetId, source) -> {
                AssetPosition copy = new AssetPosition();
                copy.quantity = source.quantity;
                copy.avgCost = source.avgCost;
                copy.costBasis = source.costBasis;
                copy.realizedPnl = source.realizedPnl;
                assets.put(assetId, copy);
            });
        }

        for (LedgerEvent event : sorted) {
            if (LedgerEvent.POSITION_ANCHOR.equals(event.source())) {
                applyPositionAnchor(event, assets);
            } else if (event.cashAccountId() != null && cash.containsKey(event.cashAccountId())) {
                LocalDateTime openedAt = openings.get(event.cashAccountId());
                if (openedAt != null && event.occurredAt().isBefore(openedAt)) {
                    throw new LedgerValidationException("流水早于现金账户生效时间", event);
                }
                if (LedgerEvent.OPENING.equals(event.source()) || LedgerEvent.CASH_ANCHOR.equals(event.source())) {
                    applyOpening(event, cash);
                } else if (LedgerEvent.CASH_FLOW.equals(event.source())) {
                    applyCashFlow(event, cash);
                } else if (LedgerEvent.TRADE.equals(event.source())) {
                    applyTrade(event, cash, assets);
                }
            }
            if (listener != null) {
                listener.afterEvent(event, cash, assets);
            }
        }
        // 保持稳定输出，便于测试与快照序列化。
        return new ReplayResult(new LinkedHashMap<>(cash), new LinkedHashMap<>(assets));
    }

    private void applyOpening(LedgerEvent event, Map<Long, CashPosition> cash) {
        CashPosition position = cash.get(event.cashAccountId());
        if (LedgerEvent.OPENING.equals(event.source())) {
            position.balance = money(event.quantity());
        } else {
            position.balance = money(event.price());
        }
    }

    /** 064：校准锚点把标的仓位重置为实盘值，收益累计保留（收益基期由曲线层裁剪）。 */
    private void applyPositionAnchor(LedgerEvent event, Map<Long, AssetPosition> assets) {
        AssetPosition position = assets.computeIfAbsent(event.assetId(), ignored -> new AssetPosition());
        BigDecimal qty = event.quantity() == null ? BigDecimal.ZERO : event.quantity();
        BigDecimal avgCost = event.price() == null ? BigDecimal.ZERO : event.price();
        position.quantity = qty;
        position.avgCost = avgCost;
        position.costBasis = money(qty.multiply(avgCost));
    }

    private void applyCashFlow(LedgerEvent event, Map<Long, CashPosition> cash) {
        CashPosition position = cash.get(event.cashAccountId());
        BigDecimal next = position.balance.add("DEPOSIT".equals(event.action())
                ? money(event.quantity())
                : money(event.quantity()).negate());
        if (next.signum() < 0) {
            throw new LedgerValidationException("现金余额不足", event);
        }
        position.balance = money(next);
    }

    private void applyTrade(LedgerEvent event, Map<Long, CashPosition> cash, Map<Long, AssetPosition> assets) {
        CashPosition account = cash.get(event.cashAccountId());
        AssetPosition position = assets.computeIfAbsent(event.assetId(), ignored -> new AssetPosition());
        BigDecimal amount = money(event.quantity().multiply(event.price()));
        if ("OPEN".equals(event.action())) {
            // 期初持仓是普通流水：只建立持仓成本，不产生现金结算。
            BigDecimal fee = money(event.fee());
            BigDecimal newQty = position.quantity.add(event.quantity());
            BigDecimal newCost = money(position.costBasis.add(amount.add(fee)));
            position.quantity = newQty;
            position.costBasis = newCost;
            position.avgCost = newQty.signum() == 0 ? BigDecimal.ZERO : newCost.divide(newQty, MONEY);
            return;
        }
        if ("BUY".equals(event.action())) {
            BigDecimal fee = money(event.fee());
            BigDecimal outflow = money(amount.add(fee));
            BigDecimal nextBalance = account.balance.subtract(outflow);
            if (nextBalance.signum() < 0) {
                throw new LedgerValidationException("现金余额不足", event);
            }
            BigDecimal newQty = position.quantity.add(event.quantity());
            BigDecimal newCost = money(position.costBasis.add(amount.add(fee)));
            position.quantity = newQty;
            position.costBasis = newCost;
            position.avgCost = newQty.signum() == 0 ? BigDecimal.ZERO : newCost.divide(newQty, MONEY);
            account.balance = money(nextBalance);
            return;
        }
        if ("SELL".equals(event.action())) {
            if (event.quantity().compareTo(position.quantity) > 0) {
                throw new LedgerValidationException("卖出超持仓", event);
            }
            BigDecimal oldQty = position.quantity;
            BigDecimal transferredCost = event.quantity().compareTo(oldQty) == 0
                    ? position.costBasis
                    : money(position.costBasis.multiply(event.quantity()).divide(oldQty, MONEY));
            BigDecimal realized = money(amount.subtract(money(event.fee())).subtract(transferredCost));
            BigDecimal inflow = money(amount.subtract(money(event.fee())));
            BigDecimal nextBalance = account.balance.add(inflow);
            if (nextBalance.signum() < 0) {
                throw new LedgerValidationException("现金余额不足", event);
            }
            position.quantity = position.quantity.subtract(event.quantity());
            position.costBasis = money(position.costBasis.subtract(transferredCost));
            position.avgCost = position.quantity.signum() == 0
                    ? BigDecimal.ZERO
                    : position.costBasis.divide(position.quantity, MONEY);
            position.realizedPnl = money(position.realizedPnl.add(realized));
            account.balance = money(nextBalance);
        }
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** 038：撤销原笔时，有效集合必须成对排除原行与反向行。 */
    public static List<LedgerEvent> withoutReversal(List<LedgerEvent> input, String source, Long originalId) {
        List<LedgerEvent> result = new ArrayList<>();
        for (LedgerEvent event : input) {
            boolean isOriginal = source.equals(event.source()) && originalId.equals(event.id());
            boolean isReverse = source.equals(event.source()) && originalId.equals(event.reverseOf());
            if (!isOriginal && !isReverse) {
                result.add(event);
            }
        }
        return result;
    }
}
