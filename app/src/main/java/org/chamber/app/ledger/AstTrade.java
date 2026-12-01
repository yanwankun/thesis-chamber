package org.chamber.app.ledger;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 交易流水映射（034）。派生列只由账本发布事务维护。 */
@TableName("ast_trade")
public class AstTrade {
    @TableId(type = IdType.AUTO) private Long id;
    private Long userId; private Long assetId; private Long cashAccountId; private String side;
    private BigDecimal qty; private BigDecimal price; private BigDecimal fee; private BigDecimal amount;
    private BigDecimal realizedPnl; private BigDecimal avgCostAfter; private BigDecimal costBasisAfter;
    private BigDecimal realizedPnlAfter; private BigDecimal costDelta; private Long reverseOf;
    private BigDecimal fxRate; private LocalDate fxRateDate; private String fxRateMode;
    private BigDecimal cashBalanceAfter; private Long originBatchId; private Integer batchEntryNo;
    private LocalDateTime tradedAt; private String remark; private Integer revisionNo;
    private LocalDateTime voidedAt; private LocalDateTime createdAt; private LocalDateTime updatedAt;

    public Long getId() { return id; } public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; } public void setUserId(Long userId) { this.userId = userId; }
    public Long getAssetId() { return assetId; } public void setAssetId(Long assetId) { this.assetId = assetId; }
    public Long getCashAccountId() { return cashAccountId; } public void setCashAccountId(Long v) { this.cashAccountId = v; }
    public String getSide() { return side; } public void setSide(String side) { this.side = side; }
    public BigDecimal getQty() { return qty; } public void setQty(BigDecimal qty) { this.qty = qty; }
    public BigDecimal getPrice() { return price; } public void setPrice(BigDecimal price) { this.price = price; }
    public BigDecimal getFee() { return fee; } public void setFee(BigDecimal fee) { this.fee = fee; }
    public BigDecimal getAmount() { return amount; } public void setAmount(BigDecimal amount) { this.amount = amount; }
    public BigDecimal getRealizedPnl() { return realizedPnl; } public void setRealizedPnl(BigDecimal v) { this.realizedPnl = v; }
    public BigDecimal getAvgCostAfter() { return avgCostAfter; } public void setAvgCostAfter(BigDecimal v) { this.avgCostAfter = v; }
    public BigDecimal getCostBasisAfter() { return costBasisAfter; } public void setCostBasisAfter(BigDecimal v) { this.costBasisAfter = v; }
    public BigDecimal getRealizedPnlAfter() { return realizedPnlAfter; } public void setRealizedPnlAfter(BigDecimal v) { this.realizedPnlAfter = v; }
    public BigDecimal getCostDelta() { return costDelta; } public void setCostDelta(BigDecimal v) { this.costDelta = v; }
    public Long getReverseOf() { return reverseOf; } public void setReverseOf(Long v) { this.reverseOf = v; }
    public BigDecimal getFxRate() { return fxRate; } public void setFxRate(BigDecimal v) { this.fxRate = v; }
    public LocalDate getFxRateDate() { return fxRateDate; } public void setFxRateDate(LocalDate v) { this.fxRateDate = v; }
    public String getFxRateMode() { return fxRateMode; } public void setFxRateMode(String v) { this.fxRateMode = v; }
    public BigDecimal getCashBalanceAfter() { return cashBalanceAfter; } public void setCashBalanceAfter(BigDecimal v) { this.cashBalanceAfter = v; }
    public Long getOriginBatchId() { return originBatchId; } public void setOriginBatchId(Long v) { this.originBatchId = v; }
    public Integer getBatchEntryNo() { return batchEntryNo; } public void setBatchEntryNo(Integer v) { this.batchEntryNo = v; }
    public LocalDateTime getTradedAt() { return tradedAt; } public void setTradedAt(LocalDateTime v) { this.tradedAt = v; }
    public String getRemark() { return remark; } public void setRemark(String v) { this.remark = v; }
    public Integer getRevisionNo() { return revisionNo; } public void setRevisionNo(Integer v) { this.revisionNo = v; }
    public LocalDateTime getVoidedAt() { return voidedAt; } public void setVoidedAt(LocalDateTime v) { this.voidedAt = v; }
    public LocalDateTime getCreatedAt() { return createdAt; } public void setCreatedAt(LocalDateTime v) { this.createdAt = v; }
    public LocalDateTime getUpdatedAt() { return updatedAt; } public void setUpdatedAt(LocalDateTime v) { this.updatedAt = v; }
}
