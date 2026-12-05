package org.chamber.app.admin.dto;

import java.time.LocalDate;
import java.util.List;

public record AdminFxRateSyncResponse(
        String currency,
        LocalDate from,
        LocalDate to,
        boolean providerEnabled,
        int requested,
        int succeeded,
        int failed,
        List<Item> items) {

    public record Item(
            String currency,
            LocalDate date,
            boolean success,
            String rate,
            String mode,
            String message) {
    }
}
