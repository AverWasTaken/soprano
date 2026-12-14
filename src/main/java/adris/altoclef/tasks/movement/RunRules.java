package adris.altoclef.tasks.movement;

// the numbers behind #run (RunFromPlayerTask). no minecraft in here so the tests can poke at it
final class RunRules {
    // a calm player has to be this much past the line before we stop. stop right on the line and one step from them starts
    // the whole run again
    static final double MARGIN = 2;
    // Leave room to turn, accelerate and land a sprint jump.
    static final double START_AHEAD = 4;
    static final double RUN_AHEAD = 6;
    // blocks a tick toward us (smoothed) that counts as coming at us. a walk is 0.22, sneaking 0.06, standing about 0
    static final double CLOSING_SPEED = 0.05;
    // the smoothing on that, per tick. about a quarter second to notice someone started or stopped
    static final double CLOSING_ALPHA = 0.2;
    // someone else has to be this much closer than who we're running from before they're the one. two players at the same
    // range would swap the run (and its path) every tick
    static final double SWITCH_MARGIN = 1.5;
    // never throw a running path away more often than this, every replan is a search with the keys up
    static final int STALE_GAP_TICKS = 10;

    private RunRules() {
    }

    // the setting is the user's, but a zero or negative one is still "don't let them touch me"
    static double keep(int setting) {
        return Math.max(1, setting);
    }

    static double ring(double keep) {
        return keep + RUN_AHEAD;
    }

    // Plan far enough to keep sprinting until the next stretch is ready.
    // The live distance still decides when to actually let go.
    static double routeDistance(double keep, boolean closing) {
        return keep + (closing ? 20 : MARGIN);
    }

    static boolean extend(double drift, boolean closing) {
        return drift >= (closing ? 8 : 1);
    }

    static boolean closing(double closingSpeed) {
        return closingSpeed > CLOSING_SPEED;
    }

    // On open ground a normal sprint already matches a sprinting player.
    // Keep jumping when losing the buffer or facing a faster pursuer.
    static boolean pace(double distance, double keep, double speed, long elapsed) {
        // Let the first jump launch while the smoothed speed catches up.
        return elapsed >= 10 && distance >= keep + MARGIN && closing(speed) && speed <= .30;
    }

    // running: whether we were running last tick. the start line is the setting (a bit earlier for someone already coming
    // at us), the stop line is MARGIN past it for someone who stopped, and the ring for someone still coming
    static boolean run(boolean running, double dist, double keep, boolean closing) {
        if (!running) {
            return dist < keep || (closing && dist < keep + START_AHEAD);
        }
        return dist < keep + MARGIN || (closing && dist < ring(keep) + MARGIN);
    }

    // An endpoint inside the requested distance can still be a useful first
    // step out. Replace the path when it would lead back toward the pursuer.
    static boolean pathStale(double distance, double endToThem) {
        return endToThem + 1 < distance;
    }

    static double smooth(double previous, double sample) {
        // A teleport changes the separation immediately but gives no velocity.
        if (Math.abs(sample) > 1) return 0;
        return previous + (sample - previous) * CLOSING_ALPHA;
    }

    // the margin is only for two players on the same side of the line. someone who just stepped inside it while the one we
    // watch is still outside is the one to run from, however close the two numbers are
    static boolean switchTo(double current, double candidate, double keep) {
        return candidate < current - SWITCH_MARGIN || (candidate < keep && current >= keep);
    }
}
