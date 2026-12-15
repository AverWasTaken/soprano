package adris.altoclef.util.helpers;

// tracks one continuous swing at a log. anything that interrupts it (letting go of the swing, switching target, or a
// gap in ticking while eating/fighting) resets the count, so an interrupted chop is never mistaken for a refused break.
// a legitimate slow break still moves progress each tick, so only a stall in the progress triggers the give-up
public final class LogBreakWatch {
    private static final double PROGRESS_EPSILON = 1e-6;
    // server time corrections can make the client clock jump a few ticks; a bigger gap is a real interruption
    private static final long MAX_CLOCK_JUMP = 5;

    private long target = LogProtectionWatch.NEVER;
    private long lastNow = LogProtectionWatch.NEVER;
    private int continuous;
    private int stalled;
    private double bestProgress;

    public boolean tick(long targetKey, boolean swinging, double progress, long now) {
        if (!swinging) {
            reset();
            return false;
        }
        if (target != targetKey || lastNow == LogProtectionWatch.NEVER) {
            return start(targetKey, progress, now);
        }
        long delta = now - lastNow;
        if (delta > MAX_CLOCK_JUMP || delta < -MAX_CLOCK_JUMP) {
            return start(targetKey, progress, now);
        }
        if (delta <= 0) {
            // duplicate tick or a small backward correction: keep the swing going and update progress if it moved
            lastNow = now;
            if (progress > bestProgress + PROGRESS_EPSILON) {
                bestProgress = progress;
                stalled = 0;
            }
            return stalled >= LogProtection.NO_PROGRESS_TICKS || continuous >= LogProtection.MAX_BREAK_TICKS;
        }
        lastNow = now;
        int ticks = (int) delta;
        continuous += ticks;
        if (progress > bestProgress + PROGRESS_EPSILON) {
            bestProgress = progress;
            stalled = 0;
        } else {
            stalled += ticks;
        }
        return stalled >= LogProtection.NO_PROGRESS_TICKS || continuous >= LogProtection.MAX_BREAK_TICKS;
    }

    private boolean start(long targetKey, double progress, long now) {
        target = targetKey;
        lastNow = now;
        continuous = 1;
        stalled = 1;
        bestProgress = progress;
        return continuous >= LogProtection.MAX_BREAK_TICKS || stalled >= LogProtection.NO_PROGRESS_TICKS;
    }

    public void reset() {
        target = LogProtectionWatch.NEVER;
        lastNow = LogProtectionWatch.NEVER;
        continuous = 0;
        stalled = 0;
        bestProgress = 0;
    }
}
