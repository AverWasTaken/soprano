package adris.altoclef.tasks.movement;

// the numbers behind #run (RunFromPlayerTask). no minecraft in here so the tests can poke at it
final class RunRules {
    // a calm player has to be this much past the line before we stop. stop right on the line and one step from them starts
    // the whole run again
    static final double MARGIN = 2;
    // how far past the line the path aims. a run that ends on the stop line is a run that stops every second while
    // someone sprints at us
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

    static boolean closing(double closingSpeed) {
        return closingSpeed > CLOSING_SPEED;
    }

    // running: whether we were running last tick. the start line is the setting (a bit earlier for someone already coming
    // at us), the stop line is MARGIN past it for someone who stopped, and the ring for someone still coming
    static boolean run(boolean running, double dist, double keep, boolean closing) {
        if (!running) {
            return dist < keep || (closing && dist < keep + MARGIN);
        }
        return dist < keep + MARGIN || (closing && dist < ring(keep) + MARGIN);
    }

    // the running path ends somewhere they have got within the line of since: it was planned from where they were. a path
    // that only falls short of the ring is fine, baritone plans the next bit from its end on its own
    static boolean pathStale(double endToThem, double keep) {
        return endToThem < keep;
    }

    static double smooth(double previous, double sample) {
        return previous + (sample - previous) * CLOSING_ALPHA;
    }

    // the margin is only for two players on the same side of the line. someone who just stepped inside it while the one we
    // watch is still outside is the one to run from, however close the two numbers are
    static boolean switchTo(double current, double candidate, double keep) {
        return candidate < current - SWITCH_MARGIN || (candidate < keep && current >= keep);
    }
}
