package adris.altoclef.tasks.container;

import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalComposite;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

// where the walk to a station of ours ends: any of the four cells beside it, at its level. the stock walk aims at standing on top of
// the block (GoalTwoBlocks over it), which is a climb onto a table and, in a low tunnel, a ceiling to mine through. the click only
// needs reach, and the placer (StationSpots) only puts a station down where one of those cells is a floor we can walk to
public final class StationWalk {
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private StationWalk() {
    }

    // A sliver of a table under a ledge can pass the reach check, but the actual
    // crosshair keeps hitting the ledge. Give the walk a chance to change the angle.
    public static final class Retry {
        private Vec3 from;
        private int attempts;
        private int walkTicks;

        public void attempted(Vec3 feet) {
            if (from == null || feet.distanceToSqr(from) > 0.25) {
                from = feet;
                attempts = 0;
            }
            if (++attempts >= 12) {
                walkTicks = 40;
                attempts = 0;
            }
        }

        public boolean walking(Vec3 feet, boolean arrived) {
            if (walkTicks == 0) return false;
            if (arrived || feet.distanceToSqr(from) >= 1) {
                walkTicks = 0;
                return false;
            }
            --walkTicks;
            return true;
        }
    }

    public static Goal goal(BlockPos station) {
        Goal[] beside = new Goal[SIDES.length];
        for (int i = 0; i < SIDES.length; i++) {
            beside[i] = new GoalBlock(station.offset(SIDES[i][0], 0, SIDES[i][1]));
        }
        return new GoalComposite(beside);
    }
}
