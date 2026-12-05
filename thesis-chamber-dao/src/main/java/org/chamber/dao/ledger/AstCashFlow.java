package org.chamber.dao.ledger;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 现金出入金映射（034）。 */
@TableName("ast_cash_flow")
public class AstCashFlow {
    @TableId(type = IdType.AUTO) private Long id;
    private Long userId; private Long cashAccountId; private String type; private BigDecimal amount;
    private String currency; private BigDecimal fxRate; private LocalDate fxRateDate; private String fxRateMode;
    private BigDecimal cashBalanceAfter; private Long originBatchId; private Integer batchEntryNo;
    private LocalDateTime occurredAt; private Integer revisionNo; private LocalDateTime voidedAt;
    private Long reverseOf; private String remark; private LocalDateTime createdAt;

    public Long getId() { return id; } public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; } public void setUserId(Long userId) { this.userId = userId; }
    public Long getCashAccountId() { return cashAccountId; } public void setCashAccountId(Long v) { this.cashAccountId = v; }
    public String getType() { return type; } public void setType(String type) { this.type = type; }
    public BigDecimal getAmount() { return amount; } public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCurrency() { return currency; } public void setCurrency(String currency) { this.currency = currency; }
    public BigDecimal getFxRate() { return fxRate; } public void setFxRate(BigDecimal v) { this.fxRate = v; }
    public LocalDate getFxRateDate() { return fxRateDate; } public void setFxRateDate(LocalDate v) { this.fxRateDate = v; }
    public String getFxRateMode() { return fxRateMode; } public void setFxRateMode(String v) { this.fxRateMode = v; }
    public BigDecimal getCashBalanceAfter() { return cashBalanceAfter; } public void setCashBalanceAfter(BigDecimal v) { this.cashBalanceAfter = v; }
    public Long getOriginBatchId() { return originBatchId; } public void setOriginBatchId(Long v) { this.originBatchId = v; }
    public Integer getBatchEntryNo() { return batchEntryNo; } public void setBatchEntryNo(Integer v) { this.batchEntryNo = v; }
    public LocalDateTime getOccurredAt() { return occurredAt; } public void setOccurredAt(LocalDateTime v) { this.occurredAt = v; }
    public Integer getRevisionNo() { return revisionNo; } public void setRevisionNo(Integer v) { this.revisionNo = v; }
    public LocalDateTime getVoidedAt() { return voidedAt; } public void setVoidedAt(LocalDateTime v) { this.voidedAt = v; }
    public Long getReverseOf() { return reverseOf; } public void setReverseOf(Long v) { this.reverseOf = v; }
    public String getRemark() { return remark; } public void setRemark(String v) { this.remark = v; }
    public LocalDateTime getCreatedAt() { return createdAt; } public void setCreatedAt(LocalDateTime v) { this.createdAt = v; }
}
