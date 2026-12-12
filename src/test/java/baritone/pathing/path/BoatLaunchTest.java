package baritone.pathing.path;

import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BoatLaunchTest {
    private final Object world = new Object();
    private final Object player = new Object();
    private final Vec3 water = new Vec3(401, 62, 353);
    private final BoatLaunch launch = new BoatLaunch();

    @Test
    public void taskSwitchBetweenClickAndSpawnKeepsTheBoatEvenWithASpare() {
        launch.begin(world, player, water, 2, List.of(12));
        assertFalse("inventory has not updated yet", launch.inUse(world, player, water, 2));
        // Longer than the eight ticks between placement attempts, with no executor running.
        for (int tick = 0; tick < 20; tick++) {
            launch.advance(world, player);
            assertEquals(BoatLaunch.State.WAITING, launch.state());
            assertTrue(launch.inUse(world, player, water, 1));
        }
        assertFalse("already moored here", launch.claim(12, water));
        assertFalse("another boat farther along the river", launch.claim(13, water.add(5, 0, 0)));
        assertTrue(launch.claim(14, water));
        assertFalse("can't switch hulls", launch.claim(15, water));
        assertEquals(BoatLaunch.State.OUT, launch.state());
        assertTrue(launch.near(water.add(3, 1, 2)));
        assertTrue(launch.owns(14));
        launch.pickup();
        assertTrue("drop delay", launch.inUse(world, player, water, 1));
        assertFalse("back in the bag", launch.inUse(world, player, water, 2));
        launch.clear();
        assertFalse(launch.near(water));
    }

    @Test
    public void failedBoardingOnlyRecoversOurOwnEmptyNearbyBoatWithPickupEnabled() {
        launch.begin(world, player, water, 1, List.of(42));
        assertTrue(launch.claim(43, water));
        assertTrue(launch.canRecover(43, true, false, 2));
        assertFalse(launch.canRecover(42, true, false, 2));
        assertFalse(launch.canRecover(43, false, false, 2));
        assertFalse(launch.canRecover(43, true, true, 2));
        assertFalse(launch.canRecover(43, true, false, 10));
        launch.refuse();
        assertFalse(launch.inUse(world, player, water, 0));
        assertFalse(launch.canRecover(43, true, false, 2));
        assertEquals(BoatLaunch.State.REFUSED, launch.state());
        assertTrue(launch.near(water));
        assertFalse(launch.near(water.add(20, 0, 0)));
    }

    @Test
    public void lostSpawnAndSessionChangesReleaseTheReservation() {
        launch.begin(world, player, water, 1, List.of());
        for (int tick = 0; tick < 61; tick++) {
            launch.advance(world, player);
        }
        assertEquals(BoatLaunch.State.NONE, launch.state());
        assertFalse(launch.inUse(world, player, water, 0));
        launch.begin(world, player, water, 1, List.of());
        launch.advance(new Object(), player);
        assertFalse(launch.claim(44, water));
        launch.begin(world, player, water, 1, List.of());
        assertTrue(launch.claim(45, water));
        launch.advance(world, new Object());
        assertFalse(launch.owns(45));
        assertFalse(launch.near(water));
    }
}
