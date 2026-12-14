package baritone.pathing.path;

import baritone.api.pathing.goals.Goal;
import baritone.behavior.PathingBehavior;

/**
 * A pursuit keeps one goal identity while the next segment can continue the
 * current one. A change of direction gets a new identity so a pending cancel
 * survives until the player can safely hand over the keys.
 */
public final class MovingPlayerGoal implements Goal {
    private volatile Goal target;
    private boolean groundSprint, catchUp;

    public MovingPlayerGoal(Goal target) {
        this.target = target;
    }

    public void preferGroundSprint(boolean value) {
        groundSprint = value;
    }

    boolean preferGroundSprint() {
        return groundSprint;
    }

    public void catchUp(boolean value) {
        catchUp = value;
    }

    boolean catchUp() {
        return catchUp;
    }

    // Called on the game thread, where searches are launched. Leave each
    // search its original immutable target, including the heuristic.
    public boolean extend(PathingBehavior pathing, Goal next) {
        if (pathing.getInProgress().isPresent() || pathing.getNext() != null || pathing.wantsMovementHandoff()) {
            return false;
        }
        target = next;
        return true;
    }

    @Override
    public boolean isInGoal(int x, int y, int z) {
        return target.isInGoal(x, y, z);
    }

    @Override
    public double heuristic(int x, int y, int z) {
        return target.heuristic(x, y, z);
    }
}
