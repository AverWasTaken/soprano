/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/** Effects of a cell. Geometry is queried separately, so a stair need not be a cube. */
public enum Material {
    AIR, STONE, SLAB, STAIRS, ICE, PACKED_ICE, BLUE_ICE, SLIME, HONEY, SOUL_SAND, SOUL_SOIL,
    WATER, LAVA, LADDER, VINE, COBWEB, BERRY, POWDER_SNOW, UNKNOWN,
    FENCE, WALL, PANE;

    public boolean thin() {
        return this == FENCE || this == WALL || this == PANE;
    }

    public float friction() {
        return switch (this) {
            case ICE, PACKED_ICE -> 0.98f;
            case BLUE_ICE -> 0.989f;
            case SLIME -> 0.8f;
            default -> 0.6f;
        };
    }

    public float speed() {
        return this == HONEY || this == SOUL_SAND ? 0.4f : 1f;
    }

    public boolean soul() {
        return this == SOUL_SAND || this == SOUL_SOIL;
    }

    public boolean liquid() {
        return this == WATER || this == LAVA;
    }

    public boolean climbable() {
        return this == LADDER || this == VINE;
    }
}
