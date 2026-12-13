package com.github.tvbox.osc.util;

/** Bound a recovery cycle to the selected channel; never select another channel. */
public final class LiveLineRecovery {
    private int failures;
    private boolean exhausted;

    public boolean onFailure(int sourceCount) {
        if (exhausted) return false;
        if (sourceCount <= 0 || ++failures >= sourceCount) {
            exhausted = true;
            return false;
        }
        return true;
    }

    public boolean isExhausted() { return exhausted; }

    public void reset() {
        failures = 0;
        exhausted = false;
    }
}
