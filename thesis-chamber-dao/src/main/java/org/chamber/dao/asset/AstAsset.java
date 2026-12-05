package org.chamber.dao.asset;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 用户资产定义；持仓数量/成本仅由账本流水驱动。 */
@TableName("ast_asset")
public class AstAsset {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String classCode;
    private String marketCode;
    private String type;
    private String symbol;
    private String name;
    private String currency;
    private BigDecimal quantity;
    private BigDecimal avgCost;
    private BigDecimal costBasis;
    private BigDecimal realizedPnl;
    private LocalDateTime baselineAt;
    private BigDecimal baselineQty;
    private BigDecimal baselineAvgCost;
    private String status;
    private String feedStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getClassCode() { return classCode; }
    public void setClassCode(String classCode) { this.classCode = classCode; }
    public String getMarketCode() { return marketCode; }
    public void setMarketCode(String marketCode) { this.marketCode = marketCode; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal quantity) { this.quantity = quantity; }
    public BigDecimal getAvgCost() { return avgCost; }
    public void setAvgCost(BigDecimal avgCost) { this.avgCost = avgCost; }
    public BigDecimal getCostBasis() { return costBasis; }
    public void setCostBasis(BigDecimal costBasis) { this.costBasis = costBasis; }
    public BigDecimal getRealizedPnl() { return realizedPnl; }
    public void setRealizedPnl(BigDecimal realizedPnl) { this.realizedPnl = realizedPnl; }
    public LocalDateTime getBaselineAt() { return baselineAt; }
    public void setBaselineAt(LocalDateTime baselineAt) { this.baselineAt = baselineAt; }
    public BigDecimal getBaselineQty() { return baselineQty; }
    public void setBaselineQty(BigDecimal baselineQty) { this.baselineQty = baselineQty; }
    public BigDecimal getBaselineAvgCost() { return baselineAvgCost; }
    public void setBaselineAvgCost(BigDecimal baselineAvgCost) { this.baselineAvgCost = baselineAvgCost; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getFeedStatus() { return feedStatus; }
    public void setFeedStatus(String feedStatus) { this.feedStatus = feedStatus; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
