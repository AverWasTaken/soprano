package adris.altoclef.ui.gui.mc;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CinematicFollowTest {
    private static final long FRAME = 50_000_000L;

    @Test
    public void followsTravelAcrossNorthWithoutSpinningAtEachBlockLook() {
        CinematicFollow shot = new CinematicFollow(179, 0);
        for (int i = 1; i <= 20; i++) {
            shot.update(0.15, -0.26, i % 2 == 0 ? 90 : -90, FRAME * i);
        }
        assertTrue(shot.yaw() > 180 && shot.yaw() < 182);
        assertTrue(shot.pitch() > 18 && shot.pitch() <= 22);
    }

    @Test
    public void turnSpeedIsBoundedAndIndependentOfFrameRate() {
        CinematicFollow slow = new CinematicFollow(0, 0);
        CinematicFollow fast = new CinematicFollow(0, 0);
        for (int i = 1; i <= 10; i++) {
            slow.update(-0.3, -0.3, 0, i * FRAME);
        }
        for (int i = 1; i <= 50; i++) {
            fast.update(-0.3, -0.3, 0, i * (FRAME / 5));
        }
        assertTrue(slow.yaw() > 0 && slow.yaw() <= 58);
        assertEquals(slow.yaw(), fast.yaw(), 0.001);
        assertEquals(slow.pitch(), fast.pitch(), 0.001);
    }

    @Test
    public void orbitHoldsThroughZeroMouseEventsThenEasesBack() {
        CinematicFollow shot = new CinematicFollow(0, 0);
        shot.turn(300, -100, 0);
        for (int i = 1; i <= 30; i++) {
            shot.turn(0, 0, i * FRAME);
            shot.update(0, 0.2, 0, i * FRAME);
        }
        assertEquals(45, shot.yaw(), 0.001);
        assertEquals(7, shot.pitch(), 0.001);
        shot.update(0, 0.2, 0, 40 * FRAME);
        assertTrue(shot.yaw() < 45 && shot.yaw() > 30);
        assertTrue(shot.pitch() > 7 && shot.pitch() < 14);
    }

    @Test
    public void neverEasesThroughWallsWhenClearanceChanges() {
        CinematicFollow shot = new CinematicFollow(0, 0);
        assertEquals(4, shot.distance(4), 0);
        shot.update(0, 0, 0, FRAME);
        assertEquals(0.5, shot.distance(0.5f), 0);
        shot.update(0, 0, 0, FRAME * 2);
        float eased = shot.distance(4);
        assertTrue(eased > 0.5 && eased < 4);
        shot.update(0, 0, 0, FRAME * 3);
        assertEquals(0.25, shot.distance(0.25f), 0);
    }

    @Test
    public void pullsBackAndLooksAlongTheRouteThenRecentersNearWalls() {
        CinematicFollow shot = new CinematicFollow(0, 0);
        assertEquals(3.2, shot.distance(shot.requestedDistance(4)), 0.001);
        float distance = 0;
        for (int i = 1; i <= 60; i++) {
            shot.update(0, 0.3, 0, FRAME * i);
            distance = shot.distance(shot.requestedDistance(4));
        }
        assertEquals(7.6, distance, 0.03);
        assertEquals(-28, shot.yaw(), 0.05);
        assertEquals(-12, shot.viewYaw(), 0.05);
        assertTrue(shot.viewPitch() < shot.pitch());
        assertEquals(1, shot.distance(1), 0);
        assertEquals(shot.yaw(), shot.viewYaw(), 0);
        assertEquals(shot.pitch(), shot.viewPitch(), 0);
    }
}
