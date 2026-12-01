package org.chamber.app.admin.dto;

import java.time.LocalDateTime;

/** 098 手动重算受理/互斥结果。 */
public record ValuationRecalculateResponse(boolean accepted, String status, LocalDateTime from,
                                          LocalDateTime to, long snapshots, long users,
                                          String message) {}
