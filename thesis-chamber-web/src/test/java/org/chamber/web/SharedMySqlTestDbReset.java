package org.chamber.web;

import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;
import org.chamber.web.TestMySqlDatabases;

/**
 * 每个 surefire JVM 只执行一次：重建共享测试库 thesis_chamber_test。
 * 使用共享上下文的集成测试类因此始终从全新空库开始，与原 H2 DB_CLOSE_DELAY 语义一致。
 */
public class SharedMySqlTestDbReset implements LauncherSessionListener {

    @Override
    public void launcherSessionOpened(LauncherSession session) {
        TestMySqlDatabases.dropAndCreate("thesis_chamber_test");
    }
}
