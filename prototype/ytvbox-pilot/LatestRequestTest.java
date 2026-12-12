import com.github.tvbox.osc.util.LatestRequest;

public final class LatestRequestTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        LatestRequest gate = new LatestRequest();
        long first = gate.begin();
        long second = gate.begin();
        StringBuilder applied = new StringBuilder();
        check(!gate.commit(first, () -> applied.append("obsolete")), "late success must be ignored");
        check(!gate.commit(first, () -> applied.append("late error")), "late failure must be ignored");
        check(gate.commit(second, () -> applied.append("current")), "current result");
        gate.invalidate();
        check(!gate.commit(second, () -> applied.append("closed")), "closed session");
        long third = gate.begin();
        check(gate.commit(third, () -> applied.append("next")), "next session");
        check("currentnext".contentEquals(applied), "exact mutation order");
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean accepted = new java.util.concurrent.atomic.AtomicBoolean(true);
        long delayed = gate.begin();
        Thread worker = new Thread(() -> {
            try { release.await(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            accepted.set(gate.commit(delayed, () -> applied.append("stale worker")));
        });
        worker.start();
        long newer = gate.begin();
        release.countDown();
        worker.join(2000);
        check(!worker.isAlive() && !accepted.get(), "asynchronous obsolete worker");
        check(gate.isCurrent(newer), "newer request remains current");
        System.out.println("LATEST_REQUEST_TEST_OK");
    }
}
