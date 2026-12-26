package adris.altoclef.util.helpers;

// the pure half of "something solid is between us and the thing we are chasing, do we dig through it". no world, just
// answers, same deal as BlazeFightRules.
//
// the bug this exists for: a blaze behind a nether brick fence. the follow goal is happy anywhere near the blaze, so
// baritone never planned to break the fence, and the bot walked into it until the stall timer blacklisted the blaze
public final class EntityBlockerRules {

    // per target. two digs and it is still in the way, the blocker is not the problem and blacklisting is the honest answer
    public static final int MAX_BREAKS = 2;
    // survival reach is 4.5, past that the dig task would have to walk over and we are back to the same stall
    public static final double MAX_BREAK_REACH = 4.5;

    private EntityBlockerRules() {
    }

    // Probe a close obstruction early. A miss is not a failed approach, so the ordinary
    // progress timer still decides when to give up on the entity.
    public static final class Probe {
        private int still;
        private double x, y, z;

        public boolean due(boolean eligible, double px, double py, double pz) {
            double dx = px - x, dy = py - y, dz = pz - z;
            if (!eligible || still == 0 || dx * dx + dy * dy + dz * dz > 0.01) {
                x = px;
                y = py;
                z = pz;
                still = 0;
            }
            if (!eligible || ++still < 20) return false;
            still = 0;
            return true;
        }
    }

    // breakable already folds in bedrock, containers, spawners and the avoid-breaking lists (the world side knows those).
    // underUs is any block holding our feet up, exposesLava is a block whose removal opens a side to lava right next to us
    public static boolean shouldMine(boolean breakable, int attemptsSoFar, double distance, boolean underUs, boolean exposesLava) {
        if (!breakable || underUs || exposesLava) return false;
        if (attemptsSoFar >= MAX_BREAKS) return false;
        return distance <= MAX_BREAK_REACH;
    }
}
