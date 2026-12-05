package org.chamber.dao.ledger;
import com.baomidou.mybatisplus.annotation.*; import java.time.*;
@TableName("ast_ledger_batch")
public class AstLedgerBatch {
 @TableId(type=IdType.AUTO) private Long id;
 private Long userId; private String operation; private byte[] idempotencyKey; private String requestHash;
 private String requestBody; private LocalDateTime impactFrom; private Long inputVersion; private Long publishedVersion;
 private String state; private Integer initialHttpStatus; private String initialResponse; private String resultBody;
 private String errorBody; private Integer attemptNo; private String leaseToken; private LocalDateTime leaseUntil;
 private LocalDateTime createdAt; private LocalDateTime updatedAt;
 public Long getId(){return id;} public void setId(Long v){id=v;} public Long getUserId(){return userId;} public void setUserId(Long v){userId=v;}
 public String getOperation(){return operation;} public void setOperation(String v){operation=v;} public byte[] getIdempotencyKey(){return idempotencyKey;} public void setIdempotencyKey(byte[] v){idempotencyKey=v;}
 public String getRequestHash(){return requestHash;} public void setRequestHash(String v){requestHash=v;} public String getRequestBody(){return requestBody;} public void setRequestBody(String v){requestBody=v;}
 public LocalDateTime getImpactFrom(){return impactFrom;} public void setImpactFrom(LocalDateTime v){impactFrom=v;} public Long getInputVersion(){return inputVersion;} public void setInputVersion(Long v){inputVersion=v;}
 public Long getPublishedVersion(){return publishedVersion;} public void setPublishedVersion(Long v){publishedVersion=v;} public String getState(){return state;} public void setState(String v){state=v;}
 public Integer getInitialHttpStatus(){return initialHttpStatus;} public void setInitialHttpStatus(Integer v){initialHttpStatus=v;} public String getInitialResponse(){return initialResponse;} public void setInitialResponse(String v){initialResponse=v;}
 public String getResultBody(){return resultBody;} public void setResultBody(String v){resultBody=v;} public String getErrorBody(){return errorBody;} public void setErrorBody(String v){errorBody=v;}
 public Integer getAttemptNo(){return attemptNo;} public void setAttemptNo(Integer v){attemptNo=v;} public String getLeaseToken(){return leaseToken;} public void setLeaseToken(String v){leaseToken=v;}
 public LocalDateTime getLeaseUntil(){return leaseUntil;} public void setLeaseUntil(LocalDateTime v){leaseUntil=v;}
 public LocalDateTime getCreatedAt(){return createdAt;} public void setCreatedAt(LocalDateTime v){createdAt=v;} public LocalDateTime getUpdatedAt(){return updatedAt;} public void setUpdatedAt(LocalDateTime v){updatedAt=v;}
}
