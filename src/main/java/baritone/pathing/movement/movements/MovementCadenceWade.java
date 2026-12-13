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
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * One proposed step in a shallow current, with a normal floor all the
 * way to a dry bank. Never makes flowing water walkable for a movement
 * which cannot check where the current will deposit a drifting player.
 */
public final class MovementCadenceWade extends Movement {
    private static final BetterBlockPos[] EMPTY=new BetterBlockPos[0];

    public MovementCadenceWade(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(),src,dest,EMPTY);
    }

    private static boolean bed(CalculationContext c,int x,int y,int z,boolean wet) {
        if (!c.worldBorder.entirelyContains(x,z) || !c.bsi.worldContainsLoadedChunk(x,z)
                || c.altoAvoidsWalkThrough(x,y,z)) return false;
        if (wet) {
            BlockState water=c.get(x,y,z);
            if (!water.is(Blocks.WATER)) return false;
            int level=water.getValue(LiquidBlock.LEVEL);
            if (level<1 || level>7) return false;
        } else if (!c.get(x,y,z).isAir() || !MovementHelper.canWalkThrough(c,x,y,z)) return false;
        BlockState s=c.get(x,y-1,z);
        return !s.isAir() && s.getFluidState().isEmpty() && !s.is(Blocks.MAGMA_BLOCK)
                && !s.is(Blocks.SLIME_BLOCK) && !MovementHelper.avoidWalkingInto(s)
                && !Baritone.settings().blocksToAvoid.value.contains(s.getBlock())
                && s.getBlock().getFriction()==0.6f && s.getBlock().getSpeedFactor()==1
                && s.getBlock().getJumpFactor()==1 && MovementHelper.canWalkOn(c,x,y-1,z,s)
                && s.isCollisionShapeFullBlock(c.bsi.access,new BlockPos(x,y-1,z))
                && MovementHelper.fullyPassable(c,x,y+1,z) && MovementHelper.fullyPassable(c,x,y+2,z);
    }

    public static void price(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        if (!c.cadenceWading || Math.abs(dx)+Math.abs(dz)!=1) return;
        int a=x+dx, b=z+dz, h=y;
        boolean wet=c.getBlock(x,y,z)==Blocks.WATER;
        if (!wet) {
            // Only step down from a bank, never follow a waterfall.
            int limit=Math.min(2,c.maxFallHeightNoWater);
            while (y-h<limit && c.get(a,h,b).isAir()) h--;
        }
        boolean next=c.getBlock(a,h,b)==Blocks.WATER;
        // A declined crossing has no ordinary movement to fall back on.
        // Give other routes a chance until this edge's failure expires.
        if (!wet && !next || c.failedMoves.penalty(x,y,z,a,h,b)>0
                || !bed(c,x,y,z,wet) || !bed(c,a,h,b,next)) return;
        for (int j=h+3;j<=y+1;j++) if (!MovementHelper.fullyPassable(c,a,j,b)) return;
        // Leave sources and long upstream swims to the regular planner.
        int change=wet && next ? c.get(a,h,b).getValue(LiquidBlock.LEVEL)-c.get(x,y,z).getValue(LiquidBlock.LEVEL):0;
        if (change<0) return;
        out.x=a;
        out.y=h;
        out.z=b;
        // Conservative price for a cross-current. A dry alternative or
        // a short verified jump is usually faster than entering a ford.
        out.cost=Math.max(6,c.waterWalkSpeed)+(change>0 ? 0:4)+3*(y-h);
    }

    @Override
    public double calculateCost(CalculationContext c) {
        MutableMoveResult result=new MutableMoveResult();
        price(c,src.x,src.y,src.z,dest.x-src.x,dest.z-src.z,result);
        return result.y==dest.y ? result.cost:COST_INF;
    }

    @Override
    protected Set<BetterBlockPos> calculateValidPositions() {
        return src.equals(dest) ? Set.of(src):Set.of(src,dest);
    }

    @Override
    public MovementState updateState(MovementState state) {
        // No fallback keys here. Only the measured neural controller can
        // enter a current, after simulating the release to a safe stop.
        return state.setStatus(MovementStatus.UNREACHABLE);
    }
}
