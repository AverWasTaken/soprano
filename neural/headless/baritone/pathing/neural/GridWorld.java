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
            case WATER, LAVA, VINE, COBWEB, BERRY -> {}
            case LADDER -> out.add(x,y,z + 0.8125,x+1,y+1,z+1);
            case STAIRS -> {
                out.add(x,y,z,x+1,y+0.5,z+1);
                out.add(x,y+0.5,z+0.5,x+1,y+1,z+1);
            }
            case SLAB -> out.add(x,y,z,x+1,y+0.5,z+1);
            case SOUL_SAND -> out.add(x,y,z,x+1,y+0.875,z+1);
            case HONEY -> out.add(x+0.0625,y,z+0.0625,x+0.9375,y+0.9375,z+0.9375);
            case POWDER_SNOW -> {
                if (fallDistance > 2.5) out.add(x,y,z,x+1,y+0.9,z+1);
                else if (leather && !descending && feet >= y+1-1e-5) out.add(x,y,z,x+1,y+1,z+1);
            }
            default -> out.add(x,y,z,x+1,y+1,z+1);
        }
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
