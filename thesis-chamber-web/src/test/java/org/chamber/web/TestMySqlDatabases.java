package org.chamber.web;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 测试专用 MySQL 工具：在服务器级连接上 DROP/CREATE 独立测试库，绝不触碰开发库。
 * 凭据来自环境变量（本地由 .env 注入），禁止在代码中出现真实口令。
 */
final class TestMySqlDatabases {

    private static final String HOST = envOr("MYSQL_TEST_HOST", "127.0.0.1");
    private static final String PORT = envOr("MYSQL_TEST_PORT", "3306");
    private static final String USERNAME = envOr("MYSQL_TEST_USERNAME", "root");
    private static final String PASSWORD = firstNonBlank(
            System.getenv("MYSQL_TEST_PASSWORD"), System.getenv("MYSQL_ROOT_PASSWORD"), "");

    private TestMySqlDatabases() {
    }

    static String jdbcUrl(String database) {
        return "jdbc:mysql://" + HOST + ":" + PORT + "/" + database
                + "?createDatabaseIfNotExist=true&useUnicode=true&characterEncoding=utf8"
                + "&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true";
    }

    /** 丢弃并重建指定测试库，保证测试从全新空库开始（Flyway 会在启动时跑完整迁移链）。 */
    static void dropAndCreate(String database) {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:mysql://" + HOST + ":" + PORT + "/?useSSL=false&allowPublicKeyRetrieval=true",
                USERNAME, PASSWORD);
             Statement stmt = conn.createStatement()) {
            stmt.execute("DROP DATABASE IF EXISTS `" + database + "`");
            stmt.execute("CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        } catch (SQLException e) {
            throw new IllegalStateException("重置 MySQL 测试库失败: " + database
                    + "（确认 docker compose up -d mysql 已启动，且 .env 已加载出 MYSQL_ROOT_PASSWORD）", e);
        }
    }

    private static String envOr(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }
}
