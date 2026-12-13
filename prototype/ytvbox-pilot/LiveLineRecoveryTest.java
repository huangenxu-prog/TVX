import com.github.tvbox.osc.util.LiveLineRecovery;

public final class LiveLineRecoveryTest {
    private static void check(boolean value) {
        if (!value) throw new AssertionError("unexpected recovery state");
    }
    public static void main(String[] args) {
        LiveLineRecovery r = new LiveLineRecovery();
        check(r.onFailure(3));
        check(r.onFailure(3));
        check(!r.onFailure(3));
        check(r.isExhausted());
        check(!r.onFailure(3));
        r.reset();
        check(!r.isExhausted());
        check(!r.onFailure(1));
        check(r.isExhausted());
        r.reset();
        check(!r.onFailure(0));
        r.reset();
        check(r.onFailure(2));
        r.reset();
        check(r.onFailure(2));
        check(!r.onFailure(2));
        System.out.println("LIVE_LINE_RECOVERY_OK");
    }
}
