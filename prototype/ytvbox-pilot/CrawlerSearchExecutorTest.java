import com.github.tvbox.osc.util.CrawlerSearchExecutor;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class CrawlerSearchExecutorTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        CrawlerSearchExecutor executor = new CrawlerSearchExecutor(2);
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        AtomicInteger finished = new AtomicInteger();
        Runnable caller = () -> {
            String result = executor.call(() -> {
                started.incrementAndGet();
                entered.countDown();
                // Deliberately simulate a plugin that ignores cancellation.
                while (release.getCount() != 0) {
                    try { release.await(); } catch (InterruptedException ignored) { }
                }
                finished.incrementAndGet();
                return "late";
            }, 150, TimeUnit.MILLISECONDS);
            check(result == null, "timeout returned late value");
        };
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread first = new Thread(caller);
        Thread second = new Thread(caller);
        first.setUncaughtExceptionHandler((thread, error) -> failure.set(error));
        second.setUncaughtExceptionHandler((thread, error) -> failure.set(error));
        try {
            first.start();
            second.start();
            check(entered.await(3, TimeUnit.SECONDS), "workers did not start");
            first.join(3000);
            second.join(3000);
            check(!first.isAlive() && !second.isAlive() && failure.get() == null, "callers did not time out");
            for (int i = 0; i < 20; i++) {
                String result = executor.call(() -> {
                    started.incrementAndGet();
                    return "unexpected";
                }, 10, TimeUnit.MILLISECONDS);
                check(result == null, "blocked worker returned a value");
            }
            check(started.get() == 2, "unresponsive plugins spawned additional workers");
            release.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (finished.get() != 2 && System.nanoTime() < deadline) Thread.sleep(10);
            check(finished.get() == 2, "blocked workers did not exit");
            check("healthy".equals(executor.call(() -> "healthy", 3, TimeUnit.SECONDS)),
                    "cancelled queued work prevented recovery");
            check(started.get() == 2, "cancelled queued work unexpectedly executed");
        } finally {
            release.countDown();
            executor.shutdown();
        }
        System.out.println("CRAWLER_SEARCH_EXECUTOR_TEST_OK");
    }
}
