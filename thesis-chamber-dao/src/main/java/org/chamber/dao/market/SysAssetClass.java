package org.chamber.dao.market;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.io.Serializable;

/** 资产大类字典（技术方案 §3.3）。 */
@TableName("sys_asset_class")
public class SysAssetClass implements Serializable {
    @TableId(value = "class_code", type = IdType.INPUT)
    private String classCode;
    private String name;
    private String defaultUnit;
    private Integer quoteScale;
    private Integer qtyScale;
    private Integer supportsKline;
    private String fallbackTimezone;
    private String fallbackSession;
    private String state;
    private Integer sortNo;

    public String getClassCode() { return classCode; }
    public void setClassCode(String classCode) { this.classCode = classCode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDefaultUnit() { return defaultUnit; }
    public void setDefaultUnit(String defaultUnit) { this.defaultUnit = defaultUnit; }
    public Integer getQuoteScale() { return quoteScale; }
    public void setQuoteScale(Integer quoteScale) { this.quoteScale = quoteScale; }
    public Integer getQtyScale() { return qtyScale; }
    public void setQtyScale(Integer qtyScale) { this.qtyScale = qtyScale; }
    public Integer getSupportsKline() { return supportsKline; }
    public void setSupportsKline(Integer supportsKline) { this.supportsKline = supportsKline; }
    public String getFallbackTimezone() { return fallbackTimezone; }
    public void setFallbackTimezone(String fallbackTimezone) { this.fallbackTimezone = fallbackTimezone; }
    public String getFallbackSession() { return fallbackSession; }
    public void setFallbackSession(String fallbackSession) { this.fallbackSession = fallbackSession; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public Integer getSortNo() { return sortNo; }
    public void setSortNo(Integer sortNo) { this.sortNo = sortNo; }
}


