package adris.altoclef.util.helpers;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LogBreakWatchTest {
    private static final long TARGET = 12345L;

    @Test
    public void aBreakWithNoProgressTimesOut() {
        LogBreakWatch watch = new LogBreakWatch();
        for (int i = 0; i < LogProtection.NO_PROGRESS_TICKS - 1; i++) {
            assertFalse(watch.tick(TARGET, true, 0, 100 + i));
        }
        assertTrue(watch.tick(TARGET, true, 0, 100 + LogProtection.NO_PROGRESS_TICKS - 1));
    }

    @Test
    public void anInterruptedChopResetsTheTimer() {
        LogBreakWatch watch = new LogBreakWatch();
        long now = 0;
        for (int i = 0; i < 80; i++) {
            assertFalse(watch.tick(TARGET, true, 0, now++));
        }
        // the player stopped swinging (a fight, a meal, letting go)
        assertFalse(watch.tick(TARGET, false, 0, now++));
        for (int i = 0; i < LogProtection.NO_PROGRESS_TICKS - 1; i++) {
            assertFalse(watch.tick(TARGET, true, 0, now++));
        }
        assertTrue("a fresh continuous swing still gets its full timeout", watch.tick(TARGET, true, 0, now));
    }

    @Test
    public void aGapBetweenTicksIsAlsoAnInterruption() {
        LogBreakWatch watch = new LogBreakWatch();
        long now = 0;
        for (int i = 0; i < 100; i++) {
            assertFalse(watch.tick(TARGET, true, 0, now++));
        }
        // no tick arrived for 50 ticks while another task had the wheel
        now += 50;
        for (int i = 0; i < LogProtection.NO_PROGRESS_TICKS - 1; i++) {
            assertFalse(watch.tick(TARGET, true, 0, now++));
        }
        assertTrue(watch.tick(TARGET, true, 0, now));
    }

    @Test
    public void aSmallClockJumpKeepsTheSwingAlive() {
        LogBreakWatch watch = new LogBreakWatch();
        for (int i = 0; i < 60; i++) {
            assertFalse(watch.tick(TARGET, true, 0, i));
        }
        // the server's time update jumps the client clock forward a few ticks
        long now = 63;
        assertFalse(watch.tick(TARGET, true, 0, now++));
        for (int i = 0; i < 55; i++) {
            assertFalse(watch.tick(TARGET, true, 0, now++));
        }
        assertTrue("the jump counted as part of the same continuous swing", watch.tick(TARGET, true, 0, now));
    }

    @Test
    public void switchingTargetsResetsTheTimer() {
        LogBreakWatch watch = new LogBreakWatch();
        long now = 0;
        for (int i = 0; i < 100; i++) {
            assertFalse(watch.tick(TARGET, true, 0, now++));
        }
        for (int i = 0; i < LogProtection.NO_PROGRESS_TICKS - 1; i++) {
            assertFalse("another log starts over", watch.tick(TARGET + 1, true, 0, now++));
        }
        assertTrue(watch.tick(TARGET + 1, true, 0, now));
    }

    @Test
    public void aSlowLegitimateBreakNeverTimesOut() {
        // 2500 ticks is 125 s, well past even breaking wood underwater while not on the ground
        LogBreakWatch watch = new LogBreakWatch();
        int ticks = 2500;
        for (int i = 0; i < ticks; i++) {
            double progress = (double) i / ticks;
            assertFalse(watch.tick(TARGET, true, progress, i));
        }
        // progress moving every tick is never a stall, even if the cap was close
        assertFalse(watch.tick(TARGET, true, 0.9999, ticks));
    }
}
