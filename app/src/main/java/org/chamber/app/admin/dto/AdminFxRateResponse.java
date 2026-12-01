package org.chamber.app.admin.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record AdminFxRateResponse(
        String currency,
        String quoteCurrency,
        LocalDate rateDate,
        BigDecimal rate,
        boolean carried,
        LocalDate carriedFrom,
        String source,
        LocalDateTime fetchedAt,
        LocalDateTime appliedAt) {
}
