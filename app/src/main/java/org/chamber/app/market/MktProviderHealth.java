package org.chamber.app.market;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;

/** 076：Provider 最近一次运行摘要；不存行情明细。 */
@TableName("mkt_provider_health")
public class MktProviderHealth {
    @TableId
    private String provider;
    private String capabilities;
    private String status;
    private Integer latencyMs;
    private LocalDateTime lastOkAt;
    private LocalDateTime lastErrorAt;
    private String lastError;
    private LocalDateTime updatedAt;

    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getCapabilities() { return capabilities; }
    public void setCapabilities(String capabilities) { this.capabilities = capabilities; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getLatencyMs() { return latencyMs; }
    public void setLatencyMs(Integer latencyMs) { this.latencyMs = latencyMs; }
    public LocalDateTime getLastOkAt() { return lastOkAt; }
    public void setLastOkAt(LocalDateTime lastOkAt) { this.lastOkAt = lastOkAt; }
    public LocalDateTime getLastErrorAt() { return lastErrorAt; }
    public void setLastErrorAt(LocalDateTime lastErrorAt) { this.lastErrorAt = lastErrorAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
