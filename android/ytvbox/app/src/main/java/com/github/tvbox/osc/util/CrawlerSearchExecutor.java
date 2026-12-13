package com.github.tvbox.osc.util;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Bounds aggregate crawler searches even when a plugin ignores interruption. */
public final class CrawlerSearchExecutor {
    private final ThreadPoolExecutor pool;

    public CrawlerSearchExecutor(int workers) {
        pool = new ThreadPoolExecutor(workers, workers, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(workers));
        pool.allowCoreThreadTimeOut(true);
    }

    public <T> T call(Callable<T> work, long timeout, TimeUnit unit) {
        FutureTask<T> task = new FutureTask<>(work);
        try {
            pool.execute(task);
            return task.get(timeout, unit);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RejectedExecutionException | ExecutionException | TimeoutException failed) {
            return null;
        } finally {
            if (!task.isDone()) task.cancel(true);
            // Cancelled queued work should not occupy the limited queue.
            pool.remove(task);
        }
    }

    public void shutdown() { pool.shutdownNow(); }
}
