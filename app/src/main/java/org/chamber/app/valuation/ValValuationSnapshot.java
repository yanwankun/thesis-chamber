package org.chamber.app.valuation;
import com.baomidou.mybatisplus.annotation.*; import java.math.BigDecimal; import java.time.*;
@TableName("val_valuation_snapshot")
public class ValValuationSnapshot {
 @TableId(type=IdType.AUTO) private Long id;
 private Long userId; private LocalDateTime capturedAt; private java.time.LocalDate businessDate;
 private Long batchId; private Integer attemptNo; private Integer isCurrent; private LocalDateTime curKey;
 private Integer isEod; private java.time.LocalDate curEodDate; private Integer costMs; private Integer expectedCount;
 private Integer valuedCount; private BigDecimal dailyPnl; private BigDecimal dailyPnlRate; private String fxRatesCny;
 private BigDecimal netCashFlow; private String reconcileStatus; private Long correctionOf; private LocalDateTime createdAt;
 public Long getId(){return id;} public void setId(Long v){id=v;} public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
 public LocalDateTime getCapturedAt(){return capturedAt;} public void setCapturedAt(LocalDateTime v){capturedAt=v;} public java.time.LocalDate getBusinessDate(){return businessDate;} public void setBusinessDate(java.time.LocalDate v){businessDate=v;}
 public Long getBatchId(){return batchId;} public void setBatchId(Long v){batchId=v;} public Integer getAttemptNo(){return attemptNo;} public void setAttemptNo(Integer v){attemptNo=v;}
 public Integer getIsCurrent(){return isCurrent;} public void setIsCurrent(Integer v){isCurrent=v;} public LocalDateTime getCurKey(){return curKey;} public void setCurKey(LocalDateTime v){curKey=v;}
 public Integer getIsEod(){return isEod;} public void setIsEod(Integer v){isEod=v;} public java.time.LocalDate getCurEodDate(){return curEodDate;} public void setCurEodDate(java.time.LocalDate v){curEodDate=v;}
 public Integer getCostMs(){return costMs;} public void setCostMs(Integer v){costMs=v;} public Integer getExpectedCount(){return expectedCount;} public void setExpectedCount(Integer v){expectedCount=v;}
 public Integer getValuedCount(){return valuedCount;} public void setValuedCount(Integer v){valuedCount=v;} public BigDecimal getDailyPnl(){return dailyPnl;} public void setDailyPnl(BigDecimal v){dailyPnl=v;}
 public BigDecimal getDailyPnlRate(){return dailyPnlRate;} public void setDailyPnlRate(BigDecimal v){dailyPnlRate=v;} public String getFxRatesCny(){return fxRatesCny;} public void setFxRatesCny(String v){fxRatesCny=v;}
 public BigDecimal getNetCashFlow(){return netCashFlow;} public void setNetCashFlow(BigDecimal v){netCashFlow=v;} public String getReconcileStatus(){return reconcileStatus;} public void setReconcileStatus(String v){reconcileStatus=v;}
 public Long getCorrectionOf(){return correctionOf;} public void setCorrectionOf(Long v){correctionOf=v;} public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}


