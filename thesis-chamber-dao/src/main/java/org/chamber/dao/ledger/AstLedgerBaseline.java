package org.chamber.dao.ledger;
import com.baomidou.mybatisplus.annotation.*; import java.time.*;
@TableName("ast_ledger_baseline")
public class AstLedgerBaseline {
 @TableId(type=IdType.AUTO) private Long id;
 private Long userId; private String subjectType; private Long subjectId; private LocalDateTime baselineAt;
 private String action; private String beforeJson; private String afterJson; private String reason;
 private Long batchId; private Long revertOfBatchId; private Long operatorId; private LocalDateTime createdAt;
 public Long getId(){return id;} public void setId(Long v){id=v;} public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
 public String getSubjectType(){return subjectType;} public void setSubjectType(String v){subjectType=v;} public Long getSubjectId(){return subjectId;} public void setSubjectId(Long v){subjectId=v;}
 public LocalDateTime getBaselineAt(){return baselineAt;} public void setBaselineAt(LocalDateTime v){baselineAt=v;} public String getAction(){return action;} public void setAction(String v){action=v;}
 public String getBeforeJson(){return beforeJson;} public void setBeforeJson(String v){beforeJson=v;} public String getAfterJson(){return afterJson;} public void setAfterJson(String v){afterJson=v;}
 public String getReason(){return reason;} public void setReason(String v){reason=v;} public Long getBatchId(){return batchId;} public void setBatchId(Long v){batchId=v;}
 public Long getRevertOfBatchId(){return revertOfBatchId;} public void setRevertOfBatchId(Long v){revertOfBatchId=v;} public Long getOperatorId(){return operatorId;} public void setOperatorId(Long v){operatorId=v;}
 public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;}
}
