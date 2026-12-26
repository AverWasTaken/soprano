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
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.StackPlan;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.Direction;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import static baritone.pathing.movement.movements.MovementCadenceStep.solid;

/** Build a two- or three-block column in successive jumps, then leave it for a real ledge. */
public final class MovementCadenceStack extends Movement {
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private final int dx, dz, height;
    private final BetterBlockPos base;
    private int action = -1, tick, jumps, placed, wait;
    private BlockItem sent;

    private static final class Policy {
        static final CadenceModel MODEL = load();
        static CadenceModel load() {
            try (var file = Policy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-2-Stack.bin")) {
                return CadenceModel.readStack(file);
            } catch (IOException e) {
                System.err.println("Cadence-2 stack unavailable: " + e.getMessage());
                return null;
            }
        }
    }

    public MovementCadenceStack(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(),src,dest,new BetterBlockPos[0],src);
        dx = Integer.signum(dest.x-src.x);
        dz = Integer.signum(dest.z-src.z);
        base = new BetterBlockPos(dest.x-dx,src.y,dest.z-dz);
        height = dest.y-src.y;
    }

    private static boolean clear(CalculationContext c,int x,int y,int z,int dx,int dz,int height,int placed) {
        if (y <= c.minY || y+height+2 > c.maxY || !c.worldBorder.canPlaceAt(x,z)) return false;
        for (int i=0; i<=2; i++) {
            int a=x+dx*i, b=z+dz*i;
            int floor = y+(i==0 ? placed : height)-1;
            if (!c.bsi.worldContainsLoadedChunk(a,b) || !c.worldBorder.entirelyContains(a,b)
                    || !solid(c,a,floor,b)) return false;
            for (int j=floor+1; j<=y+height+2; j++)
                if (!c.get(a,j,b).isAir() || c.altoAvoidsWalkThrough(a,j,b)) return false;
        }
        for (int j=0; j<height; j++) if (!solid(c,x+dx,y+j,z+dz)) return false;
        return true;
    }

    // Up to two blocks of the approach can overlap the first jump. The
    // adjacent edge competes with water for exactly the same endpoint.
    public static boolean offer(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        if (!c.cadenceStep || c.cadenceSpareBlocks()<2 || c.blockReach<3 || Math.abs(dx)+Math.abs(dz)!=1) return false;
        int startX=x, startZ=z;
        int run=0;
        while (c.get(x+dx,y+2,z+dz).isAir()) {
            if (++run>2) return false;
            x+=dx;
            z+=dz;
        }
        for (int i=0; i<run; i++) {
            int a=startX+i*dx, b=startZ+i*dz;
            if (!c.bsi.worldContainsLoadedChunk(a,b) || !c.worldBorder.entirelyContains(a,b)
                    || !solid(c,a,y-1,b)) return false;
            for (int j=0; j<=3; j++)
                if (!c.get(a,y+j,b).isAir() || c.altoAvoidsWalkThrough(a,y+j,b)) return false;
        }
        int height = c.get(x+dx,y+3,z+dz).isAir() ? 3 : 4;
        if (c.cadenceSpareBlocks() < height-1 || c.failedMoves.penalty(startX,y,startZ,x+dx,y+height,z+dz)>0
                || !clear(c,x,y,z,dx,dz,height,0) || !MovementHelper.canPlaceAgainst(c,x,y-1,z)
                || Policy.MODEL == null) return false;
        double price = c.biasJump(height*9 + c.jumpPenalty);
        for (int j=0; j<height-1; j++) {
            double cost = c.costOfPlacingAt(x,y+j,z,c.get(x,y+j,z));
            if (cost >= COST_INF) return false;
            price += cost*Math.min(1,4.0/c.cadenceSpareBlocks());
        }
        if (price >= out.cost) return false;
        out.x=x+dx;
        out.y=y+height;
        out.z=z+dz;
        out.cost=price;
        return true;
    }

    @Override public double calculateCost(CalculationContext c) {
        if (action >= 0) return height*9 + StackPlan.launch(action);
        var out = new MutableMoveResult();
        return offer(c,src.x,src.y,src.z,dx,dz,out) && out.x==dest.x && out.y==dest.y && out.z==dest.z ? out.cost : COST_INF;
    }

    @Override public BetterBlockPos getPositionToPlace() {
        return placed < height-1 ? base.above(placed) : null;
    }

    @Override protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int i=0; i<=height; i++) positions.add(base.above(i));
        for (int i=0; i<Math.abs(src.x-base.x)+Math.abs(src.z-base.z); i++) {
            positions.add(new BetterBlockPos(src.x+i*dx,src.y,src.z+i*dz));
            positions.add(new BetterBlockPos(src.x+i*dx,src.y+1,src.z+i*dz));
        }
        positions.add(dest);
        positions.add(dest.above());
        return positions;
    }

    @Override protected boolean safeToCancel(MovementState state) {
        return action<0 || state.getStatus().isComplete();
    }

    @Override public void reset() {
        super.reset();
        action=-1;
        tick=jumps=placed=wait=0;
        sent=null;
    }

    private MovementState fail(MovementState state,String reason) {
        if (TRACE) System.out.println("CADENCE stack rejected="+reason+" tick="+tick+" at="+ctx.player().position());
        logDebug("Not doing that stack: " + reason);
        return state.setStatus(MovementStatus.UNREACHABLE);
    }

    @Override public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus()!=MovementStatus.RUNNING) return state;
        Baritone bot=(Baritone) baritone;
        var p=ctx.player();
        var inventory=bot.getInventoryBehavior();
        var keys=bot.getInputOverrideHandler();
        var live=bot.getPathingBehavior().secretInternalGetCalculationContext();
        if (tick>45 || MovementCadenceStep.veto(bot) || p.hasEffect(MobEffects.JUMP_BOOST)
                || p.hasEffect(MobEffects.SLOW_FALLING)) return fail(state,"veto");
        double distance=(dest.x+0.5-p.getX())*dx+(dest.z+0.5-p.getZ())*dz-0.5;
        double side=(src.x+0.5-p.getX())*dz-(src.z+0.5-p.getZ())*dx;
        if (Math.abs(side)>0.38 || p.getY()<src.y) return fail(state,"drift");
        if (action<0) {
            if (++wait>8) return fail(state,"approach");
            if (!p.onGround() || keys.settleActive() || !keys.getBlockPlaceHelper().ready()) return state;
            var v=ctx.playerMotion();
            if (p.getY()!=src.y || Math.abs(v.x*dz-v.z*dx)>0.04
                    || Math.abs(p.getAttributeValue(Attributes.MOVEMENT_SPEED)/(p.isSprinting()?1.3:1)-0.1)>0.0001)
                return fail(state,"approach");
            if (!inventory.selectThrowawayForLocation(true,base.x,base.y,base.z,true)) return fail(state,"inventory");
            if (inventory.handWaitingOnSwap()) return state;
            action=new StackPlan().choose(Policy.MODEL.new Session(),distance,v.x*dx+v.z*dz,height);
            if (action<0) return fail(state,"forecast");
            if (TRACE) System.out.println("CADENCE stack action="+action+" height="+height+" distance="+distance);
        }
        if (sent!=null && ctx.world().getBlockState(base.above(placed)).is(sent.getBlock())) {
            placed++;
            sent=null;
        }
        if (!clear(live,base.x,base.y,base.z,dx,dz,height,placed)) return fail(state,"terrain");
        int launch=StackPlan.launch(action);
        if (p.onGround() && tick>=launch) {
            if (jumps==height) {
                if (p.getY()!=dest.y || distance>0) return fail(state,"exit");
                return state.setStatus(MovementStatus.SUCCESS);
            }
            if (jumps!=placed || p.getY()!=src.y+placed) return fail(state,"landing");
            jumps++;
            state.setInput(Input.JUMP,true);
        }
        int remaining=launch+9*(height-1)-tick;
        float yaw = (float)Math.toDegrees(Math.atan2(-dx,dz));
        if (placed<height-1 && sent==null) {
            state.setPlacementTarget(new Rotation(yaw,90));
        } else {
            state.setTarget(new MovementState.MovementTarget(new Rotation(yaw,0),false));
        }
        // One click per flight. Delay until a whole block fits and the
        // actual crosshair points at the previous support's upper face.
        if (jumps>placed && jumps<height && sent==null && !p.onGround() && p.getY()>=src.y+placed+1) {
            BetterBlockPos cell=base.above(placed), below=cell.below();
            if (p.blockPosition().below().equals(cell) && ctx.objectMouseOver() instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK
                    && hit.getBlockPos().equals(below) && hit.getDirection()==Direction.UP
                    && keys.getBlockPlaceHelper().ready() && !keys.settleActive()) {
                if (live.costOfPlacingAt(cell.x,cell.y,cell.z,ctx.world().getBlockState(cell))>=COST_INF
                        || MovementHelper.opensWhenClicked(ctx.world().getBlockState(below),ctx.world(),below)
                        || !MovementHelper.canPlaceAgainst(ctx,below)
                        || !inventory.selectThrowawayForLocation(true,cell.x,cell.y,cell.z,true))
                    return fail(state,"click");
                if (!inventory.handWaitingOnSwap()) {
                    if (!(p.getMainHandItem().getItem() instanceof BlockItem item)
                            || !item.getBlock().defaultBlockState().isCollisionShapeFullBlock(ctx.world(),cell))
                        return fail(state,"item");
                    sent=item;
                    state.setInput(Input.CLICK_RIGHT,true);
                    if (TRACE) System.out.println("CADENCE stack click tick="+tick+" target="+cell);
                }
            }
        }
        state.setInput(Input.MOVE_FORWARD,StackPlan.push(action,tick,remaining));
        state.setInput(Input.SPRINT,StackPlan.sprint(action,tick,remaining));
        tick++;
        return state;
    }
}
