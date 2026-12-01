package org.chamber.app.valuation;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;

/** 估值同名任务互斥锁：定时任务与手动重算抢不到即跳过。 */
@Component
public class ValuationTaskLock {
    private final ReentrantLock lock = new ReentrantLock();

    public boolean tryRun(Runnable task) {
        if (!lock.tryLock()) {
            return false;
        }
        try {
            task.run();
            return true;
        } finally {
            lock.unlock();
        }
    }

    public void runExclusive(Runnable task) {
        lock.lock();
        try {
            task.run();
        } finally {
            lock.unlock();
        }
    }
}
