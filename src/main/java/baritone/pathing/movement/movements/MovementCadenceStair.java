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
import baritone.pathing.neural.StairPlan;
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

/** One uninterrupted sprint across a low step, a second two-block column
 * assembled in one flight, and a three-block ledge. Both endpoints already exist. */
public final class MovementCadenceStair extends Movement {
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private static final int LENGTH = 10;
    private final int dx, dz;
    private int action = -1, tick, jumps, placed, takeoff, wait;
    private BlockItem sent;

    private static final class Policy {
        static final CadenceModel MODEL = load();
        static CadenceModel load() {
            try (var file = Policy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-2-Stair.bin")) {
                return CadenceModel.readStair(file);
            } catch (IOException ex) {
                System.err.println("Cadence-2 staircase unavailable: " + ex.getMessage());
                return null;
            }
        }
    }

    public MovementCadenceStair(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(),src,dest,new BetterBlockPos[0],src);
        dx = Integer.signum(dest.x-src.x);
        dz = Integer.signum(dest.z-src.z);
    }

    // Check even the ground between the steps. A missed click must leave an
    // ordinary landing. Only blocks we actually placed may occupy the runway.
    private static boolean lane(CalculationContext c,int x,int y,int z,int dx,int dz,int action,int placed) {
        for (int i=0; i<=LENGTH+2; i++) {
            int a=x+i*dx, b=z+i*dz, gap=LENGTH-i;
            if (!c.worldBorder.entirelyContains(a,b) || !c.bsi.worldContainsLoadedChunk(a,b)) return false;
            int height = gap<=0 ? 3 : placed>0 && gap==StairPlan.single(action) ? 1
                    : placed>1 && gap==StairPlan.pair(action) ? placed-1 : 0;
            for (int h=gap>0 ? -1 : gap==0 ? 0 : 2; h<height; h++)
                if (!solid(c,a,y+h,b)) return false;
            for (int h=height; h<=5; h++)
                if (!c.get(a,y+h,b).isAir() || c.altoAvoidsWalkThrough(a,y+h,b)) return false;
        }
        return true;
    }

    public static void price(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        if (!c.cadenceStep || c.cadenceSpareBlocks()<3 || c.blockReach<4.45 || y<=c.minY || y+5>c.maxY
                || Math.abs(dx)+Math.abs(dz)!=1 || Baritone.settings().rightClickSpeed.value>4) return;
        int a=x+LENGTH*dx, b=z+LENGTH*dz;
        if (c.get(a,y+2,b).isAir() || !c.get(a-dx,y,b-dz).isAir() || !c.get(a,y+3,b).isAir()
                || c.failedMoves.penalty(x,y,z,a,y+3,b)>0 || !lane(c,x,y,z,dx,dz,-1,0)) return;
        // All layout choices must be legal before handing them to the model.
        double place=0;
        for (int gap=2; gap<=7; gap++) {
            if (gap==5) continue;
            int u=a-gap*dx, v=b-gap*dz;
            if (!MovementHelper.canPlaceAgainst(c,u,y-1,v)) return;
            for (int h=y; h<=y+(gap<=4 ? 1 : 0); h++)
                place=Math.max(place,c.costOfPlacingAt(u,h,v,c.get(u,h,v)));
        }
        if (place>=COST_INF || Policy.MODEL==null) return;
        out.x=a;
        out.y=y+3;
        out.z=b;
        out.cost=c.biasJump(30 + c.jumpPenalty) + 3*place*Math.min(1,4.0/c.cadenceSpareBlocks());
    }

    @Override public double calculateCost(CalculationContext c) {
        if (action>=0) return 27+StairPlan.launch(action);
        var out = new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,out);
        return out.x==dest.x && out.y==dest.y && out.z==dest.z ? out.cost : COST_INF;
    }

    private BetterBlockPos target(int choice, int index) {
        int gap = index==0 ? StairPlan.single(choice) : StairPlan.pair(choice);
        return new BetterBlockPos(dest.x-gap*dx,src.y+(index==2 ? 1 : 0),dest.z-gap*dz);
    }

    @Override public BetterBlockPos getPositionToPlace() {
        return placed<3 ? target(Math.max(0,action),placed) : null;
    }

    @Override protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int i=0; i<=LENGTH; i++)
            for (int h=0; h<=3; h++) positions.add(new BetterBlockPos(src.x+i*dx,src.y+h,src.z+i*dz));
        return positions;
    }

    @Override protected boolean safeToCancel(MovementState state) {
        return action<0 || state.getStatus().isComplete();
    }

    @Override public void reset() {
        super.reset();
        action=-1;
        tick=jumps=placed=takeoff=wait=0;
        sent=null;
    }

    private MovementState fail(MovementState state,String reason) {
        if (TRACE) System.out.println("CADENCE stair rejected="+reason+" tick="+tick+" at="+ctx.player().position());
        return state.setStatus(MovementStatus.UNREACHABLE);
    }

    @Override public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus()!=MovementStatus.RUNNING) return state;
        var bot = (Baritone) baritone;
        var player = ctx.player();
        var keys = bot.getInputOverrideHandler();
        var inventory = bot.getInventoryBehavior();
        var live = bot.getPathingBehavior().secretInternalGetCalculationContext();
        if (tick>38 || MovementCadenceStep.veto(bot) || player.hasEffect(MobEffects.JUMP_BOOST)
                || player.hasEffect(MobEffects.SLOW_FALLING) || player.horizontalCollision) return fail(state,"veto");
        double distance=(dest.x+0.5-player.getX())*dx+(dest.z+0.5-player.getZ())*dz-0.5;
        double side=(src.x+0.5-player.getX())*dz-(src.z+0.5-player.getZ())*dx;
        var v=ctx.playerMotion();
        double speed=v.x*dx+v.z*dz;
        if (Math.abs(side)>(action<0 ? 0.5 : 0.38) || player.getY()<src.y) return fail(state,"drift");
        float yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        state.setInput(Input.MOVE_FORWARD,true).setInput(Input.SPRINT,true);
        state.setTarget(new MovementState.MovementTarget(new Rotation(yaw,0),true));
        if (action<0) {
            if (++wait>8) return fail(state,"start");
            if (!player.onGround() || keys.settleActive() || !keys.getBlockPlaceHelper().ready()) return state;
            // Carry the last sprint jump onto the runway. Friction puts an
            // unusually fast landing back in the model's range in one tick.
            if (speed>0.34 && distance>9) return state;
            if (player.getY()!=src.y
                    || Math.abs(player.getAttributeValue(Attributes.MOVEMENT_SPEED)/(player.isSprinting()?1.3:1)-0.1)>0.0001)
                return fail(state,"approach");
            double lateral=v.x*dz-v.z*dx;
            if (Math.abs(side)>0.3 || Math.abs(lateral)>0.04) {
                if (distance<8.7 || !lane(live,src.x,src.y,src.z,dx,dz,-1,0)) return fail(state,"alignment");
                float turn=StairPlan.turn(side,lateral);
                state.setTarget(new MovementState.MovementTarget(new Rotation(yaw-turn,0),true));
                if (TRACE) System.out.println("CADENCE stair aligning side="+side+" lateral="+lateral+" turn="+turn);
                return state;
            }
            int choice=new StairPlan().choose(Policy.MODEL.new Session(),distance,speed);
            if (choice<0) return fail(state,"forecast");
            var cell=target(choice,0);
            if (!inventory.selectRunningBlocks(cell,3,true)) return fail(state,"inventory");
            if (inventory.handWaitingOnSwap()) return state;
            action=choice;
            if (TRACE) System.out.println("CADENCE stair action="+action+" distance="+distance+" speed="+speed);
        }
        if (sent!=null && ctx.world().getBlockState(getPositionToPlace()).is(sent.getBlock())) {
            placed++;
            sent=null;
        }
        if (!lane(live,src.x,src.y,src.z,dx,dz,action,placed)) return fail(state,"terrain");
        if (player.onGround() && tick>=StairPlan.launch(action)) {
            if (player.getY()!=src.y+jumps || jumps==1 && placed!=1 || jumps>=2 && placed!=3)
                return fail(state,"landing");
            if (jumps==3) {
                if (distance>0) return fail(state,"exit");
                if (TRACE) System.out.println("CADENCE stair cleared tick="+tick+" speed="+speed);
                return state.setStatus(MovementStatus.SUCCESS);
            }
            takeoff=tick;
            jumps++;
            state.setInput(Input.JUMP,true);
        }
        if (sent==null && (jumps==1 && placed==0 || jumps==2 && placed<3)) {
            var cell=getPositionToPlace();
            var below=cell.below();
            int age=tick-takeoff;
            if (age>(placed==2 ? 7 : 3)) return fail(state,"missed ray");
            // Aim ahead by one physics tick, keeping yaw straight through
            // the jump. Placement still requires a real hit on that exact face.
            double ahead=distance+0.5-(placed==0 ? StairPlan.single(action) : StairPlan.pair(action));
            double height=ctx.playerHead().y-cell.y;
            double pitch=Math.atan2(height+(age==0 ? 0.42 : v.y),
                    Math.max(0.01,ahead-speed-(age==0 ? 0.3274 : 0.02548)));
            state.setTarget(new MovementState.MovementTarget(new Rotation(yaw,(float)Math.toDegrees(pitch)),true));
            if (age>0 && !player.onGround() && keys.getBlockPlaceHelper().ready() && !keys.settleActive()
                    && ctx.objectMouseOver() instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK
                    && hit.getBlockPos().equals(below) && hit.getDirection()==Direction.UP) {
                if (live.costOfPlacingAt(cell.x,cell.y,cell.z,ctx.world().getBlockState(cell))>=COST_INF
                        || MovementHelper.opensWhenClicked(ctx.world().getBlockState(below),ctx.world(),below)
                        || !MovementHelper.canPlaceAgainst(ctx,below)
                        || !inventory.selectRunningBlocks(cell,3-placed,false)
                        || inventory.handWaitingOnSwap()) return fail(state,"click");
                if (!(player.getMainHandItem().getItem() instanceof BlockItem item)
                        || !item.getBlock().defaultBlockState().isCollisionShapeFullBlock(ctx.world(),cell))
                    return fail(state,"item");
                sent=item;
                state.setInput(Input.CLICK_RIGHT,true);
                if (TRACE) System.out.println("CADENCE stair click tick="+tick+" target="+cell);
            }
        }
        tick++;
        return state;
    }
}
