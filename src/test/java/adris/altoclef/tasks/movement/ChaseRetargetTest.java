package adris.altoclef.tasks.movement;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChaseRetargetTest {

    @Test
    public void aRunnerAheadNeedsMorePathWithoutCancellingTheCurrentOne() {
        // Vectors from us to the path end and to the runner, in blocks.
        assertTrue(ChaseRetarget.continues(0, 6, 0, 10));
        assertTrue(ChaseRetarget.continues(4, 4, 7, 8));
        assertTrue(ChaseRetarget.continues(-5, 0, -9, 1));
        assertFalse(ChaseRetarget.continues(0, 6, 5, 4));
        assertFalse(ChaseRetarget.continues(0, 6, 0, -3));
        assertFalse(ChaseRetarget.continues(0, 9, 0, 3));
    }

    @Test
    public void onlyCatchUpToAStraightRunnerOutOfReach() {
        assertTrue(ChaseRetarget.pullingAway(0, 5, 0, .28, false));
        assertTrue(ChaseRetarget.pullingAway(0, 3.57, 0, .28, false));
        assertTrue(ChaseRetarget.pullingAway(-3, 3, -.2, .2, false));
        assertFalse(ChaseRetarget.pullingAway(0, 5, 0, -.28, false));
        assertFalse(ChaseRetarget.pullingAway(0, 5, .28, 0, false));
        assertFalse(ChaseRetarget.pullingAway(0, 5, 0, 0, false));
        assertFalse(ChaseRetarget.pullingAway(0, 3, 0, .28, false));
        assertTrue(ChaseRetarget.pullingAway(0, 2.9, 0, .28, true));
        assertFalse(ChaseRetarget.pullingAway(0, 2, 0, .28, true));
        assertFalse(ChaseRetarget.pullingAway(0, 5, 0, 6, true));
    }

    @Test
    public void straightChaseExtendsInBatches() {
        double anchor = 0;
        int searches = 0;
        for (int tick = 1; tick <= 160; tick++) {
            double along = tick * .28;
            if (ChaseRetarget.extend(along - anchor, 8)) {
                anchor = along;
                searches++;
            }
            assertTrue(along - anchor < 5);
        }
        assertTrue(searches > 3 && searches <= 15);
    }

    // the friend turned 4 blocks off the spot the path was planned to, 8 blocks from us: replan
    @Test
    public void aTurnPastTheLineReplans() {
        ChaseRetarget r = new ChaseRetarget();
        assertTrue(r.due(100, 4, 4, 8));
    }

    @Test
    public void aSmallDriftIsLeftToTheFollowGoal() {
        ChaseRetarget r = new ChaseRetarget();
        assertFalse(r.due(100, 2, 2, 8));
    }

    // two blocks at five is a different direction, at forty it is noise
    @Test
    public void theLineGrowsWithRange() {
        assertEquals(ChaseRetarget.MIN_DRIFT, ChaseRetarget.line(5), 1e-9);
        assertEquals(12, ChaseRetarget.line(40), 1e-9);
        ChaseRetarget r = new ChaseRetarget();
        assertFalse(r.due(100, 6, 6, 40));
        assertTrue(r.due(100, 13, 13, 40));
    }

    // a partial path to someone far off ends nowhere near them on purpose. they haven't moved, nothing to replan
    @Test
    public void aPartialPathToSomeoneStandingStillIsNotStale() {
        ChaseRetarget r = new ChaseRetarget();
        assertFalse(r.due(100, 0, 30, 50));
    }

    // a planned-ahead segment already ends on them even though it carries the old goal
    @Test
    public void aPathThatAlreadyEndsOnThemIsNotStale() {
        ChaseRetarget r = new ChaseRetarget();
        assertFalse(r.due(100, 9, 1, 10));
    }

    @Test
    public void notMoreThanOncePerGap() {
        ChaseRetarget r = new ChaseRetarget();
        assertTrue(r.due(100, 5, 5, 6));
        for (long t = 101; t < 100 + ChaseRetarget.GAP_TICKS; t++) {
            assertFalse("replanned again at " + t, r.due(t, 5, 5, 6));
        }
        assertTrue(r.due(100 + ChaseRetarget.GAP_TICKS, 5, 5, 6));
    }

    // a lost replan (the path still carries the old spot) is asked again on the next gap, not never
    @Test
    public void aReplanThatDidNotLandIsAskedAgain() {
        ChaseRetarget r = new ChaseRetarget();
        assertTrue(r.due(0, 5, 5, 6));
        assertTrue(r.due(ChaseRetarget.GAP_TICKS, 6, 6, 6));
    }

    @Test
    public void aClockThatWentBackDoesNotHoldItForever() {
        ChaseRetarget r = new ChaseRetarget();
        assertTrue(r.due(5000, 5, 5, 6));
        assertTrue(r.due(3, 5, 5, 6));
    }

    @Test
    public void resetForgetsTheGap() {
        ChaseRetarget r = new ChaseRetarget();
        assertTrue(r.due(100, 5, 5, 6));
        r.reset();
        assertTrue(r.due(101, 5, 5, 6));
    }
}
