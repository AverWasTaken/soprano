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
            case AIR, STONE, SLAB, STAIRS, SOUL_SOIL -> true;
            default -> false;
        };
    }

    /** The exposed surface of a source cell sits below the lip. */
    default double fluidTop(int x, int y, int z, Material fluid) {
        return y + (at(x, y + 1, z) == fluid ? 1 : (double)(8f / 9));
    }
}
