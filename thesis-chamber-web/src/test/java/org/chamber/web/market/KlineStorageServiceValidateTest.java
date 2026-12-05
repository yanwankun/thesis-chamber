package org.chamber.web.market;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.chamber.dao.market.MktKline;
import org.chamber.app.market.KlineStorageService;

class KlineStorageServiceValidateTest {
    private static final LocalDateTime BASE = LocalDateTime.of(2026, 11, 30, 0, 0);

    private static MktKline bar(String interval, LocalDateTime bucketStart) {
        MktKline row = new MktKline();
        row.setIntervalCode(interval);
        row.setBucketStart(bucketStart);
        row.setOpen(new BigDecimal("10"));
        row.setHigh(new BigDecimal("11"));
        row.setLow(new BigDecimal("9"));
        row.setClose(new BigDecimal("10.5"));
        return row;
    }

    @Test
    void acceptsLocalMidnightDailyBucket() {
        assertThatCode(() -> KlineStorageService.validate(bar("1D", BASE)))
                .doesNotThrowAnyException();
    }

    @Test
    void acceptsUtcMidnightDailyBucketMappedToLocalTime() {
        LocalTime utcMidnightLocal = LocalDateTime.ofInstant(
                java.time.Instant.EPOCH, ZoneId.systemDefault()).toLocalTime();
        LocalDateTime bucket = BASE.withHour(utcMidnightLocal.getHour());

        assertThatCode(() -> KlineStorageService.validate(bar("1D", bucket)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsMisalignedDailyBucket() {
        assertThatThrownBy(() -> KlineStorageService.validate(bar("1D", BASE.withHour(9))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsAlignedFiveMinuteBucketAndRejectsMisalignedBucket() {
        assertThatCode(() -> KlineStorageService.validate(bar("5M", BASE.withHour(9).withMinute(35))))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> KlineStorageService.validate(bar("5M", BASE.withHour(9).withMinute(37))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5M");
    }

    @Test
    void rejectsNegativeOhlc() {
        MktKline negative = bar("1D", BASE);
        negative.setOpen(new BigDecimal("-10.03"));
        negative.setHigh(new BigDecimal("-9.98"));
        negative.setLow(new BigDecimal("-10.38"));
        negative.setClose(new BigDecimal("-10.33"));

        assertThatThrownBy(() -> KlineStorageService.validate(negative))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能为负");
    }

    @Test
    void rejectsNonWholeHourBucket() {
        assertThatThrownBy(() -> KlineStorageService.validate(bar("1H", BASE.withMinute(30))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
