/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.CollisionProvider;

/** Collision geometry and the effects of touching it are separate queries. */
public interface MotionWorld extends CollisionProvider {
    Material at(int x, int y, int z);

    /** Some shapes, e.g. powder snow, depend on the player when the move starts. */
    default void pose(double feet, double fallDistance, boolean leather, boolean descending) {}

    /** Static dry course grids can skip fluid and inside-block queries. */
    default boolean hasEffects() { return true; }

    @Override
    default boolean plain(int x, int y, int z) {
        return switch (at(x,y,z)) {
            case AIR, STONE, SLAB, STAIRS, SOUL_SOIL, FENCE, WALL, PANE, DIRT_PATH, FARMLAND, CARPET,
                    SNOW_1, SNOW_2, SNOW_3, SNOW_4, SNOW_5, SNOW_6, SNOW_7, SNOW_8 -> true;
            default -> false;
        };
    }

    // 0 is a source, 1..7 are draining levels and 8 is falling fluid.
    // Bubble columns have source height but different movement callbacks.
    int BUBBLE_UP = -1, BUBBLE_DOWN = -2;
    default int liquidState(int x, int y, int z) { return 0; }

    static float fluidDepth(int level) {
        return level<=0 || level>=8 ? 8f/9 : (8-level)/9f;
    }

    default double fluidTop(int x, int y, int z, Material fluid) {
        return y + (at(x,y+1,z)==fluid ? 1.0 : (double)fluidDepth(liquidState(x,y,z)));
    }
}
