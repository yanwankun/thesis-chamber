package org.chamber.app.asset;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 现金账户映射（031）；余额由账本发布事务维护。 */
@TableName("ast_cash_account")
public class AstCashAccount {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String currency;
    private String accountName;
    private BigDecimal balance;
    private BigDecimal openingBalance;
    private LocalDateTime openedAt;
    private BigDecimal openingFxRate;
    private java.time.LocalDate openingFxDate;
    private LocalDateTime baselineAt;
    private BigDecimal baselineBalance;
    private BigDecimal adjustment;
    private String status;
    private Boolean locked;
    private Boolean hidden;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getAccountName() { return accountName; }
    public void setAccountName(String accountName) { this.accountName = accountName; }
    public BigDecimal getBalance() { return balance; }
    public void setBalance(BigDecimal balance) { this.balance = balance; }
    public BigDecimal getOpeningBalance() { return openingBalance; }
    public void setOpeningBalance(BigDecimal openingBalance) { this.openingBalance = openingBalance; }
    public LocalDateTime getOpenedAt() { return openedAt; }
    public void setOpenedAt(LocalDateTime openedAt) { this.openedAt = openedAt; }
    public BigDecimal getOpeningFxRate() { return openingFxRate; }
    public void setOpeningFxRate(BigDecimal openingFxRate) { this.openingFxRate = openingFxRate; }
    public java.time.LocalDate getOpeningFxDate() { return openingFxDate; }
    public void setOpeningFxDate(java.time.LocalDate openingFxDate) { this.openingFxDate = openingFxDate; }
    public LocalDateTime getBaselineAt() { return baselineAt; }
    public void setBaselineAt(LocalDateTime baselineAt) { this.baselineAt = baselineAt; }
    public BigDecimal getBaselineBalance() { return baselineBalance; }
    public void setBaselineBalance(BigDecimal baselineBalance) { this.baselineBalance = baselineBalance; }
    public BigDecimal getAdjustment() { return adjustment; }
    public void setAdjustment(BigDecimal adjustment) { this.adjustment = adjustment; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Boolean getLocked() { return locked; }
    public void setLocked(Boolean locked) { this.locked = locked; }
    public Boolean getHidden() { return hidden; }
    public void setHidden(Boolean hidden) { this.hidden = hidden; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}

