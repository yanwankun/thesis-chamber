package org.chamber.app.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/** 097 调度、补偿和 Provider 健康聚合响应。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValuationStatusResponse(Scheduler scheduler, List<Provider> providers) {
    public record Scheduler(String cron, int intervalHours, Catchup catchup, LocalDateTime lastRunAt,
                            Integer costMs, Coverage coverage, String failureRate) {}
    public record Catchup(String status, LocalDateTime lastRunAt, String fromWatermark, String toWatermark,
                          long barsBackfilled, long snapshotsBackfilled, long skippedHours) {}
    public record Coverage(long expected, long actual) {}
    public record Provider(String provider, String status, Integer latencyMs, LocalDateTime lastOkAt,
                           LocalDateTime lastErrorAt, String lastError, List<String> capabilities) {}
}
