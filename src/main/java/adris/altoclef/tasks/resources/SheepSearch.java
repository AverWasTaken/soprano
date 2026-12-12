package adris.altoclef.tasks.resources;

import adris.altoclef.tasks.speedrun.gamer.FurnacePlan;
import adris.altoclef.tasks.speedrun.gamer.SmeltSurface;

import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

// A surface flock can come in and out of tracking range as the path winds through a cave.
// Give the climb one fixed destination until we reach it or a local sheep is available.
final class SheepSearch {
    private static final int CAVE_DEPTH = 16;
    static final int NEARBY = 16;
    private int climbY;
    private int climbingTicks;

    int climb(int y, int depth, boolean nearby) {
        if (nearby || depth <= SmeltSurface.ARRIVED_DEPTH) {
            climbingTicks = 0;
            return y;
        }
        if (climbingTicks == 0 && depth <= CAVE_DEPTH) return y;
        if (climbingTicks >= FurnacePlan.CLIMB_GIVE_UP_TICKS) return y;
        if (climbingTicks++ == 0 || y >= climbY) climbY = y + depth;
        return climbY;
    }

    // A small change in distance between two sheep must not throw away the approach path.
    static <T> T choose(Iterable<T> flock, T current, Predicate<T> ready, ToDoubleFunction<T> distanceSq) {
        T best = null;
        double closest = Double.POSITIVE_INFINITY;
        boolean retained = false;
        for (T sheep : flock) {
            if (!ready.test(sheep)) continue;
            double distance = distanceSq.applyAsDouble(sheep);
            if (sheep == current) {
                if (distance < NEARBY * NEARBY) return sheep;
                retained = true;
            }
            if (distance < closest) {
                best = sheep;
                closest = distance;
            }
        }
        return retained && closest >= NEARBY * NEARBY ? current : best;
    }
}
