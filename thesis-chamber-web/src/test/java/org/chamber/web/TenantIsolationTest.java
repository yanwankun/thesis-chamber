package org.chamber.web;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.chamber.domain.shared.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.chamber.web.TenantSample;
import org.chamber.web.TenantSampleMapper;

/** 006 验收：跨用户查询隔离、写入注入 user_id、上下文缺失与清理行为。 */
@ActiveProfiles("test")
@SpringBootTest
class TenantIsolationTest {

    @Autowired
    TenantSampleMapper mapper;

    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void createTable() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS t_tenant_sample (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  user_id BIGINT NOT NULL,
                  name VARCHAR(64) NOT NULL,
                  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                  updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbc.execute("DELETE FROM t_tenant_sample");
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void insertInjectsTenantIdAndRowsAreIsolated() {
        TenantContext.set(1001L);
        mapper.insert(new TenantSample("alice-row"));

        TenantContext.set(2002L);
        mapper.insert(new TenantSample("bob-row"));

        // alice 只能看见自己的行，user_id 由插件注入
        TenantContext.set(1001L);
        List<TenantSample> aliceRows = mapper.selectList(new QueryWrapper<>());
        assertThat(aliceRows).hasSize(1);
        assertThat(aliceRows.get(0).name).isEqualTo("alice-row");
        assertThat(aliceRows.get(0).userId).isEqualTo(1001L);

        // bob 看不见 alice 的行
        TenantContext.set(2002L);
        assertThat(mapper.selectList(new QueryWrapper<>()))
                .hasSize(1)
                .first().extracting(TenantSample::getName).isEqualTo("bob-row");
    }

    @Test
    void missingContextIsRejected() {
        assertThatThrownBy(() -> mapper.selectList(new QueryWrapper<>()))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("租户上下文缺失：请求未完成认证");
    }

    @Test
    void contextClearPreventsCrossUserLeak() {
        TenantContext.set(1001L);
        assertThat(TenantContext.requireUserId()).isEqualTo(1001L);
        TenantContext.clear();
        assertThatThrownBy(TenantContext::requireUserId)
                .isInstanceOf(IllegalStateException.class);
    }
}