/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.MovementState;
import baritone.pathing.neural.Material;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * An optional edge to a small landing that ordinary walkability rejects.
 * A* can suggest it without making a fence generally walkable. No keys,
 * mining or placing are implemented here. Cadence must prove an actual
 * takeoff, landing and coast from live velocity before leaving the ground.
 */
public final class MovementCadenceJump extends Movement {
    private static final BetterBlockPos[] EMPTY = new BetterBlockPos[0];

    public MovementCadenceJump(CalculationContext context, BetterBlockPos src, BetterBlockPos dest) {
        super(context.getBaritone(), src, dest, EMPTY);
    }

    public static Material post(Block block) {
        if (block instanceof FenceBlock) return Material.FENCE;
        if (block instanceof WallBlock) return Material.WALL;
        if (block instanceof CrossCollisionBlock) return Material.PANE;
        return null;
    }

    private static boolean tall(Material m) {
        return m == Material.FENCE || m == Material.WALL;
    }

    private static boolean support(CalculationContext c, BlockState state, int x, int y, int z, Material post) {
        if (state.isAir() || !state.getFluidState().isEmpty() || MovementHelper.avoidWalkingInto(state)
                || Baritone.settings().blocksToAvoid.value.contains(state.getBlock())) return false;
        if (post != null) return true;
        return state.getBlock() != Blocks.MAGMA_BLOCK && state.getBlock() != Blocks.SLIME_BLOCK
                && state.getBlock().getFriction() == 0.6f && state.getBlock().getSpeedFactor() == 1
                && state.getBlock().getJumpFactor() == 1 && MovementHelper.canWalkOn(c,x,y,z,state)
                && (MovementHelper.isBottomSlab(state) || state.isCollisionShapeFullBlock(c.bsi.access,new BlockPos(x,y,z)));
    }

    /** Feet heights, relative to the integer path position. Half-height
     * surfaces can change the actual rise by a full block. */
    private static double offset(BlockState state, Material post) {
        return tall(post) ? 0.5 : MovementHelper.isBottomSlab(state) ? -0.5 : 0;
    }

    private static boolean overhead(CalculationContext c, int x, int y, int z) {
        return MovementHelper.fullyPassable(c,x,y,z) && MovementHelper.fullyPassable(c,x,y+1,z)
                && MovementHelper.fullyPassable(c,x,y+2,z);
    }

    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        int distance=Math.abs(dx)+Math.abs(dz);
        if (!c.cadenceParkour || distance==0 || distance>4 || !c.allowJumpAtBuildLimit && y>=c.maxY) return;
        boolean cardinal = dx==0 || dz==0;
        if (cardinal ? distance!=1 : distance<3 || !c.cadenceDiagonal) return;
        // Cardinal directions scan to the first support. Off-axis landings
        // have fixed integer offsets. A solid approach is for ordinary walking.
        int count=cardinal ? 4 : Math.max(Math.abs(dx),Math.abs(dz));
        int stepX=cardinal ? dx : Math.round((float)dx/count);
        int stepZ=cardinal ? dz : Math.round((float)dz/count);
        BlockState first=c.get(x+stepX,y-1,z+stepZ);
        if (!first.isAir() && (!cardinal || post(first.getBlock())==null && post(c.getBlock(x,y-1,z))==null)) return;
        int tx=x, tz=z, ty=y;
        for (int i=1;i<=count;i++) {
            tx=x+(cardinal ? dx*i : Math.round((float)(dx*i)/count));
            tz=z+(cardinal ? dz*i : Math.round((float)(dz*i)/count));
            if (!c.worldBorder.entirelyContains(tx,tz) || !c.bsi.worldContainsLoadedChunk(tx,tz)) return;
            // Consider a higher landing only across a real gap. An
            // ordinary uphill step is still handled by MovementAscend.
            if (i>=2 && (cardinal || i==count) && !c.get(tx,y,tz).isAir()) {
                if (!c.allowParkourAscend || y>=c.maxY || !overhead(c,tx,y+1,tz)) return;
                ty++;
                break;
            }
            if (!overhead(c,tx,y,tz)) return;
            if (!c.get(tx,y-1,tz).isAir()) {
                if (!cardinal && i<count) return;
                break;
            }
            // A narrow landing can be one cell lower with nothing in
            // the takeoff plane. Avoid adding new falls to regular paths.
            if (i>=2 && (cardinal || i==count) && c.maxFallHeightNoWater>=1) {
                BlockState low=c.get(tx,y-2,tz);
                BlockState takeoff=c.get(x,y-1,z);
                if (post(low.getBlock())!=null || MovementHelper.isBottomSlab(low)
                        || !low.isAir() && (post(takeoff.getBlock())!=null || MovementHelper.isBottomSlab(takeoff))) {
                    ty--;
                    break;
                }
            }
            if (i==count || !MovementHelper.fullyPassable(c,tx,y-1,tz)) return;
        }
        BlockState start=c.get(x,y-1,z), finish=c.get(tx,ty-1,tz);
        Material a=post(start.getBlock()), b=post(finish.getBlock());
        if (cardinal && a==null && b==null && !MovementHelper.isBottomSlab(start)
                && !MovementHelper.isBottomSlab(finish)) return;
        if (!support(c,start,x,y-1,z,a) || !support(c,finish,tx,ty-1,tz,b) || !overhead(c,x,y,z)) return;
        double rise=ty-y+offset(finish,b)-offset(start,a);
        if (rise>1 || rise < -1 || rise>0 && !c.allowParkourAscend || rise<0 && c.maxFallHeightNoWater<1) return;
        double span=Math.hypot(tx-x,tz-z);
        if (span>3.2 && (tall(a) || b!=null || rise!=0) || rise>=1 && span>3.01) return;
        // Flight costs include the time to align on the destination. Don't
        // reward a risky post jump when a short dry walk is already available.
        out.x=tx;
        out.y=ty;
        out.z=tz;
        out.cost=c.biasJump(Math.max(12.0,span*SPRINT_ONE_BLOCK_COST)+c.jumpPenalty);
    }

    @Override
    public double calculateCost(CalculationContext c) {
        int dx=dest.x-src.x, dz=dest.z-src.z;
        MutableMoveResult result=new MutableMoveResult();
        if (dx==0 || dz==0) {
            dx=Integer.signum(dx);
            dz=Integer.signum(dz);
        }
        price(c,src.x,src.y,src.z,dx,dz,result);
        return result.x==dest.x && result.y==dest.y && result.z==dest.z ? result.cost : COST_INF;
    }

    @Override
    protected Set<BetterBlockPos> calculateValidPositions() {
        return src.equals(dest) ? Set.of(src) : Set.of(src,dest);
    }

    @Override
    public MovementState updateState(MovementState state) {
        // If the model was turned off or its safety check rejected the
        // launch, ask for a different route. Never walk off a post.
        return state.setStatus(MovementStatus.UNREACHABLE);
    }
}
