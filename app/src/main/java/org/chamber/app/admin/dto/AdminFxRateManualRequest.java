package org.chamber.app.admin.dto;

import java.math.BigDecimal;

public record AdminFxRateManualRequest(BigDecimal rate, String reason) {
}
