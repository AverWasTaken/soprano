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
import baritone.pathing.neural.Flight;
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

    private static boolean ice(BlockState state) {
        return state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE);
    }

    private static boolean support(CalculationContext c, BlockState state, int x, int y, int z, Material post) {
        if (state.isAir() || !state.getFluidState().isEmpty() || MovementHelper.avoidWalkingInto(state)
                || Baritone.settings().blocksToAvoid.value.contains(state.getBlock())) return false;
        if (post != null) return true;
        return state.getBlock() != Blocks.MAGMA_BLOCK && state.getBlock() != Blocks.SLIME_BLOCK
                && (state.getBlock().getFriction() == 0.6f || ice(state)) && state.getBlock().getSpeedFactor() == 1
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

    // A diagonal can pass a center-cell test and still scrape a wall
    // between samples. Sweep the player's 0.6-wide footprint between
    // block centers, including both sides of a shallow diagonal.
    private static boolean diagonalRoom(CalculationContext c,int x,int y,int z,int dx,int dz,boolean uphill) {
        int a=Math.abs(dx), b=Math.abs(dz);
        for (int u=0;u<=a;u++) for (int v=0;v<=b;v++) {
            // Center-line separation along the normal of the segment.
            // The half extents of a block and a player add up to 0.8.
            if (Math.abs(u*b-v*a)>=0.8*(a+b)) continue;
            int px=x+u*Integer.signum(dx), pz=z+v*Integer.signum(dz);
            // An uphill landing may continue sideways as a platform.
            // Reject tall inside walls, even between center-line samples.
            if (uphill && u==a && v==b) continue;
            if (!c.worldBorder.entirelyContains(px,pz) || !c.bsi.worldContainsLoadedChunk(px,pz)) return false;
            if (overhead(c,px,y,pz)) continue;
            if (!uphill || !overhead(c,px,y+1,pz) || !support(c,c.get(px,y,pz),px,y,pz,null)) return false;
        }
        return true;
    }

    // A single standing block can be enough for a neo. Only offer
    // one- and two-column walls with a dry landing and an open side.
    // The network still has to prove the whole arc from live velocity.
    private static boolean wallBlock(CalculationContext c,int x,int y,int z) {
        BlockState s=c.get(x,y,z);
        return s.getFluidState().isEmpty() && !MovementHelper.avoidWalkingInto(s)
                && !Baritone.settings().blocksToAvoid.value.contains(s.getBlock())
                && s.isCollisionShapeFullBlock(c.bsi.access,new BlockPos(x,y,z));
    }

    private static boolean neoEnd(CalculationContext c,int x,int y,int z) {
        // Neo does not use Flight's long sliding-stop check.
        return wallBlock(c,x,y-1,z) && !ice(c.get(x,y-1,z)) && support(c,c.get(x,y-1,z),x,y-1,z,null)
                && overhead(c,x,y,z) && MovementHelper.fullyPassable(c,x,y+3,z);
    }

    private static boolean openSide(CalculationContext c,int x,int y,int z,int dx,int dz,int span,int sign) {
        for (int i=0;i<=span;i++) {
            int a=x+i*dx+sign*dz, b=z+i*dz-sign*dx;
            if (!c.worldBorder.entirelyContains(a,b) || !c.bsi.worldContainsLoadedChunk(a,b)
                    || !overhead(c,a,y,b) || !MovementHelper.fullyPassable(c,a,y+3,b)) return false;
            if (i>0 && i<span && !c.get(a,y-1,b).isAir()) return false;
            for (int h=y-2;h<y;h++) {
                BlockState s=c.get(a,h,b);
                if (!s.isAir() && !wallBlock(c,a,h,b)) return false;
            }
        }
        return true;
    }

    private static void neo(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        int span=0;
        for (int i=1;i<=3;i++) {
            int a=x+i*dx,b=z+i*dz;
            if (!c.worldBorder.entirelyContains(a,b) || !c.bsi.worldContainsLoadedChunk(a,b)) return;
            if (c.get(a,y,b).isAir()) {
                span=i;
                break;
            }
            if (!wallBlock(c,a,y,b) || !wallBlock(c,a,y+1,b)) return;
        }
        if (span<2) return;
        int tx=x+span*dx,tz=z+span*dz;
        if (!neoEnd(c,x,y,z) || !neoEnd(c,tx,y,tz)
                || !openSide(c,x,y,z,dx,dz,span,1) && !openSide(c,x,y,z,dx,dz,span,-1)) return;
        out.x=tx;
        out.y=y;
        out.z=tz;
        out.cost=c.biasJump(19+span+c.jumpPenalty);
    }

    // Share the common near-edge probes. In particular, a search over flat
    // terrain should not scan every possible landing distance in each lane.
    public static void scan(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        price(c,x,y,z,dx,dz,out);
        if (out.cost<COST_INF || !c.cadenceDiagonal || dx==0 || dz==0) return;
        int a=Math.abs(dx), b=Math.abs(dz);
        if (a+b<4) return;
        int sx=Integer.signum(dx), sz=Integer.signum(dz);
        boolean narrow=a==1 || b==1;
        if (!c.get(x+(narrow && a==1 ? 0:sx),y-1,z+(narrow && b==1 ? 0:sz)).isAir()) return;
        if (a==b) {
            price(c,x,y,z,3*sx,3*sz,out);
        } else {
            price(c,x,y,z,a>b ? 4*sx:dx,b>a ? 4*sz:dz,out);
            if (out.cost<COST_INF) return;
            if (narrow && c.allowMomentumJumps) price(c,x,y,z,a>b ? 5*sx:dx,b>a ? 5*sz:dz,out);
            if (!narrow) price(c,x,y,z,a>b ? 4*sx:3*sx,b>a ? 4*sz:3*sz,out);
        }
    }

    private static boolean ordinaryFloor(CalculationContext c,int x,int y,int z) {
        BlockState s=c.get(x,y-1,z);
        return !ice(s) && !MovementHelper.isBottomSlab(s) && support(c,s,x,y-1,z,null);
    }

    // Only dry, level, full blocks. Check the entire swept width and apex
    // including the three blocks needed to build speed for a setup hop.
    private static void wide(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        int a=Math.abs(dx), b=Math.abs(dz), n=Math.max(a,b);
        boolean hop=n==5;
        if (!Flight.Gap.supports(a,b) || hop && (!c.allowMomentumJumps || !c.cadenceRunUp)) return;
        int sx=Integer.signum(dx), sz=Integer.signum(dz);
        if (!c.get(x+sx*((2*a+n)/(2*n)),y-1,z+sz*((2*b+n)/(2*n))).isAir()) return;
        int tx=x+dx,tz=z+dz;
        if (!c.worldBorder.entirelyContains(tx,tz) || !c.bsi.worldContainsLoadedChunk(tx,tz)
                || !ordinaryFloor(c,tx,y,tz) || !ordinaryFloor(c,x,y,z)) return;
        // An unprovable launch has no ordinary executor. A price penalty
        // alone keeps winning against a long detour, or the only exit.
        // Let this exact directed edge cool down with the failure cache.
        if (c.failedMoves.penalty(x,y,z,tx,y,tz)>0) return;
        for (int i=2;i<n;i++) {
            int px=x+sx*((2*i*a+n)/(2*n)),pz=z+sz*((2*i*b+n)/(2*n));
            if (!c.get(px,y-1,pz).isAir()) return;
        }
        for (int u=0;u<=a;u++) for (int v=0;v<=b;v++) {
            if (Math.abs(u*b-v*a)>=0.8*(a+b)) continue;
            int px=x+sx*u,pz=z+sz*v;
            if (!c.worldBorder.entirelyContains(px,pz) || !c.bsi.worldContainsLoadedChunk(px,pz)
                    || !overhead(c,px,y,pz) || !MovementHelper.fullyPassable(c,px,y+3,pz)) return;
            BlockState below=c.get(px,y-1,pz);
            if (!below.isAir() && !ordinaryFloor(c,px,y,pz)) return;
        }
        if (hop) for (int i=1;i<=3;i++) {
            int px=x-(a>b ? i*sx:0),pz=z-(b>a ? i*sz:0);
            if (!c.worldBorder.entirelyContains(px,pz) || !c.bsi.worldContainsLoadedChunk(px,pz)
                    || !ordinaryFloor(c,px,y,pz) || !overhead(c,px,y,pz) || !MovementHelper.fullyPassable(c,px,y+3,pz)) return;
        }
        out.x=tx;
        out.y=y;
        out.z=tz;
        // A 4-by-3 needs a five-tick corner approach and a tight turn.
        // Prefer stepping one block closer for a more forgiving jump.
        int setup=hop ? 15 : a+b==7 ? 7 : 0;
        out.cost=c.biasJump(Math.max(15,Math.hypot(dx,dz)*SPRINT_ONE_BLOCK_COST)+setup+c.jumpPenalty);
    }

    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        int distance=Math.abs(dx)+Math.abs(dz);
        if (!c.cadenceParkour || distance==0 || !c.allowJumpAtBuildLimit && y>=c.maxY) return;
        boolean cardinal = dx==0 || dz==0;
        if (cardinal ? distance!=1 : distance<3 || !c.cadenceDiagonal) return;
        if (distance>4) {
            wide(c,x,y,z,dx,dz,out);
            return;
        }
        // Cardinal directions scan to the first support. A solid approach
        // is for ordinary walking.
        int count=cardinal ? 4 : Math.max(Math.abs(dx),Math.abs(dz));
        int stepX=cardinal ? dx : Math.round((float)dx/count);
        int stepZ=cardinal ? dz : Math.round((float)dz/count);
        if (cardinal && c.cadenceDiagonal && c.allowNeos && !c.get(x+dx,y,z+dz).isAir()
                && !c.get(x+dx,y+1,z+dz).isAir()) {
            neo(c,x,y,z,dx,dz,out);
            return;
        }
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
            // Permit a full block one level below across a real void.
            // A floor just under the first step is a walk or descent,
            // not a reason to turn ordinary terrain into parkour.
            if (i>=2 && (cardinal || i==count) && c.maxFallHeightNoWater>=1) {
                BlockState low=c.get(tx,y-2,tz);
                BlockState takeoff=c.get(x,y-1,z);
                if (!low.isAir() && (post(low.getBlock())!=null || MovementHelper.isBottomSlab(low)
                        || post(takeoff.getBlock())!=null || MovementHelper.isBottomSlab(takeoff)
                        || c.get(x+stepX,y-2,z+stepZ).isAir()
                        && low.isCollisionShapeFullBlock(c.bsi.access,new BlockPos(tx,y-2,tz)))) {
                    ty--;
                    break;
                }
            }
            if (i==count || !MovementHelper.fullyPassable(c,tx,y-1,tz)) return;
        }
        BlockState start=c.get(x,y-1,z), finish=c.get(tx,ty-1,tz);
        Material a=post(start.getBlock()), b=post(finish.getBlock());
        if (cardinal && ty>=y && a==null && b==null && !MovementHelper.isBottomSlab(start)
                && !MovementHelper.isBottomSlab(finish)) return;
        if (!support(c,start,x,y-1,z,a) || !support(c,finish,tx,ty-1,tz,b) || !overhead(c,x,y,z)) return;
        boolean full=a==null && b==null && !MovementHelper.isBottomSlab(start) && !MovementHelper.isBottomSlab(finish);
        if (!cardinal && full && !diagonalRoom(c,x,y,z,dx,dz,ty>y)) return;
        double rise=ty-y+offset(finish,b)-offset(start,a);
        if (rise>1 || rise < -1 || rise>0 && !c.allowParkourAscend || rise<0 && c.maxFallHeightNoWater<1) return;
        double span=Math.hypot(tx-x,tz-z);
        if (span>3.2 && (tall(a) || b!=null || rise!=0)) return;
        // A 3-by-1 diagonal is sqrt(10) blocks center to center. Offer
        // the uphill edge only between full, non-sliding blocks. Flight
        // must still prove the takeoff, landing and stop from live speed.
        if (rise>=1 && span>3.01 && (!full || ice(start) || ice(finish))) return;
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
