package org.chamber.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.chamber.app.market.TradingSessionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 021 验收：精确时段、大类兜底、跨午夜和错误配置。 */
@ActiveProfiles("test")
@SpringBootTest
class TradingSessionRegistryTest {
    @Autowired
    TradingSessionRegistry registry;
    @Autowired
    JdbcTemplate jdbc;

    private static Instant at(int year, int month, int day, int hour, int minute) {
        return java.time.ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneId.of("Asia/Shanghai")).toInstant();
    }

    @Test
    void aShareLunchBreakIsClosedAndAfternoonIsOpen() {
        var lunch = registry.resolve("SSE", "STOCK", at(2026, 11, 25, 12, 0));
        var afternoon = registry.resolve("SSE", "STOCK", at(2026, 11, 25, 13, 30));
        assertThat(lunch.open()).isFalse();
        assertThat(lunch.source()).isEqualTo(TradingSessionRegistry.Source.MARKET);
        assertThat(afternoon.open()).isTrue();
        assertThat(afternoon.description()).contains("09:30");
    }

    @Test
    void fridayNightSessionContinuesIntoSaturday() {
        var fridayNight = registry.resolve("SGE", "GOLD", at(2026, 11, 27, 23, 0));
        var saturdayMorning = registry.resolve("SGE", "GOLD", at(2026, 11, 28, 1, 0));
        var saturdayAfterSession = registry.resolve("SGE", "GOLD", at(2026, 11, 28, 3, 0));
        assertThat(fridayNight.open()).isTrue();
        assertThat(saturdayMorning.open()).isTrue();
        assertThat(saturdayAfterSession.open()).isFalse();
    }

    @Test
    void missingBothConfigsFailsOpen() {
        var resolved = registry.resolve("__missing__", "__missing_class__", Instant.now());
        assertThat(resolved.source()).isEqualTo(TradingSessionRegistry.Source.FAIL_OPEN);
        assertThat(resolved.open()).isTrue();
        assertThat(resolved.sessionConfigText()).isNull();
    }

    @Test
    void invalidConfigurationFailsFast() {
        jdbc.update("UPDATE sys_asset_class SET fallback_session = ? WHERE class_code = ?",
                "{\"days\":[1,8],\"allDay\":true}", "STOCK");
        assertThatThrownBy(() -> registry.reload())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("days");
        // 恢复种子，避免影响共享测试数据库中的其他用例。
        jdbc.update("UPDATE sys_asset_class SET fallback_session = ? WHERE class_code = ?",
                "{\"days\":[1,2,3,4,5],\"allDay\":true}", "STOCK");
        registry.reload();
    }
}


