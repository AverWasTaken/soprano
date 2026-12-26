/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.pathing.movement.CalculationContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class WaterAscentTerrain {
    private WaterAscentTerrain() {}

    // Deliberately restrict the experiment to ordinary dry terrain. Collision
    // alone would include waterloggable blocks, containers and redstone builds.
    private static boolean ground(BlockState state) {
        Block b = state.getBlock();
        return (b == Blocks.STONE || b == Blocks.DIRT || b == Blocks.GRASS_BLOCK || b == Blocks.COARSE_DIRT
                || b == Blocks.DEEPSLATE || b == Blocks.ANDESITE || b == Blocks.DIORITE || b == Blocks.GRANITE
                || b == Blocks.TUFF || b == Blocks.CALCITE || b == Blocks.SANDSTONE || b == Blocks.RED_SANDSTONE)
                && !Baritone.settings().blocksToAvoid.value.contains(b);
    }

    private static boolean protectedCell(CalculationContext c, int x, int y, int z) {
        return c.isPlaceProtected(x,y,z) || c.isBreakProtected(x,y,z) || c.altoAvoidsWalkThrough(x,y,z);
    }

    private static boolean known(CalculationContext c, int x, int z) {
        return c.worldBorder.canPlaceAt(x,z) && c.bsi.worldContainsLoadedChunk(x,z);
    }

    // 26.4 can spread sideways at the source and start three more falling
    // columns. Each reaches seven cells from its own base. Check radius eight
    // for drops and fragile blocks, and one more ring for adjacent fluids.
    private static boolean contained(CalculationContext c, int x, int y, int z) {
        for (int i = -9; i <= 9; i++) {
            int edge = 9 - Math.abs(i);
            for (int j = -edge; j <= edge; j++) {
                int a = x+i, b = z+j;
                if (!known(c,a,b)) return false;
                BlockState cell = c.get(a,y,b);
                if (Math.abs(j) == edge) {
                    // The outer ring won't flood, but lava here touches the spill.
                    if (!cell.getFluidState().isEmpty()) return false;
                } else if ((!cell.isAir() && !ground(cell)) || !ground(c.get(a,y-1,b))
                        || protectedCell(c,a,y,b) || protectedCell(c,a,y-1,b)
                        || !c.get(a,y+1,b).getFluidState().isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    // Recheck the face and exposed columns on every tick, including the
    // transition when only the upper half of the waterfall exists.
    static boolean lane(CalculationContext c, int x, int y, int z, int dx, int dz, int top, boolean poured) {
        if (y <= c.minY || top + 2 > c.maxY || !ground(c.get(x,y-1,z))) return false;
        for (int i = 0; i <= 2; i++) {
            int a = x+i*dx, b = z+i*dz;
            if (!known(c,a,b)) return false;
            int low = i == 2 ? top - 1 : y;
            for (int k = low; k <= top+2; k++) {
                if (protectedCell(c,a,k,b)) return false;
                BlockState s = c.get(a,k,b);
                if (i > 0 && k < top) {
                    if (!ground(s)) return false;
                } else if (!s.isAir() && !(poured && i == 0 && k < top && s.is(Blocks.WATER))) {
                    return false;
                }
            }
        }
        for (int i = -2; i <= 1; i++) {
            for (int side = -2; side <= 2; side++) {
                int distance = Math.abs(i)+Math.abs(side);
                if (distance > 2 || side == 0 && i >= 0) continue;
                int a = x + i*dx + side*dz;
                int b = z + i*dz - side*dx;
                if (!known(c,a,b)) return false;
                for (int k = y; k <= top+1; k++) {
                    BlockState s = c.get(a,k,b);
                    // Require a free fall on the three open sides. A shelf
                    // partway down could carry the stream beyond the footprint.
                    if (distance == 1 && k < top) {
                        if (protectedCell(c,a,k,b) || !s.isAir() && !(poured && s.is(Blocks.WATER)
                                && !s.getFluidState().isSource())) return false;
                    } else if (k > y && !s.isAir() && !ground(s)) return false;
                }
            }
        }
        return true;
    }

    // x,z is the foot of the waterfall, not the start of the approach.
    // Keep the run level and the eye-to-face ray clear. After the pour
    // only the nearest cell can contain a second falling column.
    static boolean approach(CalculationContext c, int x, int y, int z, int dx, int dz, int run, int top, boolean poured) {
        for (int i = 1; i <= run; i++) {
            int a = x-i*dx, b = z-i*dz;
            if (!known(c,a,b) || !ground(c.get(a,y-1,b)) || protectedCell(c,a,y-1,b)) return false;
            for (int k = y; k < top; k++) {
                if (protectedCell(c,a,k,b)) return false;
                BlockState cell = c.get(a,k,b);
                if (!cell.isAir() && !(poured && (i == 1 || k == y)
                        && cell.is(Blocks.WATER) && !cell.getFluidState().isSource())) return false;
            }
        }
        return true;
    }

    static int rise(CalculationContext c, int x, int y, int z, int dx, int dz, int run) {
        int a = x+dx, b = z+dz;
        if (!ground(c.get(a,y+2,b)) || !c.get(x,y,z).isAir()) return 0;
        int height = c.get(a,y+3,b).isAir() ? 3 : 4;
        int top = y + height;
        if (c.failedMoves.penalty(x-run*dx,y,z-run*dz,a,top,b) > 0
                || !approach(c,x,y,z,dx,dz,run,top,false) || !lane(c,x,y,z,dx,dz,top,false)
                || !contained(c,x,y,z)) return 0;
        return height;
    }
}
