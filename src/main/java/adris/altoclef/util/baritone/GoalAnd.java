package adris.altoclef.util.baritone;

import baritone.api.pathing.goals.Goal;

import java.util.Arrays;

public class GoalAnd implements Goal {
    private final Goal[] goals;

    public GoalAnd(Goal... goals) {
        this.goals = goals;
    }

    public boolean isInGoal(int x, int y, int z) {
        for (Goal goal : this.goals) {
            if (!goal.isInGoal(x, y, z)) {
                return false;
            }
        }

        return true;
    }

    public double heuristic(int x, int y, int z) {
        double sum = 0;
        if (this.goals != null) {
            for (Goal goal : this.goals) {
                sum += goal.heuristic(x, y, z);
            }
        }
        return sum;
    }

    public String toString() {
        return "GoalAnd" + Arrays.toString(this.goals);
    }

    public Goal[] goals() {
        return this.goals;
    }
}
