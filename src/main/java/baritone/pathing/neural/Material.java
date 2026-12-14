/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/** Effects of a cell. Geometry is queried separately, so a stair need not be a cube. */
public enum Material {
    AIR, STONE, SLAB, STAIRS, ICE, PACKED_ICE, BLUE_ICE, SLIME, HONEY, SOUL_SAND, SOUL_SOIL,
    WATER, LAVA, LADDER, VINE, COBWEB, BERRY, POWDER_SNOW, UNKNOWN,
    FENCE, WALL, PANE,
    DIRT_PATH, FARMLAND, CARPET,
    SNOW_1, SNOW_2, SNOW_3, SNOW_4, SNOW_5, SNOW_6, SNOW_7, SNOW_8;

    // Grid and recording IDs are append-only. Each snow depth has its own ID.
    private static final Material[] BY_ID = values();

    public static Material snow(int layers) {
        if (layers < 1 || layers > 8) throw new IllegalArgumentException("Snow layers: " + layers);
        return BY_ID[SNOW_1.ordinal() + layers - 1];
    }

    /** Layer count of ordinary snow, or zero for other cells including powder snow. */
    public int snowLayers() {
        return ordinal() >= SNOW_1.ordinal() && ordinal() <= SNOW_8.ordinal()
                ? ordinal() - SNOW_1.ordinal() + 1 : 0;
    }

    public boolean thin() {
        return this == FENCE || this == WALL || this == PANE;
    }

    /** One layer of ordinary snow has no collision (26.2 and 26.4 alike). */
    public boolean clearFeet() {
        return this == AIR || this == SNOW_1;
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
