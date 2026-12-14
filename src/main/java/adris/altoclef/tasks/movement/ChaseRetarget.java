package adris.altoclef.tasks.movement;

import adris.altoclef.util.helpers.ReachRules;

// Extend a chase in chunks while the player runs ahead. Only a turn or
// reversal warrants abandoning the approach and searching from our feet.
// "stale" is a drift that is big next to how far off the target is: two blocks matter at five, not at forty. and never more
// than once per GAP_TICKS, every replan is a search and a tick or two with the keys up
final class ChaseRetarget {
    static final int GAP_TICKS = 10;
    // under this the follow goal's own radius and the approach rules sort it out
    static final double MIN_DRIFT = 2.5;
    // about 17 degrees of bearing change at any range
    static final double DRIFT_SHARE = 0.3;

    private long lastAt;
    private boolean fired;

    void reset() {
        fired = false;
    }

    static double line(double range) {
        return Math.max(MIN_DRIFT, range * DRIFT_SHARE);
    }

    static boolean extend(double drift, double distanceToEnd) {
        return drift >= (distanceToEnd < 4 ? 1.5 : 4);
    }

    // A short path to a moving player looks like a stop to the ground
    // policy. Only keep up the jumps if the player is running away from us.
    static boolean pullingAway(double x, double z, double dx, double dz, boolean airborne) {
        double range = Math.hypot(x, z);
        double speed = Math.hypot(dx, dz);
        // At the apex the horizontal gap is smaller than the eye-to-player
        // distance. Finish the stride into approach range before letting go.
        double minimum = airborne ? ReachRules.KILL_APPROACH : ReachRules.MELEE_REACH;
        return range > minimum && range <= 10 && speed >= .2 && speed <= .75
                && x * dx + z * dz >= .94 * range * speed;
    }

    // Horizontal vectors from our feet. A step down in the same direction
    // needs more route across the lip, not a stop on the lip.
    static boolean continues(double endX, double endZ, double playerX, double playerZ) {
        double length = Math.hypot(endX, endZ);
        if (length < 1) return true;
        double along = (endX * playerX + endZ * playerZ) / length;
        double side = Math.abs(endX * playerZ - endZ * playerX) / length;
        return along >= length - 1 && side < line(Math.hypot(playerX, playerZ));
    }

    // anchorDrift: how far the target got from where it stood when the running path's goal was made. endDrift: how far it is
    // from where that path ends. both have to be past the line: a partial path ends nowhere near a far target on purpose, and
    // a planned-ahead segment that already ends on it is fresh whatever goal object it carries. range: us to the target now
    boolean due(long now, double anchorDrift, double endDrift, double range) {
        // a clock that went backwards (new world) is not a reason to sit on a stale path
        if (fired && now >= lastAt && now - lastAt < GAP_TICKS) return false;
        double line = line(range);
        if (anchorDrift < line || endDrift < line) return false;
        fired = true;
        lastAt = now;
        return true;
    }
}
