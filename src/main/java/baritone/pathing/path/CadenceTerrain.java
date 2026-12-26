/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.path;

import baritone.Baritone;
import baritone.altoclef.AltoClefSettings;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.movements.MovementCadenceJump;
import baritone.utils.ExperimentalMovement;
import baritone.pathing.neural.Material;
import baritone.pathing.neural.MotionGuard;
import baritone.pathing.neural.MotionWorld;
import baritone.pathing.neural.Passages;
import baritone.pathing.sim.BoxList;
import baritone.pathing.sim.WorldCollision;
import baritone.utils.BlockStateInterface;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Arrays;

import static baritone.pathing.neural.Material.*;

/** Main thread only. All predictions within one tick see the same live block rules. */
final class CadenceTerrain implements MotionWorld {
    private final long[] keys = new long[1024];
    private final Material[] values = new Material[keys.length];
    // Exact same lifetime and slot as values. A long coast in a current
    // can ask for the same five or six cells hundreds of times.
    private final byte[] liquid = new byte[keys.length];
    private final byte[] collision = new byte[keys.length];
    private static final byte EMPTY=1, FULL=2, SHAPED=3;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private BlockStateInterface bsi;
    private WorldCollision shapes;

    void refresh(BlockStateInterface current) {
        if (bsi != current) shapes = new WorldCollision(current);
        bsi = current;
        Arrays.fill(values,null);
    }

    @Override
    public Material at(int x, int y, int z) {
        return values[cell(x,y,z)];
    }

    private int cell(int x,int y,int z) {
        long key=BlockPos.asLong(x,y,z);
        int slot=(int)((key * 0x9E3779B97F4A7C15L) >>> 54);
        if (values[slot]!=null && keys[slot]==key) return slot;
        keys[slot]=key;
        Material material=values[slot]=read(x,y,z);
        if (material.liquid()) liquid[slot]=bsi.get0(x,y,z).getValue(LiquidBlock.LEVEL).byteValue();
        collision[slot]=material==AIR ? EMPTY:0;
        return slot;
    }

    private Material read(int x, int y, int z) {
        if (y < bsi.minY || y > bsi.maxY || !bsi.worldBorder.entirelyContains(x,z)
                || !bsi.worldContainsLoadedChunk(x,z)) return UNKNOWN;
        BlockState s = bsi.get0(x,y,z);
        Block block = s.getBlock();
        // A dry shortcut never grants permission to enter a liquid.
        if (block == Blocks.LAVA) return LAVA;
        if (block == Blocks.WATER) return Baritone.settings().blocksToAvoid.value.contains(block)
                || AltoClefSettings.getInstance().shouldAvoidWalkThroughForce(x,y,z) ? UNKNOWN : WATER;
        if (block == Blocks.LADDER && s.getFluidState().isEmpty()
                && !Baritone.settings().blocksToAvoid.value.contains(block)) return LADDER;
        if (block == Blocks.VINE && s.getFluidState().isEmpty()
                && MovementHelper.canWalkThrough(bsi,x,y,z,s)) return VINE;
        if (Baritone.settings().blocksToAvoid.value.contains(block) || MovementHelper.avoidWalkingInto(s)
                || block == Blocks.MAGMA_BLOCK || block == Blocks.POWDER_SNOW || block == Blocks.WITHER_ROSE
                || block == Blocks.NETHER_PORTAL || block == Blocks.POINTED_DRIPSTONE
                || block == Blocks.CAMPFIRE || block == Blocks.SOUL_CAMPFIRE
                || !s.getFluidState().isEmpty() || MovementHelper.isClimbable(block)) return UNKNOWN;
        if (block instanceof WoolCarpetBlock || block == Blocks.MOSS_CARPET || block == Blocks.SNOW) {
            if (!MovementHelper.canWalkThrough(bsi,x,y,z,s)) return UNKNOWN;
            return block == Blocks.SNOW ? Material.snow(s.getValue(SnowLayerBlock.LAYERS)) : CARPET;
        }
        if (s.isAir() || s.getCollisionShape(bsi.access,pos.set(x,y,z)).isEmpty()) {
            return MovementHelper.canWalkThrough(bsi,x,y,z,s) ? AIR : UNKNOWN;
        }
        Material post=MovementCadenceJump.post(block);
        if (post!=null) return ExperimentalMovement.allowParkour() ? post : UNKNOWN;
        if (!MovementHelper.canWalkOn(bsi,x,y,z,s)) return UNKNOWN;
        if (block == Blocks.DIRT_PATH) return DIRT_PATH;
        if (block == Blocks.FARMLAND) return FARMLAND;
        if (block instanceof SlabBlock) return MovementHelper.isBottomSlab(s) ? SLAB : STONE;
        if (block instanceof StairBlock) return STAIRS;
        if (block == Blocks.SOUL_SAND) return SOUL_SAND;
        if (block == Blocks.SOUL_SOIL) return SOUL_SOIL;
        if (block == Blocks.SLIME_BLOCK) return SLIME;
        if (block == Blocks.ICE || block == Blocks.FROSTED_ICE) return ICE;
        if (block == Blocks.BLUE_ICE) return BLUE_ICE;
        if (block == Blocks.PACKED_ICE) return PACKED_ICE;
        if (block.getFriction() != 0.6f || block.getSpeedFactor() != 1f || block.getJumpFactor() != 1f
                || !s.isCollisionShapeFullBlock(bsi.access,pos.set(x,y,z))) return UNKNOWN;
        return STONE;
    }

    @Override
    public int liquidState(int x,int y,int z) {
        int slot=cell(x,y,z);
        return values[slot].liquid() ? liquid[slot]:0;
    }

    @Override
    public void boxes(int x, int y, int z, BoxList out) {
        int slot=cell(x,y,z);
        if (collision[slot]==EMPTY) return;
        if (collision[slot]==FULL) {
            out.add(x,y,z,x+1.0,y+1.0,z+1.0);
            return;
        }
        // Shape and material are separate. In particular, a top slab
        // can have stone movement properties but no lower half.
        if (!bsi.worldContainsLoadedChunk(x,z)) return;
        int i=out.size();
        shapes.boxes(x,y,z,out);
        if (collision[slot]==SHAPED) return;
        if (out.size()==i) collision[slot]=EMPTY;
        else if (out.size()==i+1 && out.get(i,0)==x && out.get(i,1)==y && out.get(i,2)==z
                && out.get(i,3)==x+1 && out.get(i,4)==y+1 && out.get(i,5)==z+1) collision[slot]=FULL;
        else collision[slot]=SHAPED;
    }

    /** The node is an integer feet cell even when standing on a bottom slab. */
    double feet(BetterBlockPos node,boolean ford) {
        if (ford && Passages.stream(this,node.x,node.y,node.z)) return node.y;
        if (Passages.standing(this,node.x,node.y,node.z)) return node.y;
        Material m = at(node.x,node.y-1,node.z);
        if (m==LADDER && (at(node.x,node.y,node.z)==LADDER
                || at(node.x,node.y,node.z)==AIR && at(node.x,node.y+1,node.z)==AIR)) return node.y;
        Material layer = at(node.x,node.y,node.z);
        // These thin layers occupy the path's feet cell. One snow layer
        // has no collision and still uses the block underneath as support.
        boolean covering = layer==CARPET || layer==SNOW_1 || layer==SNOW_2;
        if (!MotionGuard.dry(m) || m == AIR || layer!=AIR && !covering
                || at(node.x,node.y+1,node.z) != AIR) return Double.NaN;
        BetterBlockPos floor = covering && layer!=SNOW_1 ? node : node.below();
        VoxelShape shape = bsi.get0(floor).getCollisionShape(bsi.access,floor);
        if (shape.isEmpty()) return Double.NaN;
        double top=floor.y+shape.max(Direction.Axis.Y);
        if (top>node.y+0.2 && at(node.x,node.y+2,node.z)!=AIR) return Double.NaN;
        return top;
    }
}
