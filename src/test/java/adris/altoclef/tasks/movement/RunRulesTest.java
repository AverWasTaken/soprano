package adris.altoclef.tasks.movement;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RunRulesTest {

    private static final double KEEP = 4;

    @Test
    public void standsStillWhileTheyKeepAway() {
        assertFalse(RunRules.run(false, 10, KEEP, false));
        assertFalse(RunRules.run(false, KEEP + 0.5, KEEP, false));
    }

    @Test
    public void runsOnceTheyAreInsideTheLine() {
        assertTrue(RunRules.run(false, KEEP - 0.1, KEEP, false));
    }

    // someone sprinting at us gets the run a bit before the line, not once they are on it
    @Test
    public void startsEarlyForSomeoneComingAtUs() {
        assertTrue(RunRules.run(false, KEEP + 1, KEEP, true));
        assertFalse(RunRules.run(false, KEEP + RunRules.MARGIN + 0.1, KEEP, true));
    }

    // stop on the line and one step from them starts it again
    @Test
    public void aCalmPlayerHasToBeMarginPastTheLineBeforeWeStop() {
        assertTrue(RunRules.run(true, KEEP + 1, KEEP, false));
        assertFalse(RunRules.run(true, KEEP + RunRules.MARGIN, KEEP, false));
    }

    // someone still coming keeps the run going out to the ring, so it doesn't stop every second
    @Test
    public void keepsRunningWhileTheyKeepComing() {
        assertTrue(RunRules.run(true, KEEP + RunRules.MARGIN + 2, KEEP, true));
        assertTrue(RunRules.run(true, RunRules.ring(KEEP), KEEP, true));
        assertFalse(RunRules.run(true, RunRules.ring(KEEP) + RunRules.MARGIN, KEEP, true));
    }

    @Test
    public void noFlickerRightOnTheLine() {
        boolean running = false;
        // they creep in and sit just inside, then back off to just outside: one start, and no stop until past the margin
        running = RunRules.run(running, KEEP - 0.1, KEEP, false);
        assertTrue(running);
        running = RunRules.run(running, KEEP + 0.1, KEEP, false);
        assertTrue(running);
        running = RunRules.run(running, KEEP - 0.1, KEEP, false);
        assertTrue(running);
        running = RunRules.run(running, KEEP + RunRules.MARGIN + 0.1, KEEP, false);
        assertFalse(running);
    }

    @Test
    public void theRingIsPastTheStopLine() {
        assertTrue(RunRules.ring(KEEP) > KEEP + RunRules.MARGIN);
    }

    @Test
    public void aSillySettingStillKeepsSomeDistance() {
        assertEquals(1, RunRules.keep(0), 1e-9);
        assertEquals(1, RunRules.keep(-5), 1e-9);
        assertEquals(12, RunRules.keep(12), 1e-9);
    }

    @Test
    public void closingIsAboutSneakingSpeedAndUp() {
        assertFalse(RunRules.closing(0));
        assertFalse(RunRules.closing(-0.2));
        assertTrue(RunRules.closing(0.22));
    }

    // one jittery tick of them coming at us is not a chase, a few in a row are
    @Test
    public void smoothingNeedsAFewTicks() {
        double v = RunRules.smooth(0, 0.2);
        assertFalse(RunRules.closing(v));
        for (int i = 0; i < 5; i++) v = RunRules.smooth(v, 0.2);
        assertTrue(RunRules.closing(v));
    }

    @Test
    public void aPathEndingInsideTheLineIsStale() {
        assertTrue(RunRules.pathStale(KEEP - 1, KEEP));
        assertFalse(RunRules.pathStale(KEEP + 1, KEEP));
    }

    @Test
    public void anotherPlayerHasToBeClearlyCloserToTakeOver() {
        assertFalse(RunRules.switchTo(7, 6, KEEP));
        assertTrue(RunRules.switchTo(7, 5, KEEP));
        // both inside the line: the margin still holds, no swapping the run between two players
        assertFalse(RunRules.switchTo(3.5, 3, KEEP));
    }

    // idle with A at 4.4, B walks in to 3.6: B is the only one inside the line, the margin must not hide them
    @Test
    public void someoneCrossingTheLineTakesOverFromSomeoneOutsideIt() {
        assertTrue(RunRules.switchTo(4.4, 3.6, KEEP));
        assertTrue(RunRules.run(false, 3.6, KEEP, false));
        // right on the line counts as outside, so the guard is the same < keep the run uses
        assertFalse(RunRules.switchTo(4.4, 4.0, KEEP));
    }
}
