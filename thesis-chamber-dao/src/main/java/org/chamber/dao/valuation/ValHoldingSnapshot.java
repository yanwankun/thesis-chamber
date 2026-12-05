package org.chamber.dao.valuation;
import com.baomidou.mybatisplus.annotation.*; import java.math.BigDecimal; import java.time.*;
@TableName("val_holding_snapshot")
public class ValHoldingSnapshot {
 @TableId(type=IdType.AUTO) private Long id;
 private LocalDateTime capturedAt; private Long userId; private Long assetId; private Long batchId; private Integer attemptNo;
 private Integer isCurrent; private LocalDateTime curKey; private String symbol; private BigDecimal quantity;
 private BigDecimal avgCost; private BigDecimal costBasis; private BigDecimal price; private String priceCurrency;
 private BigDecimal fxRate; private BigDecimal marketValue; private BigDecimal floatingPnl; private Integer stale;
 public Long getId(){return id;} public void setId(Long v){id=v;} public LocalDateTime getCapturedAt(){return capturedAt;} public void setCapturedAt(LocalDateTime v){capturedAt=v;}
 public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;} public Long getAssetId(){return assetId;} public void setAssetId(Long v){assetId=v;}
 public Long getBatchId(){return batchId;} public void setBatchId(Long v){batchId=v;} public Integer getAttemptNo(){return attemptNo;} public void setAttemptNo(Integer v){attemptNo=v;}
 public Integer getIsCurrent(){return isCurrent;} public void setIsCurrent(Integer v){isCurrent=v;} public LocalDateTime getCurKey(){return curKey;} public void setCurKey(LocalDateTime v){curKey=v;}
 public String getSymbol(){return symbol;} public void setSymbol(String v){symbol=v;} public BigDecimal getQuantity(){return quantity;} public void setQuantity(BigDecimal v){quantity=v;}
 public BigDecimal getAvgCost(){return avgCost;} public void setAvgCost(BigDecimal v){avgCost=v;} public BigDecimal getCostBasis(){return costBasis;} public void setCostBasis(BigDecimal v){costBasis=v;}
 public BigDecimal getPrice(){return price;} public void setPrice(BigDecimal v){price=v;} public String getPriceCurrency(){return priceCurrency;} public void setPriceCurrency(String v){priceCurrency=v;}
 public BigDecimal getFxRate(){return fxRate;} public void setFxRate(BigDecimal v){fxRate=v;} public BigDecimal getMarketValue(){return marketValue;} public void setMarketValue(BigDecimal v){marketValue=v;}
 public BigDecimal getFloatingPnl(){return floatingPnl;} public void setFloatingPnl(BigDecimal v){floatingPnl=v;} public Integer getStale(){return stale;} public void setStale(Integer v){stale=v;}
}
