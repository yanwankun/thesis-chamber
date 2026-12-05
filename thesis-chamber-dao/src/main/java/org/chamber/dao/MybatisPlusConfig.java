package org.chamber.dao.web;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.handler.TenantLineHandler;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.LongValue;
import org.chamber.domain.shared.context.TenantContext;
import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * 006 租户基础设施：
 * - TenantLineInnerInterceptor 强制注入 user_id（FR-113 数据层实现载体）；
 * - 全局表（sys_* / mkt_*）不参与租户过滤；
 * - TenantLine 必须在 Pagination 之前注册。
 */
@Configuration
@MapperScan(basePackages = "org.chamber", annotationClass = Mapper.class)
public class MybatisPlusConfig {

    /** 全局表白名单（技术方案 §3.1：4 张 sys_* + 7 张 mkt_*）。 */
    private static final Set<String> GLOBAL_TABLES = Set.of(
            "sys_user", "sys_system_config", "sys_audit_log", "sys_asset_class",
            "mkt_market", "mkt_instrument", "mkt_price_snapshot",
            "mkt_fx_currency", "mkt_fx_rate", "mkt_kline", "mkt_provider_health");

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantLineHandler() {
            @Override
            public Expression getTenantId() {
                return new LongValue(TenantContext.requireUserId());
            }

            @Override
            public boolean ignoreTable(String tableName) {
                return GLOBAL_TABLES.contains(tableName.toLowerCase());
            }

            @Override
            public String getTenantIdColumn() {
                return "user_id";
            }
        }));
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}