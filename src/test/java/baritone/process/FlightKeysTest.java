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

package baritone.process;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FlightKeysTest {

    private static final double FLY = 0.05F;

    // LocalPlayer.modifyInput and aiStep, Entity.moveRelative and Player.travel, for somebody flying in open air
    private static final class Flyer {
        double x, y, z, vx, vy, vz;

        void tick(FlightKeys keys, double yawDegrees) {
            tick(keys, yawDegrees, FLY);
        }

        void tick(FlightKeys keys, double yawDegrees, double flySpeed) {
            double left = keys.left() * 0.98;
            double forward = keys.forward() * 0.98;
            double length = Math.hypot(left, forward);
            if (length > 0) {
                double stretched = Math.min(1, length * length / Math.max(Math.abs(left), Math.abs(forward)));
                left *= stretched / length;
                forward *= stretched / length;
            }
            vy += ((keys.up() ? 1 : 0) - (keys.down() ? 1 : 0)) * FLY * FlightKeys.VERTICAL;
            double yaw = Math.toRadians(yawDegrees);
            vx += (left * Math.cos(yaw) - forward * Math.sin(yaw)) * flySpeed;
            vz += (forward * Math.cos(yaw) + left * Math.sin(yaw)) * flySpeed;
            x += vx;
            y += vy;
            z += vz;
            vx = settle(vx * FlightKeys.DRAG);
            vy = settle(vy * FlightKeys.DRAG_Y);
            vz = settle(vz * FlightKeys.DRAG);
        }

        private static double settle(double v) {
            return Math.abs(v) < 0.003 ? 0 : v;
        }

        FlightKeys toward(double tx, double ty, double tz, double yaw) {
            return FlightKeys.toward(tx - x, ty - y, tz - z, vx, vy, vz, yaw, FLY, FLY * FlightKeys.VERTICAL);
        }
    }

    // ticks till it's there and stays there
    private static int fly(Flyer flyer, double tx, double ty, double tz, double yaw) {
        int there = -1;
        for (int tick = 0; tick < 400; tick++) {
            boolean close = Math.hypot(tx - flyer.x, tz - flyer.z) <= 0.05 && Math.abs(ty - flyer.y) <= CreativeFlight.HOVER_SLOP;
            if (!close) {
                there = -1;
            } else if (there < 0) {
                there = tick;
            }
            flyer.tick(flyer.toward(tx, ty, tz, yaw), yaw);
        }
        return there;
    }

    @Test
    public void stopsWhereItShouldWhicheverWayItLooks() {
        double[][] trips = {{1, 0, 0}, {0.3, 0, 0.2}, {4, 2, -3}, {-12, 7, 5}, {30, -20, 30}, {0, 1, 0}, {0, 0, -1}, {-0.1, -3, 0}};
        for (double yaw = -180; yaw < 180; yaw += 37) {
            for (double[] trip : trips) {
                int ticks = fly(new Flyer(), trip[0], trip[1], trip[2], yaw);
                assertTrue("never settled at " + trip[0] + " " + trip[1] + " " + trip[2] + " looking " + yaw, ticks >= 0);
            }
        }
    }

    @Test
    public void neverOvershootsByMuch() {
        for (double far : new double[]{0.5, 2, 6, 25}) {
            Flyer flyer = new Flyer();
            double furthest = 0;
            for (int tick = 0; tick < 300; tick++) {
                flyer.tick(flyer.toward(far, 0, 0, 30), 30);
                furthest = Math.max(furthest, flyer.x);
            }
            assertTrue(far + " became " + furthest, furthest < far + 0.06);
        }
    }

    @Test
    public void isNotSlowAboutIt() {
        // flat out is 0.544 a tick, so 25 blocks can't be done under 46
        assertTrue(fly(new Flyer(), 25, 0, 0, 0) < 75);
        assertTrue(fly(new Flyer(), 1, 0, 0, 0) < 16);
    }

    @Test
    public void sprintApproachCanBrakeWithoutTheSprintBoost() {
        Flyer player = new Flyer();
        boolean sprinting = false;
        int arrived = -1;
        for (int tick = 0; tick < 80; tick++) {
            FlightKeys keys = FlightKeys.toward(0, 0, 25 - player.z, 0, 0, player.vz, 0, sprinting ? 2 * FLY : FLY, FLY * 3);
            sprinting = keys.forward() > 0.8 && 25 - player.z > 3;
            player.tick(keys, 0, sprinting ? 2 * FLY : FLY);
            assertTrue("overshot the hover at " + player.z, player.z < 25.1);
            if (Math.abs(player.z - 25) < 0.12 && Math.abs(player.vz) < 0.06 && arrived == -1) arrived = tick;
        }
        assertTrue("took " + arrived, arrived > 0 && arrived < 44);
        assertEquals(25, player.z, 0.05);
    }

    @Test
    public void brakesWhenItIsAlreadyFlyingPast() {
        Flyer flyer = new Flyer();
        flyer.vx = 0.5;
        assertTrue(flyer.toward(0.5, 0, 0, 0).left() < 0);
        assertTrue(fly(flyer, 0.5, 0, 0, 0) >= 0);
    }

    @Test
    public void letsGoOnceItIsThere() {
        FlightKeys keys = FlightKeys.toward(0, 0, 0, 0, 0, 0, 90, FLY, FLY * 3);
        assertEquals(FlightKeys.NONE, new FlightKeys(keys.left() + 0F, keys.forward() + 0F, keys.up(), keys.down()));
    }
}
