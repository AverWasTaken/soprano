/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.Rotation;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.MovementState;
import baritone.pathing.neural.CurrentPlan;
import baritone.utils.ExperimentalMovement;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.core.Direction;

import java.util.HashSet;
import java.util.Set;

/** Cross runoff above a flat, shallow bed. A dry crossing ends on the far
 * bank. A waterfall transfer ends immediately before the vertical current. */
public final class MovementCurrentHop extends Movement {
    private static final boolean TRACE=Boolean.getBoolean("soprano.cadence.trace");
    private final int dx,dz,length;
    private final boolean wetExit;
    private CurrentPlan.Hop hop;
    private int tick;
    private boolean second;
    private BlockItem sent;

    public MovementCurrentHop(CalculationContext c,BetterBlockPos src,BetterBlockPos dest) {
        super(c.getBaritone(),src,dest,new BetterBlockPos[0]);
        dx=Integer.signum(dest.x-src.x);
        dz=Integer.signum(dest.z-src.z);
        length=Math.abs(dest.x-src.x)+Math.abs(dest.z-src.z);
        wetExit=c.get(dest.x,dest.y,dest.z).is(Blocks.WATER);
    }

    private static boolean bed(CalculationContext c,int x,int y,int z) {
        if (!c.worldBorder.entirelyContains(x,z) || !c.bsi.worldContainsLoadedChunk(x,z)
                || !MovementCadenceStep.solid(c,x,y-1,z) || c.altoAvoidsWalkThrough(x,y,z)) return false;
        for (int i=1;i<=4;i++) if (!c.get(x,y+i,z).isAir() || c.altoAvoidsWalkThrough(x,y+i,z)) return false;
        return true;
    }

    public static void price(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        if (!c.cadenceRunoff || y+4>c.maxY || y<=c.minY || Math.abs(dx)+Math.abs(dz)!=1
                || !c.get(x+2*dx,y,z+2*dz).is(Blocks.WATER)
                || !c.get(x+dx,y,z+dz).isAir() || !c.get(x,y,z).isAir()
                || !bed(c,x,y,z) || !bed(c,x+dx,y,z+dz)) return;
        int width=0;
        double penalty=0;
        for (int i=2;i<=8;i++) {
            int a=x+dx*i,b=z+dz*i;
            var water=c.get(a,y,b);
            if (!water.is(Blocks.WATER)) break;
            if (!bed(c,a,y,b) || water.getValue(LiquidBlock.LEVEL)<1 || water.getValue(LiquidBlock.LEVEL)>7) return;
            width++;
            if (i>=3 && i<=4) {
                if (!MovementHelper.canPlaceAgainst(c,a,y-1,b)) penalty=COST_INF;
                penalty=Math.max(penalty,c.costOfPlacingAt(a,y,b,water));
            }
        }
        int end=CurrentPlan.destination(width);
        boolean skip=end<8;
        int a=x+end*dx,b=z+end*dz;
        if (c.failedMoves.penalty(x,y,z,a,y,b)>0) return;
        if (!skip && (!c.cadenceStep || c.cadenceSpareBlocks()<1 || penalty>=COST_INF || c.blockReach<4.45)) return;
        if (width==7) {
            // Never offer a wet landing in open water. It must feed a
            // verified climb and still be supported if a click is lost.
            var climb=new MutableMoveResult();
            MovementWaterfall.price(c,a,y,b,dx,dz,climb);
            if (climb.cost>=COST_INF || Math.abs(climb.x-a)+Math.abs(climb.z-b)>3) return;
        } else {
            for (int i=2+width;i<=end+2;i++) {
                int u=x+dx*i,v=z+dz*i;
                if (!c.get(u,y,v).isAir() || !bed(c,u,y,v)) return;
            }
        }
        out.x=a;
        out.y=y;
        out.z=b;
        out.cost=skip ? 13 : 24+penalty*Math.min(1,4.0/c.cadenceSpareBlocks());
    }

    @Override public double calculateCost(CalculationContext c) {
        if (hop!=null) return length==4 ? 13 : 24;
        var out=new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,out);
        return out.x==dest.x && out.y==dest.y && out.z==dest.z ? out.cost : COST_INF;
    }

    @Override protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> valid=new HashSet<>();
        for (int i=0;i<=length+1;i++) for (int h=0;h<=2;h++) valid.add(new BetterBlockPos(src.x+i*dx,src.y+h,src.z+i*dz));
        return valid;
    }

    @Override protected boolean safeToCancel(MovementState state) {
        return hop==null || state.getStatus().isComplete();
    }

    @Override public void reset() {
        super.reset();
        hop=null;
        sent=null;
        second=false;
        tick=0;
    }

    private MovementState fail(MovementState state,String why) {
        if (TRACE) System.out.println("CADENCE runoff rejected="+why+" t="+tick+" at="+ctx.player().position());
        logDebug("Not doing that runoff: " + why);
        return state.setStatus(MovementStatus.UNREACHABLE);
    }

    @Override public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus()!=MovementStatus.RUNNING) return state;
        var bot=(Baritone)baritone;
        var p=ctx.player();
        var v=ctx.playerMotion();
        double x=p.getX()-src.x-.5,z=p.getZ()-src.z-.5;
        double along=x*dx+z*dz+.5;
        float yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        state.setTarget(new MovementState.MovementTarget(new Rotation(yaw,0),false));
        if (hop!=null && along>=length && (wetExit && second || p.onGround() && p.getY()==src.y))
            return state.setStatus(MovementStatus.SUCCESS);
        if (tick>32 || Math.abs(x*dz-z*dx)>.35 || p.horizontalCollision || p.hasEffect(MobEffects.JUMP_BOOST)
                || p.hasEffect(MobEffects.SLOW_FALLING) || MovementCadenceStep.jumpVeto(bot)
                || !Baritone.settings().cadenceInteractions.value || !ExperimentalMovement.cadenceGoal(bot))
            return fail(state,"approach");
        var inventory=bot.getInventoryBehavior();
        var keys=bot.getInputOverrideHandler();
        if (hop==null) {
            if (calculateCost(new CalculationContext(bot))>=COST_INF) return fail(state,"terrain");
            if (!p.onGround() || p.getY()!=src.y || Math.abs(v.x*dz-v.z*dx)>.025
                    || Math.abs(p.getAttributeValue(Attributes.MOVEMENT_SPEED)/(p.isSprinting()?1.3:1)-.1)>.0001)
                return fail(state,"entry");
            int[] levels=new int[7];
            int n=0;
            while (n<levels.length) {
                var cell=ctx.world().getBlockState(src.offset((2+n)*dx,0,(2+n)*dz));
                if (!cell.is(Blocks.WATER)) break;
                levels[n++]=cell.getValue(LiquidBlock.LEVEL);
            }
            hop=new CurrentPlan(java.util.Arrays.copyOf(levels,n)).choose(along,v.x*dx+v.z*dz,wetExit);
            if (hop==null || hop.support()!=0 && (!inventory.selectRunningBlocks(support(),1,true)
                    || inventory.handWaitingOnSwap() || !keys.getBlockPlaceHelper().ready())) return fail(state,"forecast");
            if (TRACE) System.out.println("CADENCE runoff "+hop+" at="+p.position());
        }
        state.setInput(Input.MOVE_FORWARD,true).setInput(Input.SPRINT,true);
        int age=tick++-hop.launch();
        if (age==0) state.setInput(Input.JUMP,true);
        if (age<0 || hop.support()==0 || second) return state;
        var cell=support();
        var below=cell.below();
        var actual=ctx.world().getBlockState(cell);
        if (age>0 && p.onGround()) {
            if (sent==null || !actual.is(sent.getBlock()) || p.getY()!=src.y+1) return fail(state,"touchdown");
            second=true;
            return state.setInput(Input.JUMP,true);
        }
        if (sent!=null) return state;
        if (age>3 || !actual.is(Blocks.WATER) || actual.getValue(LiquidBlock.LEVEL)<1
                || actual.getValue(LiquidBlock.LEVEL)>7) return fail(state,"changed");
        double ahead=hop.support()+.5-along-(v.x*dx+v.z*dz)-(age==0 ? .3274 : .02548);
        double height=ctx.playerHead().y-src.y+(age==0 ? .42 : v.y);
        state.setPlacementTarget(new Rotation(yaw,(float)Math.toDegrees(Math.atan2(height,ahead))));
        if (age>0 && !p.onGround() && keys.getBlockPlaceHelper().ready() && !keys.settleActive()
                && ctx.objectMouseOver() instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK
                && hit.getBlockPos().equals(below) && hit.getDirection()==Direction.UP) {
            var c=new CalculationContext(bot);
            if (!c.cadenceStep || c.costOfPlacingAt(cell.x,cell.y,cell.z,actual)>=COST_INF
                    || MovementHelper.opensWhenClicked(ctx.world().getBlockState(below),ctx.world(),below)
                    || !MovementHelper.canPlaceAgainst(ctx,below) || !inventory.selectRunningBlocks(cell,1,false)
                    || inventory.handWaitingOnSwap() || !(p.getMainHandItem().getItem() instanceof BlockItem item)
                    || !item.getBlock().defaultBlockState().isCollisionShapeFullBlock(ctx.world(),cell)) return fail(state,"click");
            sent=item;
            state.setInput(Input.CLICK_RIGHT,true);
        }
        return state;
    }

    private BetterBlockPos support() { return new BetterBlockPos(src.x+hop.support()*dx,src.y,src.z+hop.support()*dz); }
}
