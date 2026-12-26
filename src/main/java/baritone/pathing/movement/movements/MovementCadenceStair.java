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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

import static baritone.pathing.movement.movements.MovementCadenceStep.solid;

/** An uninterrupted two- or three-jump climb. Only actual supports are
 * clicked, and short approaches can land one cell farther onto the plateau. */
public final class MovementCadenceStair extends Movement {
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private final int dx, dz, run;
    private final BetterBlockPos face;
    private final StairPlan.Terrain lane;
    private int action = -1, tick, jumps, stage, remaining, takeoff, wait;
    private BlockItem sent;

    private static final class Policy {
        static final CadenceModel MODEL = load();
        static CadenceModel load() {
            try (var file = Policy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stair.bin")) {
                return CadenceModel.readStair(file);
            } catch (IOException ex) {
                System.err.println("Cadence-3 staircase unavailable: " + ex.getMessage());
                return null;
            }
        }
    }

    private static final class Recovery {
        static final CadenceModel MODEL=load();
        private static CadenceModel load() {
            try (var file=Recovery.class.getResourceAsStream("/assets/soprano/cadence/Cadence-3-Recovery.bin")) {
                return CadenceModel.readRecovery(file);
            } catch (IOException ex) {
                System.err.println("Cadence falling back to straight jumps: "+ex.getMessage());
                return null;
            }
        }
    }

    public MovementCadenceStair(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(),src,dest,new BetterBlockPos[0],src);
        dx = Integer.signum(dest.x-src.x);
        dz = Integer.signum(dest.z-src.z);
        int rise=dest.y-src.y;
        int inset=c.get(dest.x-dx,dest.y-1,dest.z-dz).isAir() ? 0 : 1;
        run=Math.abs(dest.x-src.x)+Math.abs(dest.z-src.z)-inset;
        face=new BetterBlockPos(dest.x-inset*dx,src.y,dest.z-inset*dz);
        var initial=scan(c,src.x,src.y,src.z,dx,dz,run,rise,inset,null,-1,0);
        lane=initial==null ? new StairPlan.Terrain(rise,inset,-1) : initial;
    }

    private static boolean passable(CalculationContext c,int x,int y,int z) {
        var s=c.get(x,y,z);
        return s.isAir() || (s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.LEAF_LITTER)
                || s.is(Blocks.FERN)) && !Baritone.settings().blocksToAvoid.value.contains(s.getBlock())
                && MovementHelper.canWalkThrough(c,x,y,z,s);
    }

    // The floor between the supports must remain safe even after a missed
    // click. Recognize existing full blocks on the approach before planning.
    // Once committed, require exactly the original terrain plus our clicks.
    private static StairPlan.Terrain scan(CalculationContext c,int x,int y,int z,int dx,int dz,int run,int rise,int inset,
                            StairPlan.Terrain lane,int action,int stage) {
        int rocks=0, plants=0, upper=0;
        // Touchdown is in [0.1,0.9] of the destination cell. Even a full
        // sprint release stops on the next cell. A hill may rise again after it.
        for (int i=0; i<=run+inset+1; i++) {
            int a=x+i*dx, b=z+i*dz, gap=run-i;
            if (!c.worldBorder.entirelyContains(a,b) || !c.bsi.worldContainsLoadedChunk(a,b)) return null;
            int height = gap<=0 ? rise : 0;
            if (gap>0) {
                if (lane==null) {
                    if (!passable(c,a,y,b)) {
                        if (gap>(rise==3 ? 7 : 4) || i<2) return null;
                        rocks |= 1<<gap;
                        height=1;
                        if (!passable(c,a,y+1,b)) {
                            if (rise!=3 || gap>4) return null;
                            upper |= 1<<gap;
                            height=2;
                        }
                    }
                } else {
                    height=lane.height(gap);
                    if (stage>0 && gap==StairPlan.single(action)) height=1;
                    if (stage>1 && gap==StairPlan.pair(action)) height=stage-1;
                }
            }
            for (int h=gap>0 ? -1 : gap==0 ? 0 : rise-1; h<height; h++) {
                // A one-cell recess below a two-high lip cannot admit a
                // standing player. Require a safe floor even there.
                if (gap==0 && rise==2 && h==0 && c.get(a,y,b).isAir()
                        && !c.altoAvoidsWalkThrough(a,y,b) && solid(c,a,y-1,b)) continue;
                if (!solid(c,a,y+h,b)) return null;
            }
            for (int h=height; h<=rise+2; h++) {
                if (!passable(c,a,y+h,b) || c.altoAvoidsWalkThrough(a,y+h,b)) return null;
                if (gap>0 && !c.get(a,y+h,b).isAir()) plants|=1<<gap;
            }
        }
        if (lane==null) return new StairPlan.Terrain(rise,inset,rocks,plants,upper);
        return (plants & ~lane.plants())==0 ? lane : null;
    }

    private boolean clear(CalculationContext c) {
        return lane.rocks()>=0 && scan(c,src.x,src.y,src.z,dx,dz,run,lane.rise(),lane.inset(),lane,action,stage)!=null;
    }

    public static void price(CalculationContext c,int x,int y,int z,int dx,int dz,MutableMoveResult out) {
        if (!c.cadenceStep || c.cadenceSpareBlocks()<1 || c.blockReach<4.45 || y<=c.minY
                || Math.abs(dx)+Math.abs(dz)!=1) return;
        // Find the front of the plateau. The two-block version is a single
        // placed vault. A three-block rise normally needs three placements.
        for (int run=10; run>=5; run--) {
            int a=x+run*dx, b=z+run*dz, rise=run>=8 ? 3 : 2;
            if (y+rise+2>c.maxY || c.get(a,y+rise-1,b).isAir() || !passable(c,a,y+rise,b)
                    || !c.get(a-dx,y+rise-1,b-dz).isAir()) continue;
            int inset=run<rise*3 ? 1 : 0;
            var lane=scan(c,x,y,z,dx,dz,run,rise,inset,null,-1,0);
            if (lane==null || c.failedMoves.penalty(x,y,z,a+inset*dx,y+rise,b+inset*dz)>0) continue;
            if (c.cadenceSpareBlocks()<lane.needed() || lane.needed()<0
                    || rise==3 && (lane.rocks() & 0x1c)==0 && Baritone.settings().rightClickSpeed.value>4) return;
            // Every layout the policy may select must be legal. Price only
            // the cells the player will actually have to fill.
            int firsts=0, pairs=0;
            for (int choice=0; choice<StairPlan.ACTIONS; choice+=8) {
                if (!lane.accepts(choice)) continue;
                firsts|=1<<StairPlan.single(choice);
                if (rise==3) pairs|=1<<StairPlan.pair(choice);
            }
            if (firsts==0) return;
            double place=0;
            for (int gap=2; gap<=7; gap++) {
                if (((firsts|pairs) & 1<<gap)==0) continue;
                int u=a-gap*dx, v=b-gap*dz;
                int low=lane.height(gap), high=(pairs & 1<<gap)==0 ? 0 : 1;
                if (low>high) continue;
                if (!MovementHelper.canPlaceAgainst(c,u,y+low-1,v)) return;
                for (int h=y+low; h<=y+high; h++)
                    place=Math.max(place,c.costOfPlacingAt(u,h,v,c.get(u,h,v)));
            }
            if (place>=COST_INF || Policy.MODEL==null) return;
            out.x=a+inset*dx;
            out.y=y+rise;
            out.z=b+inset*dz;
            out.cost=c.biasJump(9*rise+3+c.jumpPenalty) + lane.needed()*place*Math.min(1,4.0/c.cadenceSpareBlocks());
            return;
        }
    }

    @Override public double calculateCost(CalculationContext c) {
        if (action>=0) return 9*lane.rise()+StairPlan.launch(action);
        var out = new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,out);
        return out.x==dest.x && out.y==dest.y && out.z==dest.z && clear(c) ? out.cost : COST_INF;
    }

    private BetterBlockPos target(int choice, int index) {
        int gap = index==0 ? StairPlan.single(choice) : StairPlan.pair(choice);
        return new BetterBlockPos(face.x-gap*dx,src.y+(index==2 ? 1 : 0),face.z-gap*dz);
    }

    @Override public BetterBlockPos getPositionToPlace() {
        if (lane.needed()==0) return null;
        if (action<0) {
            for (int choice=0; choice<StairPlan.ACTIONS; choice+=8)
                if (lane.accepts(choice)) return target(choice,lane.next(choice,0));
            return null;
        }
        return stage<lane.stages() ? target(action,stage) : null;
    }

    @Override protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int i=0; i<=run+lane.inset(); i++)
            for (int h=0; h<=lane.rise(); h++) positions.add(new BetterBlockPos(src.x+i*dx,src.y+h,src.z+i*dz));
        return positions;
    }

    @Override protected boolean safeToCancel(MovementState state) {
        return action<0 || state.getStatus().isComplete();
    }

    @Override public void reset() {
        super.reset();
        action=-1;
        tick=jumps=remaining=stage=takeoff=wait=0;
        sent=null;
    }

    private MovementState fail(MovementState state,String reason) {
        if (TRACE) System.out.println("CADENCE stair rejected="+reason+" tick="+tick+" at="+ctx.player().position());
        logDebug("Not doing that stair: " + reason);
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
        double distance=(face.x+0.5-player.getX())*dx+(face.z+0.5-player.getZ())*dz-0.5;
        double side=(src.x+0.5-player.getX())*dz-(src.z+0.5-player.getZ())*dx;
        var v=ctx.playerMotion();
        double speed=v.x*dx+v.z*dz;
        if (Math.abs(side)>(action<0 ? 0.5 : 0.38) || player.getY()<src.y) return fail(state,"drift");
        float yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
        state.setInput(Input.MOVE_FORWARD,true).setInput(Input.SPRINT,true);
        state.setTarget(new MovementState.MovementTarget(new Rotation(yaw,0),false));
        if (action<0) {
            if (++wait>8) return fail(state,"start");
            if (!player.onGround() || keys.settleActive() || !keys.getBlockPlaceHelper().ready()) return state;
            // Carry the last sprint jump onto the runway. Friction puts an
            // unusually fast landing back in the model's range in one tick.
            if (speed>0.34 && distance>run-1) return state;
            if (player.getY()!=src.y
                    || Math.abs(player.getAttributeValue(Attributes.MOVEMENT_SPEED)/(player.isSprinting()?1.3:1)-0.1)>0.0001)
                return fail(state,"approach");
            double lateral=v.x*dz-v.z*dx;
            if (Math.abs(side)>0.3 || Math.abs(lateral)>0.04) {
                if (distance<run-1.2 || !clear(live)) return fail(state,"alignment");
                float turn=run>3*lane.rise() ? StairPlan.turn(side,lateral) : StairPlan.shortTurn(side,lateral);
                state.setTarget(new MovementState.MovementTarget(new Rotation(yaw-turn,0),false));
                if (TRACE) System.out.println("CADENCE stair aligning side="+side+" lateral="+lateral+" turn="+turn);
                return state;
            }
            var executor=bot.getPathingBehavior().getCurrent();
            int next=executor.getPosition()+1;
            var moves=executor.getPath().movements();
            int step=0;
            while (step<4 && next+step<moves.size()) {
                var move=moves.get(next+step);
                if (!(move instanceof MovementTraverse || move instanceof MovementAscend)
                        || !move.getDest().equals(dest.offset(dx*(step+1),move instanceof MovementAscend ? 1 : 0,dz*(step+1)))) break;
                step++;
                if (move instanceof MovementAscend) break;
            }
            if (step>0 && !(moves.get(next+step-1) instanceof MovementAscend)) step=0;
            next+=step;
            var following=next<moves.size() && moves.get(next) instanceof MovementCadenceStair other
                    && other.dx==dx && other.dz==dz ? other : null;
            var plan=new StairPlan();
            int choice=plan.choose(Policy.MODEL.new Session(),lane,distance,speed,
                    following==null ? null : following.lane,following==null ? 0 : following.run,step);
            if (choice<0 && Math.abs(side)<.08 && Math.abs(lateral)<.008 && Recovery.MODEL!=null) {
                choice=plan.recover(Recovery.MODEL.new Session(),lane,distance,speed);
                if (TRACE && choice>=0) System.out.println("CADENCE stair recovery="+choice);
            }
            // it was only ever a good guess at what the simulator would like. ask the simulator
            if (choice<0) {
                choice=plan.search(lane,distance,speed);
                if (TRACE && choice>=0) System.out.println("CADENCE stair search="+choice);
            }
            if (choice<0) return fail(state,"forecast");
            if (lane.needed()>0) {
                var cell=target(choice,lane.next(choice,0));
                if (!inventory.selectRunningBlocks(cell,lane.needed(),true)) return fail(state,"inventory");
                if (inventory.handWaitingOnSwap()) return state;
            }
            action=choice;
            remaining=lane.needed();
            stage=lane.next(action,0);
            if (TRACE) System.out.println("CADENCE stair action="+action+" distance="+distance+" speed="+speed);
        }
        if (sent!=null && ctx.world().getBlockState(getPositionToPlace()).is(sent.getBlock())) {
            stage=lane.next(action,stage+1);
            remaining--;
            sent=null;
        }
        if (!clear(live)) return fail(state,"terrain");
        if (player.onGround() && tick>=StairPlan.launch(action)) {
            if (player.getY()!=src.y+jumps || jumps==1 && stage<1 || jumps>=2 && remaining!=0)
                return fail(state,"landing");
            if (jumps==lane.rise()) {
                if (distance+lane.inset()>0 || distance+lane.inset()<=-1) return fail(state,"exit");
                if (TRACE) System.out.println("CADENCE stair cleared tick="+tick+" speed="+speed);
                return state.setStatus(MovementStatus.SUCCESS);
            }
            if (jumps==1 && lane.rise()==3 && Math.abs(side)<.08 && Math.abs(v.x*dz-v.z*dx)<.008) {
                int adjusted=new StairPlan().adjust(lane,action,distance,speed);
                if (adjusted!=action) {
                    if (TRACE) System.out.println("CADENCE stair touchdown="+action+" -> "+adjusted);
                    action=adjusted;
                    stage=lane.next(action,1);
                }
            }
            takeoff=tick;
            jumps++;
            state.setInput(Input.JUMP,true);
        }
        int strafe=StairPlan.strafe(action,jumps,tick-takeoff);
        if (strafe!=0) state.setInput(strafe>0 ? Input.MOVE_LEFT : Input.MOVE_RIGHT,true);
        if (sent==null && remaining>0 && jumps==(stage==0 ? 1 : 2)) {
            var cell=getPositionToPlace();
            var below=cell.below();
            int age=tick-takeoff;
            if (age>(stage==2 && !lane.rock(StairPlan.pair(action)) ? 7 : 3)) return fail(state,"missed ray");
            // Aim ahead by one physics tick, keeping yaw straight through
            // the jump. Placement still requires a real hit on that exact face.
            double ahead=distance+0.5-(stage==0 ? StairPlan.single(action) : StairPlan.pair(action));
            double height=ctx.playerHead().y-cell.y;
            double pitch=Math.atan2(height+(age==0 ? 0.42 : v.y),
                    Math.max(0.01,ahead-speed-(age==0 ? 0.3274 : 0.02548)));
            state.setPlacementTarget(new Rotation(yaw,(float)Math.toDegrees(pitch)));
            if (age>0 && !player.onGround() && keys.getBlockPlaceHelper().ready() && !keys.settleActive()
                    && ctx.objectMouseOver() instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK
                    && hit.getBlockPos().equals(below) && hit.getDirection()==Direction.UP) {
                if (live.costOfPlacingAt(cell.x,cell.y,cell.z,ctx.world().getBlockState(cell))>=COST_INF
                        || MovementHelper.opensWhenClicked(ctx.world().getBlockState(below),ctx.world(),below)
                        || !MovementHelper.canPlaceAgainst(ctx,below)
                        || !inventory.selectRunningBlocks(cell,remaining,false)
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
