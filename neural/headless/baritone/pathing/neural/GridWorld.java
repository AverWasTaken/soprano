/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import java.util.Arrays;

import static baritone.pathing.neural.Material.*;

/** A bounded volume with air outside. Cells use one byte, independently of the number of boxes. */
final class GridWorld implements MotionWorld {
    private static final Material[] TYPES = Material.values();
    private static final int NORTH=1, SOUTH=2, WEST=4, EAST=8;
    private static final int NS=NORTH|SOUTH, EW=EAST|WEST;
    private final int x0, y0, z0, width, height, depth;
    private final byte[] cells;
    private byte[] fluidLevels;
    boolean leather, descending;
    double feet, fallDistance;
    boolean special;

    @Override
    public void pose(double feet, double fallDistance, boolean leather, boolean descending) {
        this.feet = feet;
        this.fallDistance = fallDistance;
        this.leather = leather;
        this.descending = descending;
    }

    @Override
    public boolean hasEffects() { return special; }

    GridWorld(int x0, int y0, int z0, int width, int height, int depth) {
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.width = width;
        this.height = height;
        this.depth = depth;
        cells = new byte[width * height * depth];
    }

    void clear() {
        Arrays.fill(cells, (byte)0);
        if (fluidLevels!=null) Arrays.fill(fluidLevels,(byte)0);
        leather = descending = special = false;
        feet = fallDistance = 0;
    }

    void put(int x, int y, int z, Material material) {
        put(x,y,z,material,0);
    }

    void put(int x, int y, int z, Material material, int level) {
        if (x < x0 || y < y0 || z < z0 || x >= x0 + width || y >= y0 + height || z >= z0 + depth) {
            throw new IndexOutOfBoundsException(x + "," + y + "," + z);
        }
        int i=((x-x0)*depth+z-z0)*height+y-y0;
        cells[i]=(byte)material.ordinal();
        if (level!=0) {
            if (!material.liquid() || level<BUBBLE_DOWN || level>8 || level<0 && material!=WATER)
                throw new IllegalArgumentException("Invalid liquid state");
            if (fluidLevels==null) fluidLevels=new byte[cells.length];
        }
        if (fluidLevels!=null) fluidLevels[i]=(byte)level;
        if (material.liquid() || material.climbable() || material == HONEY || material == POWDER_SNOW
                || material == COBWEB || material == BERRY) special = true;
    }

    @Override
    public int liquidState(int x, int y, int z) {
        return fluidLevels==null ? 0 : fluidLevels[((x-x0)*depth+z-z0)*height+y-y0];
    }

    @Override
    public Material at(int x, int y, int z) {
        x -= x0;
        y -= y0;
        z -= z0;
        if ((x | y | z) < 0 || x >= width || y >= height || z >= depth) return AIR;
        return TYPES[cells[(x * depth + z) * height + y]];
    }

    @Override
    public void boxes(int x, int y, int z, BoxList out) {
        Material type = at(x,y,z);
        if (type == AIR) return;
        switch (type) {
            case WATER, LAVA, VINE, COBWEB, BERRY, SNOW_1 -> {}
            case LADDER -> out.add(x,y,z + 0.8125,x+1,y+1,z+1);
            case STAIRS -> {
                out.add(x,y,z,x+1,y+0.5,z+1);
                out.add(x,y+0.5,z+0.5,x+1,y+1,z+1);
            }
            case SLAB -> out.add(x,y,z,x+1,y+0.5,z+1);
            case DIRT_PATH, FARMLAND -> out.add(x,y,z,x+1,y+15.0/16,z+1);
            case CARPET -> out.add(x,y,z,x+1,y+1.0/16,z+1);
            // SnowLayerBlock uses one fewer layer for collision than for support.
            case SNOW_2, SNOW_3, SNOW_4, SNOW_5, SNOW_6, SNOW_7, SNOW_8 ->
                    out.add(x,y,z,x+1,y+(type.snowLayers()-1)/8.0,z+1);
            case FENCE, WALL, PANE -> thinBoxes(x,y,z,type,out);
            case SOUL_SAND -> out.add(x,y,z,x+1,y+0.875,z+1);
            case HONEY -> out.add(x+0.0625,y,z+0.0625,x+0.9375,y+0.9375,z+0.9375);
            case POWDER_SNOW -> {
                if (fallDistance > 2.5) out.add(x,y,z,x+1,y+0.9,z+1);
                else if (leather && !descending && feet >= y+1-1e-5) out.add(x,y,z,x+1,y+1,z+1);
            }
            default -> out.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static boolean joins(Material type, Material neighbor, int side) {
        if (neighbor == type) return true;
        return switch (neighbor) {
            case STONE, ICE, PACKED_ICE, BLUE_ICE, SLIME, HONEY, SOUL_SAND, SOUL_SOIL, SNOW_8 -> true;
            case STAIRS -> side == NORTH; // Our south-facing stair has one full vertical face.
            case WALL, PANE -> type != FENCE;
            default -> false;
        };
    }

    private int arms(int x, int y, int z, Material type) {
        int mask = 0;
        if (joins(type,at(x,y,z-1),NORTH)) mask |= NORTH;
        if (joins(type,at(x,y,z+1),SOUTH)) mask |= SOUTH;
        if (joins(type,at(x-1,y,z),WEST)) mask |= WEST;
        if (joins(type,at(x+1,y,z),EAST)) mask |= EAST;
        return mask;
    }

    // Ends, bends and T junctions have a wide post. Straight runs and crosses
    // only need one if a post continues above or the cap covers just the middle.
    private boolean wallPost(int x, int y, int z, int mask) {
        if (mask != NS && mask != EW && mask != (NS|EW)) return true;
        Material above = at(x,y+1,z);
        if (!above.thin()) return false;
        int cap = arms(x,y+1,z,above);
        if (above == WALL && wallPost(x,y+1,z,cap)) return true;
        int shared = mask & cap;
        return (shared & NS) != NS && (shared & EW) != EW;
    }

    private void thinBoxes(int x, int y, int z, Material type, BoxList out) {
        int mask = arms(x,y,z,type);
        double top = y + (type == PANE ? 1.0 : 1.5);
        double arm = type == PANE ? 1.0/16 : type == FENCE ? 2.0/16 : 3.0/16;
        double post = type == WALL && wallPost(x,y,z,mask) ? 4.0/16 : arm;
        double cx = x+0.5, cz = z+0.5;
        // Straight runs fit one box. Keep arms disjoint at wider posts and corners.
        if (post == arm && ((mask & NS) == 0 || (mask & EW) == 0)) {
            out.add((mask & WEST) != 0 ? x : cx-arm, y, (mask & NORTH) != 0 ? z : cz-arm,
                    (mask & EAST) != 0 ? x+1 : cx+arm, top, (mask & SOUTH) != 0 ? z+1 : cz+arm);
            return;
        }
        out.add(cx-post,y,cz-post,cx+post,top,cz+post);
        if ((mask & NORTH) != 0) out.add(cx-arm,y,z,cx+arm,top,cz-post);
        if ((mask & SOUTH) != 0) out.add(cx-arm,y,cz+post,cx+arm,top,z+1);
        if ((mask & WEST) != 0) out.add(x,y,cz-arm,cx-post,top,cz+arm);
        if ((mask & EAST) != 0) out.add(cx+post,y,cz-arm,x+1,top,cz+arm);
    }

    @FunctionalInterface
    interface Visit {
        void cell(int x, int y, int z, Material type);
    }

    void visit(Visit visitor) {
        for (int x=x0; x<x0+width; x++) {
            for (int z=z0; z<z0+depth; z++) {
                for (int y=y0; y<y0+height; y++) {
                    Material type = at(x,y,z);
                    if (type != AIR) visitor.cell(x,y,z,type);
                }
            }
        }
    }
}
