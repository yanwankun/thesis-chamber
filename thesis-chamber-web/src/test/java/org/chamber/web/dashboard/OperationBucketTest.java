package org.chamber.web.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.chamber.app.dashboard.OperationBucket;

class OperationBucketTest {
    @Test
    void alignsOperationsToFiveMinuteKlineBuckets() {
        assertThat(OperationBucket.klineBucket(LocalDateTime.of(2026, 12, 3, 9, 37, 42), "5M"))
                .isEqualTo(LocalDateTime.of(2026, 12, 3, 9, 35));
    }
}
