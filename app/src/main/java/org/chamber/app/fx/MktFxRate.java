package org.chamber.app.fx;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 外币对 CNY 的日汇率；applied_at 非空后写入层必须保留原值。 */
@TableName("mkt_fx_rate")
public class MktFxRate {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String baseCcy;
    private String quoteCcy;
    private LocalDate rateDate;
    private BigDecimal rate;
    private Integer isCarried;
    private LocalDate carriedFrom;
    private String source;
    private LocalDateTime fetchedAt;
    private LocalDateTime appliedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getBaseCcy() { return baseCcy; }
    public void setBaseCcy(String baseCcy) { this.baseCcy = baseCcy; }
    public String getQuoteCcy() { return quoteCcy; }
    public void setQuoteCcy(String quoteCcy) { this.quoteCcy = quoteCcy; }
    public LocalDate getRateDate() { return rateDate; }
    public void setRateDate(LocalDate rateDate) { this.rateDate = rateDate; }
    public BigDecimal getRate() { return rate; }
    public void setRate(BigDecimal rate) { this.rate = rate; }
    public Integer getIsCarried() { return isCarried; }
    public void setIsCarried(Integer isCarried) { this.isCarried = isCarried; }
    public LocalDate getCarriedFrom() { return carriedFrom; }
    public void setCarriedFrom(LocalDate carriedFrom) { this.carriedFrom = carriedFrom; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public LocalDateTime getFetchedAt() { return fetchedAt; }
    public void setFetchedAt(LocalDateTime fetchedAt) { this.fetchedAt = fetchedAt; }
    public LocalDateTime getAppliedAt() { return appliedAt; }
    public void setAppliedAt(LocalDateTime appliedAt) { this.appliedAt = appliedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public boolean carried() { return isCarried != null && isCarried == 1; }
}
