package org.chamber.dao.fx;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 币种字典映射；enabled 行是建现金账户唯一准入清单。 */
@TableName("mkt_fx_currency")
public class MktFxCurrency implements Serializable {
    @TableId(value = "currency", type = IdType.INPUT)
    private String currency;
    private String name;
    private String symbol;
    private Integer rateScale;
    private String providerKey;
    private Integer isBase;
    private Integer enabled;
    private Integer sortNo;
    private Integer baseGuard;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public Integer getRateScale() { return rateScale; }
    public void setRateScale(Integer rateScale) { this.rateScale = rateScale; }
    public String getProviderKey() { return providerKey; }
    public void setProviderKey(String providerKey) { this.providerKey = providerKey; }
    public Integer getIsBase() { return isBase; }
    public void setIsBase(Integer isBase) { this.isBase = isBase; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public Integer getSortNo() { return sortNo; }
    public void setSortNo(Integer sortNo) { this.sortNo = sortNo; }
    public Integer getBaseGuard() { return baseGuard; }
    public void setBaseGuard(Integer baseGuard) { this.baseGuard = baseGuard; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public boolean enabled() { return enabled != null && enabled == 1; }
    public boolean base() { return isBase != null && isBase == 1; }
}


