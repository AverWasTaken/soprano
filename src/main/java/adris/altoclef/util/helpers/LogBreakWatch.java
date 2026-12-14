package adris.altoclef.util.helpers;

// tracks one continuous swing at a log. anything that interrupts it (letting go of the swing, switching target, or a
// gap in ticking while eating/fighting) resets the count, so an interrupted chop is never mistaken for a refused break.
// a legitimate slow break still moves progress each tick, so only a stall in the progress triggers the give-up
public final class LogBreakWatch {
    private static final double PROGRESS_EPSILON = 1e-6;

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
        // a new target, a new attempt, or a gap in ticks means this is not one continuous swing
        if (target != targetKey || lastNow == LogProtectionWatch.NEVER || now != lastNow + 1) {
            target = targetKey;
            lastNow = now;
            continuous = 1;
            stalled = 1;
            bestProgress = progress;
            return continuous >= LogProtection.MAX_BREAK_TICKS || stalled >= LogProtection.NO_PROGRESS_TICKS;
        }
        lastNow = now;
        continuous++;
        if (progress > bestProgress + PROGRESS_EPSILON) {
            bestProgress = progress;
            stalled = 0;
        } else {
            stalled++;
        }
        return stalled >= LogProtection.NO_PROGRESS_TICKS || continuous >= LogProtection.MAX_BREAK_TICKS;
    }

    public void reset() {
        target = LogProtectionWatch.NEVER;
        lastNow = LogProtectionWatch.NEVER;
        continuous = 0;
        stalled = 0;
        bestProgress = 0;
    }
}
