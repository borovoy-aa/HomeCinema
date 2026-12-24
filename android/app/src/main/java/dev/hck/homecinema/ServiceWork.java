package dev.hck.homecinema;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One serial supervisor across Android Service instances. No permanent idle thread. */
final class ServiceWork {
    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "node01-supervisor");
        thread.setDaemon(true);
        return thread;
    });

    ServiceWork() {
        executor.setRemoveOnCancelPolicy(true);
        executor.setKeepAliveTime(15, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
    }

    void execute(Runnable task) {
        executor.execute(task);
    }

    ScheduledFuture<?> repeat(Runnable task, long initialDelay, long delay, TimeUnit unit) {
        return executor.scheduleWithFixedDelay(task, initialDelay, delay, unit);
    }

    void shutdown() {
        executor.shutdownNow();
    }
}
