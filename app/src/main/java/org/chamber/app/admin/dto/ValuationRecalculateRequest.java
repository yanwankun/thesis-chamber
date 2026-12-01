package org.chamber.app.admin.dto;

import java.time.LocalDateTime;

/** 098 POST /admin/valuation/recalculate 请求。 */
public record ValuationRecalculateRequest(LocalDateTime from, LocalDateTime to) {}
