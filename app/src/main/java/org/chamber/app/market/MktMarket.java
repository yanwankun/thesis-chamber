package org.chamber.app.market;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** 市场/交易所字典：代码规则、Provider 路由和时段的唯一来源。 */
@TableName("mkt_market")
public class MktMarket {
    @TableId(value = "market_code", type = IdType.INPUT)
    private String marketCode;
    private String classCode;
    private String name;
    private String symbolPattern;
    private String symbolExample;
    private String currency;
    private Integer fxRequired;
    private String provider;
    private String providerParams;
    private String timezone;
    private String tradingSession;
    private String unit;
    private Integer priceScale;
    private String state;
    private Integer enabled;
    private Integer sortNo;
    private LocalDateTime updatedAt;

    public String getMarketCode() { return marketCode; }
    public void setMarketCode(String marketCode) { this.marketCode = marketCode; }
    public String getClassCode() { return classCode; }
    public void setClassCode(String classCode) { this.classCode = classCode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSymbolPattern() { return symbolPattern; }
    public void setSymbolPattern(String symbolPattern) { this.symbolPattern = symbolPattern; }
    public String getSymbolExample() { return symbolExample; }
    public void setSymbolExample(String symbolExample) { this.symbolExample = symbolExample; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public Integer getFxRequired() { return fxRequired; }
    public void setFxRequired(Integer fxRequired) { this.fxRequired = fxRequired; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getProviderParams() { return providerParams; }
    public void setProviderParams(String providerParams) { this.providerParams = providerParams; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public String getTradingSession() { return tradingSession; }
    public void setTradingSession(String tradingSession) { this.tradingSession = tradingSession; }
    public String getUnit() { return unit; }
    public void setUnit(String unit) { this.unit = unit; }
    public Integer getPriceScale() { return priceScale; }
    public void setPriceScale(Integer priceScale) { this.priceScale = priceScale; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public Integer getEnabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public Integer getSortNo() { return sortNo; }
    public void setSortNo(Integer sortNo) { this.sortNo = sortNo; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}


