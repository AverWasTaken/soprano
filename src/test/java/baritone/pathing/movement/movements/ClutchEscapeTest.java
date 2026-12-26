/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.pathing.movement.movements;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.*;

public class ClutchEscapeTest {

    private static final double EYE = 1.62, RANGE = 2.9, REACH = 4.4;

    // a boat on the floor at y 0, right under us
    private static AABB boat() {
        return new AABB(-0.6875, 0, -0.6875, 0.6875, 0.5625, 0.6875);
    }

    // walk off something this high and take the first tick where the floor is in reach. null if that's too late for the boat
    private static Vec3 clutch(double drop, int lag) {
        Vec3 feet = new Vec3(0, drop, 0), vel = new Vec3(0, LadderClutch.WALK_OFF_VY, 0);
        while (feet.y > 0) {
            if (feet.y + EYE <= REACH) {
                return ClutchEscape.mount(feet, vel, EYE, boat(), RANGE, lag, 0);
            }
            feet = feet.add(vel);
            vel = ClutchEscape.drag(vel);
        }
        return null;
    }

    @Test
    public void boatFitsInTheLastThreeBlocks() {
        assertNotNull(clutch(22, 1));
        // 1.6 blocks a tick, there's room for one answer and not for two
        assertNull(clutch(22, 2));
        // slow enough to miss one
        assertNotNull(clutch(7, 2));
    }

    @Test
    public void terminalVelocityIsTooFastForABoat() {
        assertNull(ClutchEscape.mount(new Vec3(0, 2.7, 0), new Vec3(0, -3.9, 0), EYE, boat(), RANGE, 1, 0));
    }

    @Test
    public void landingOnTheBoatIsNotSittingInIt() {
        // there after one tick but not in range yet, and the next move puts our feet on the lid
        Vec3 feet = new Vec3(0, 4, 0), vel = new Vec3(0, -1.9, 0);
        assertNull(ClutchEscape.mount(feet, vel, EYE, boat(), RANGE, 1, 0));
        // same fall next to it instead of over it
        assertNotNull(ClutchEscape.mount(feet, vel, EYE, boat().move(1.2, 0, 0), RANGE, 1, 0));
    }

    @Test
    public void ledgeBoatWorksOverTheVoid() {
        AABB ledge = boat().move(1.6, 0, 0);
        assertNotNull(ClutchEscape.mount(new Vec3(0, -0.5, 0), new Vec3(0, -0.4, 0), EYE, ledge, RANGE, 1, Double.NEGATIVE_INFINITY));
        // drifting away from it faster than it can show up
        assertNull(ClutchEscape.mount(new Vec3(0, -0.5, 0), new Vec3(-1.5, -1.5, 0), EYE, ledge, RANGE, 2, Double.NEGATIVE_INFINITY));
    }

    @Test
    public void localhostPingIsOneTick() {
        assertEquals(1, ClutchEscape.lag(0));
        assertEquals(1, ClutchEscape.lag(45));
        assertEquals(2, ClutchEscape.lag(80));
        assertEquals(4, ClutchEscape.lag(180));
    }

    // straight down from a fall that's already going, floor at y 0
    private static ClutchEscape.Flight down(double feet, double vy) {
        return ClutchEscape.fly(new Vec3(0, feet + EYE - 0.1, 0), new Vec3(0, vy - ClutchEscape.PEARL_SPEED, 0), 60, (a, b) -> b.y <= 0, (a, b) -> false);
    }

    private static int ticksToLand(double feet, double vy) {
        Vec3 pos = new Vec3(0, feet, 0), vel = new Vec3(0, vy, 0);
        int t = 0;
        while (pos.y > 0) {
            pos = pos.add(vel);
            vel = ClutchEscape.drag(vel);
            t++;
        }
        return t;
    }

    @Test
    public void pearlBeatsUsDown() {
        for (double feet : new double[]{15, 22, 34, 60, 120}) {
            ClutchEscape.Flight f = down(feet, -0.4);
            assertNotNull(f);
            assertTrue("from " + feet, f.ticks() + 2 <= ticksToLand(feet, -0.4));
            // the tick before it hit, so above the floor, but never a whole fall above it
            assertTrue(f.before().y > 0 && f.before().y < 6);
        }
        // three blocks off the floor it's a tie
        assertTrue(down(3, -1.5).ticks() + 2 > ticksToLand(3, -1.5));
    }

    @Test
    public void somePitchReachesTheLedgeAhead() {
        // a ledge 6 blocks down that starts 5.5 ahead and goes on for 11. where the pearl was before it hit is what counts,
        // so hitting the front of it is no good
        int good = 0;
        for (float pitch : ClutchEscape.SWEEP) {
            Vec3 vel = Vec3.directionFromRotation(pitch, 0).scale(ClutchEscape.PEARL_SPEED).add(0, -0.3, 0);
            ClutchEscape.Flight f = ClutchEscape.fly(new Vec3(0, 6 + EYE - 0.1, 0), vel, 60,
                    (a, b) -> b.y <= 0 && b.z >= 5.5 && b.z < 16.5, (a, b) -> b.y < -30);
            if (f != null && f.before().z > 6 && f.before().z < 16 && f.before().y < 6) {
                good++;
            }
        }
        assertTrue(good >= 2);
    }

    @Test
    public void pearlTakesGravityAndDragBeforeItMoves() {
        ClutchEscape.Flight f = ClutchEscape.fly(Vec3.ZERO, new Vec3(1, 0, 0), 5, (a, b) -> a.x > 0, (a, b) -> false);
        assertEquals(2, f.ticks());
        assertEquals(0.99, f.before().x, 1e-6);
        assertEquals(-0.0297, f.before().y, 1e-6);
    }

    @Test
    public void pearlGivesUp() {
        assertNull(ClutchEscape.fly(Vec3.ZERO, new Vec3(1, 0, 0), 5, (a, b) -> false, (a, b) -> false));
        assertNull(ClutchEscape.fly(Vec3.ZERO, new Vec3(1, 0, 0), 5, (a, b) -> a.x > 2, (a, b) -> b.x > 1));
    }

    @Test
    public void onlyPayForItWhenItSavesSomething() {
        assertTrue(ClutchEscape.worth(19, 20, 5));
        assertFalse(ClutchEscape.worth(6, 20, 5));
        // 6 is a lot when 6 is all there is
        assertTrue(ClutchEscape.worth(6, 6, 5));
        assertFalse(ClutchEscape.worth(100, 5, 5));
        assertTrue(ClutchEscape.worth(Double.POSITIVE_INFINITY, 5.5, 5));
        assertEquals(0, ClutchEscape.fallDamage(3.9), 0);
        assertEquals(1, ClutchEscape.fallDamage(4), 0);
    }

    @Test
    public void teleportsAreNotFalling() {
        Vec3 vel = new Vec3(0.1, -1.2, 0), next = ClutchEscape.drag(vel);
        assertFalse(ClutchEscape.teleported(Vec3.ZERO, vel, vel, next));
        // same spot more or less, but standing still
        assertTrue(ClutchEscape.teleported(Vec3.ZERO, vel, vel, Vec3.ZERO));
        assertTrue(ClutchEscape.teleported(Vec3.ZERO, vel, new Vec3(0, -9, 0), next));
    }

    @Test
    public void looksWhereItPoints() {
        // straight down keeps the yaw
        assertArrayEquals(new float[]{37, 90}, ClutchEscape.look(new Vec3(0, 5, 0), Vec3.ZERO, 37), 1e-3F);
        // +z is 0, +x is -90
        assertArrayEquals(new float[]{0, 0}, ClutchEscape.look(Vec3.ZERO, new Vec3(0, 0, 3), 10), 1e-3F);
        assertArrayEquals(new float[]{-90, 45}, ClutchEscape.look(Vec3.ZERO, new Vec3(3, -3, 0), 0), 1e-3F);
        // the short way round, a yaw of 350 doesn't spin all the way back
        assertEquals(360, ClutchEscape.look(Vec3.ZERO, new Vec3(0, 0, 3), 350)[0], 1e-3F);
    }
}
