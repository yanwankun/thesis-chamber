package org.chamber.app.admin.dto;

import java.time.LocalDate;

public record AdminFxRateSyncRequest(String currency, LocalDate from, LocalDate to) {
}
