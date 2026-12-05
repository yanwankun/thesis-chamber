package org.chamber.dao.market;
import com.baomidou.mybatisplus.annotation.*; import java.math.BigDecimal; import java.time.*;
@TableName("mkt_price_snapshot")
public class MktPriceSnapshot {
 @TableId(type=IdType.AUTO) private Long id;
 private String marketCode; private String symbol; private String currency; private BigDecimal price;
 private LocalDateTime capturedAt; private String source; private Integer stale; private String provider; private LocalDateTime createdAt;
 public Long getId(){return id;} public void setId(Long v){id=v;} public String getMarketCode(){return marketCode;} public void setMarketCode(String v){marketCode=v;}
 public String getSymbol(){return symbol;} public void setSymbol(String v){symbol=v;} public String getCurrency(){return currency;} public void setCurrency(String v){currency=v;}
 public BigDecimal getPrice(){return price;} public void setPrice(BigDecimal v){price=v;} public LocalDateTime getCapturedAt(){return capturedAt;} public void setCapturedAt(LocalDateTime v){capturedAt=v;}
 public String getSource(){return source;} public void setSource(String v){source=v;} public Integer getStale(){return stale;} public void setStale(Integer v){stale=v;}
 public String getProvider(){return provider;} public void setProvider(String v){provider=v;} public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}
