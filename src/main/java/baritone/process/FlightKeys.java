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

// the keys that take a flying player to a point and stop there. creative flight coasts: sideways keeps 0.91 of the speed
// every tick and up and down 0.6, so letting go at the target is letting go 5 blocks late. plain numbers in, plain
// numbers out, FlightKeysTest flies it against vanilla's physics.
// left and forward are how hard to press, -1 to 1. a full press moves us 0.54 blocks before we stop again and that's most
// of the way across a cell, so the last bit wants less than a whole key
record FlightKeys(float left, float forward, boolean up, boolean down) {

    static final FlightKeys NONE = new FlightKeys(0, 0, false, false);

    static final double DRAG = 0.91;
    static final double DRAG_Y = 0.6;
    // abilities.flyingSpeed times this is what jump and sneak add a tick
    static final double VERTICAL = 3;
    // LivingEntity takes 2% off every input
    private static final double INPUT = 0.98;
    // how much of the way left we'd like to cover next tick, close in
    private static final double GAIN = 0.4;

    // offset is target minus position, speed is getDeltaMovement at the start of the tick, flySpeed is what a full key
    // adds sideways in a tick (0.05, twice that sprinting), upSpeed what jump adds
    static FlightKeys toward(double dx, double dy, double dz, double vx, double vy, double vz, double yawDegrees, double flySpeed, double upSpeed) {
        double away = Math.sqrt(dx * dx + dz * dz);
        // The first reverse input can end a sprint. Allow for braking at normal
        // flying speed even while the forward acceleration is still doubled.
        double want = wantedSpeed(away, Math.min(flySpeed, upSpeed / VERTICAL));
        double ax = (away < 1.0E-6 ? 0 : dx / away * want) - vx;
        double az = (away < 1.0E-6 ? 0 : dz / away * want) - vz;
        double yaw = Math.toRadians(yawDegrees);
        double forward = -Math.sin(yaw) * ax + Math.cos(yaw) * az;
        double left = Math.cos(yaw) * ax + Math.sin(yaw) * az;
        double push = Math.sqrt(forward * forward + left * left);
        double scale = 0;
        if (push > 1.0E-6) {
            // vanilla stretches a diagonal press out to the edge of the square, so that much comes off here
            double stretch = push / Math.max(Math.abs(forward), Math.abs(left));
            scale = Math.min(1, push / flySpeed) / (INPUT * stretch * push);
        }
        // where we'd end up with both keys up. a press is worth 2.5 times what it adds, so nearer than half of that is
        // as near as it gets
        double miss = dy - vy / (1 - DRAG_Y);
        double half = upSpeed / (1 - DRAG_Y) / 2;
        return new FlightKeys((float) (left * scale), (float) (forward * scale), miss > half, miss < -half);
    }

    // as fast as we can still stop from: a full press back plus the drag, with the drag left out as the safety margin
    private static double wantedSpeed(double away, double flySpeed) {
        return Math.min(GAIN * away, Math.sqrt(2 * flySpeed * away));
    }
}
