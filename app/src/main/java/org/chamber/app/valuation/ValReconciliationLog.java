package org.chamber.app.valuation;
import com.baomidou.mybatisplus.annotation.*; import java.math.BigDecimal; import java.time.*;
@TableName("val_reconciliation_log")
public class ValReconciliationLog {
 @TableId(type=IdType.AUTO) private Long id;
 private Long userId; private Long valuationId; private BigDecimal pathADaily; private BigDecimal pathBDaily;
 private BigDecimal diff; private String detail; private Integer alerted; private LocalDateTime createdAt;
 public Long getId(){return id;} public void setId(Long v){id=v;} public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
 public Long getValuationId(){return valuationId;} public void setValuationId(Long v){valuationId=v;} public BigDecimal getPathADaily(){return pathADaily;} public void setPathADaily(BigDecimal v){pathADaily=v;}
 public BigDecimal getPathBDaily(){return pathBDaily;} public void setPathBDaily(BigDecimal v){pathBDaily=v;} public BigDecimal getDiff(){return diff;} public void setDiff(BigDecimal v){diff=v;}
 public String getDetail(){return detail;} public void setDetail(String v){detail=v;} public Integer getAlerted(){return alerted;} public void setAlerted(Integer v){alerted=v;}
 public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}
