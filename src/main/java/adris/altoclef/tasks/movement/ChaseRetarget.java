package adris.altoclef.tasks.movement;

// a GoalFollowEntity reads the target live, but the path under it was planned to where the target stood back then, and the
// plan-ahead segments start from that old end too. so a player who turns gets chased to the spot they turned at. this says
// when the running path is stale enough to throw away and plan again from where we stand.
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
