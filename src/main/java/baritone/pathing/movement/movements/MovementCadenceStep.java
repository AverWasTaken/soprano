/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.altoclef.AltoClefSettings;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.MovementState;
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.StepPlan;
import baritone.utils.ExperimentalMovement;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** A single running placement followed by a second jump. Both ends of the edge
 * exist in the unmodified world, so subsequent search nodes never need a phantom floor. */
public final class MovementCadenceStep extends Movement {
    private static final BetterBlockPos[] EMPTY = new BetterBlockPos[0];
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private static final int LENGTH = 4;
    private final int dx, dz;
    private final BetterBlockPos floorStep;
    private int action = -1, tick, wait;
    private BlockItem selected;
    private boolean clicked, second;

    public MovementCadenceStep(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(),src,dest,EMPTY,new BetterBlockPos(dest.x-Integer.signum(dest.x-src.x),
                src.y,dest.z-Integer.signum(dest.z-src.z)));
        dx = Integer.signum(dest.x-src.x);
        dz = Integer.signum(dest.z-src.z);
        floorStep = new BetterBlockPos(positionToPlace.x-dx, src.y, positionToPlace.z-dz);
    }

    @Override public BetterBlockPos getPositionToPlace() {
        return action >= 0 && StepPlan.offset(action) == 2 ? floorStep : positionToPlace;
    }

    private static final class Policy {
        static final CadenceModel MODEL = load();
        static CadenceModel load() {
            try (var file = Policy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-2-Step.bin")) {
                return CadenceModel.readStep(file);
            } catch (IOException ex) {
                System.err.println("Cadence-2 step unavailable: " + ex.getMessage());
                return null;
            }
        }
    }

    static boolean solid(CalculationContext c, int x, int y, int z) {
        BlockState s = c.get(x,y,z);
        return !s.isAir() && s.getFluidState().isEmpty() && !s.is(Blocks.MAGMA_BLOCK) && !s.is(Blocks.SLIME_BLOCK)
                && !MovementHelper.avoidWalkingInto(s) && !Baritone.settings().blocksToAvoid.value.contains(s.getBlock())
                && s.getBlock().getFriction() == 0.6f && s.getBlock().getSpeedFactor() == 1 && s.getBlock().getJumpFactor() == 1
                && MovementHelper.canWalkOn(c,x,y,z,s) && s.isCollisionShapeFullBlock(c.bsi.access,new BlockPos(x,y,z));
    }

    // A failed click must leave an ordinary landing under the entire approach.
    private static boolean lane(CalculationContext c, int x, int y, int z, int dx, int dz, int placedOffset) {
        for (int i=0; i<=LENGTH+2; i++) {
            int a=x+i*dx, b=z+i*dz;
            int floor = i>=LENGTH ? y+1 : i==LENGTH-placedOffset ? y : y-1;
            if (!c.worldBorder.entirelyContains(a,b) || !c.bsi.worldContainsLoadedChunk(a,b)
                    || !solid(c,a,floor,b)) return false;
            int ceiling = y + (i<LENGTH-1 ? 3 : 4);
            for (int h=floor+1; h<=ceiling; h++) {
                if (!c.get(a,h,b).isAir() || c.altoAvoidsWalkThrough(a,h,b)) return false;
            }
        }
        return true;
    }

    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        if (!c.cadenceStep || Math.abs(dx)+Math.abs(dz)!=1 || c.blockReach < 4.45 || y+4 > c.maxY) return;
        int a=x+LENGTH*dx, b=z+LENGTH*dz;
        if (c.get(a,y+1,b).isAir() || !c.get(a-dx,y,b-dz).isAir()
                || c.failedMoves.penalty(x,y,z,a,y+2,b)>0
                || !MovementHelper.canPlaceAgainst(c,a,y,b) || !solid(c,a,y,b)
                || !lane(c,x,y,z,dx,dz,0) || Policy.MODEL == null) return;
        double place = c.costOfPlacingAt(a-dx,y,b-dz,c.get(a-dx,y,b-dz));
        if (place >= COST_INF) return;
        out.x=a;
        out.y=y+2;
        out.z=b;
        // Keep the full conservation penalty on the last few expendable blocks.
        double scarcity = Math.min(1, 4.0/Math.max(1,c.cadenceSpareBlocks()));
        out.cost = c.biasJump(19 + 2*c.jumpPenalty) + place*scarcity;
    }

    @Override public double calculateCost(CalculationContext c) {
        if (action >= 0) return 19 + StepPlan.launch(action);
        MutableMoveResult out = new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,out);
        return out.x==dest.x && out.y==dest.y && out.z==dest.z ? out.cost : COST_INF;
    }

    @Override protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int i=0; i<=LENGTH+1; i++) {
            for (int h=0; h<=2; h++) positions.add(new BetterBlockPos(src.x+i*dx,src.y+h,src.z+i*dz));
        }
        return positions;
    }

    @Override protected boolean safeToCancel(MovementState state) {
        return action < 0 || state.getStatus().isComplete();
    }

    @Override public void reset() {
        super.reset();
        action = -1;
        selected = null;
        tick = wait = 0;
        clicked = second = false;
    }

    private MovementState fail(MovementState state, String reason) {
        if (TRACE) System.out.println("CADENCE step rejected="+reason+" tick="+tick+" at="+ctx.player().position());
        return state.setStatus(MovementStatus.UNREACHABLE);
    }

    static boolean veto(Baritone bot) {
        var ctx = bot.getPlayerContext();
        var player = ctx.player();
        var alto = AltoClefSettings.getInstance();
        return !ExperimentalMovement.interactionGoal(bot) || !ExperimentalMovement.allowParkour()
                || !ExperimentalMovement.allowParkourAscend() || !ExperimentalMovement.allowParkourPlace()
                || !ExperimentalMovement.jumpMoveAllowed(ExperimentalMovement.inNether(ctx.world()),false,true,
                    alto.jumpsOffUntilTick(),ctx.world().getGameTime())
                || !Baritone.settings().allowSprint.value || player.getFoodData().getFoodLevel() <= 6 || player.getHealth()<=6
                || player.isPassenger() || player.isInWater() || player.isInLava() || player.isOnFire()
                || player.isUsingItem() || player.containerMenu != player.inventoryMenu || player.hasInfiniteMaterials()
                || bot.getInputOverrideHandler().sprintLocked() || alto.isInteractionPaused() || player.hasEffect(MobEffects.LEVITATION);
    }

    @Override public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus() != MovementStatus.RUNNING) return state;
        var player = ctx.player();
        var bot = (Baritone) baritone;
        var keys = bot.getInputOverrideHandler();
        var inventory = bot.getInventoryBehavior();
        if (tick > 32 || veto(bot)) return fail(state,"veto");
        CalculationContext live = bot.getPathingBehavior().secretInternalGetCalculationContext();
        BetterBlockPos target = getPositionToPlace();
        BlockState step = ctx.world().getBlockState(target);
        boolean placed = !step.isAir();
        if (placed && (!clicked || !step.is(selected.getBlock()))) return fail(state,"occupied");
        if (action >= 0 && !lane(live,src.x,src.y,src.z,dx,dz,placed ? StepPlan.offset(action) : 0))
            return fail(state,"terrain");
        double distance = (dest.x+0.5-player.getX())*dx+(dest.z+0.5-player.getZ())*dz-0.5;
        double side = (dest.x+0.5-player.getX())*dz-(dest.z+0.5-player.getZ())*dx;
        Vec3 velocity = ctx.playerMotion();
        if (Math.abs(side)>0.32 || player.getY()<src.y) return fail(state,"drift");
        if (action < 0) {
            if (++wait>8) return fail(state,"start");
            if (!player.onGround() || keys.settleActive() || !keys.getBlockPlaceHelper().ready()) return state;
            double speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED) / (player.isSprinting() ? 1.3 : 1);
            if (Math.abs(speed-0.1)>0.0001 || player.hasEffect(MobEffects.JUMP_BOOST)
                    || player.hasEffect(MobEffects.SLOW_FALLING) || player.getY()!=src.y
                    || Math.abs(velocity.x*dz-velocity.z*dx)>0.06) return fail(state,"approach");
            boolean allowFloor = live.costOfPlacingAt(floorStep.x,src.y,floorStep.z,ctx.world().getBlockState(floorStep)) < COST_INF
                    && MovementHelper.canPlaceAgainst(ctx,floorStep.below())
                    && !MovementHelper.opensWhenClicked(ctx.world().getBlockState(floorStep.below()),ctx.world(),floorStep.below());
            int choice = new StepPlan().choose(Policy.MODEL.new Session(),distance,velocity.x*dx+velocity.z*dz,allowFloor);
            if (choice < 0) return fail(state,"forecast");
            target = StepPlan.offset(choice) == 2 ? floorStep : positionToPlace;
            if (!inventory.selectThrowawayForLocation(true,target.x,src.y,target.z,true))
                return fail(state,"inventory");
            if (inventory.handWaitingOnSwap()) return state;
            if (!(player.getMainHandItem().getItem() instanceof BlockItem item)
                    || !item.getBlock().defaultBlockState().isCollisionShapeFullBlock(ctx.world(),target))
                return fail(state,"item");
            selected = item;
            action = choice;
            if (TRACE) System.out.println("CADENCE step action="+action+" distance="+distance+" velocity="+velocity);
        }
        if (tick > StepPlan.launch(action) && player.onGround()) {
            if (second && player.getY()==dest.y && distance<=0)
                return state.setStatus(MovementStatus.SUCCESS);
            if (second || !placed || player.getY()!=src.y+1) return fail(state,"landing");
            second = true;
            state.setInput(Input.JUMP,true);
        }
        if (!clicked) {
            boolean floor = StepPlan.offset(action) == 2;
            BetterBlockPos anchor = floor ? target.below() : dest.below(2);
            Vec3 face = floor ? new Vec3(target.x+0.5,src.y,target.z+0.5)
                    : new Vec3(anchor.x+0.5-dx*0.5,src.y+0.22,anchor.z+0.5-dz*0.5);
            // The first airborne crosshair is from the next eye position.
            // Predict that one tick only. The actual ray still decides the click.
            Vec3 eye = ctx.playerHead();
            if (floor && tick==StepPlan.launch(action))
                eye = eye.add(velocity.x+dx*0.327,0.42,velocity.z+dz*0.327);
            state.setTarget(new MovementState.MovementTarget(
                    RotationUtils.calcRotationFromVec3d(eye,face,ctx.playerRotations()),true));
            if (!player.onGround() && tick <= StepPlan.launch(action)+3 && ctx.objectMouseOver() instanceof BlockHitResult hit
                    && hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(anchor)
                    && hit.getBlockPos().relative(hit.getDirection()).equals(target)) {
                if (live.costOfPlacingAt(target.x,src.y,target.z,ctx.world().getBlockState(target)) >= COST_INF
                        || MovementHelper.opensWhenClicked(ctx.world().getBlockState(anchor),ctx.world(),anchor)
                        || !MovementHelper.canPlaceAgainst(ctx,anchor)
                        || !inventory.selectThrowawayForLocation(true,target.x,src.y,target.z,true)
                        || !player.getMainHandItem().is(selected) || keys.settleActive()
                        || inventory.handWaitingOnSwap() || !keys.getBlockPlaceHelper().ready()) return fail(state,"click");
                state.setInput(Input.CLICK_RIGHT,true);
                clicked = true;
                if (TRACE) System.out.println("CADENCE step click tick="+tick+" target="+target);
            }
        } else {
            MovementHelper.moveTowards(ctx,state,dest.offset(dx,0,dz));
        }
        if (tick==StepPlan.launch(action)) state.setInput(Input.JUMP,true);
        boolean forward = !StepPlan.coast(action,tick++);
        return state.setInput(Input.MOVE_FORWARD,forward).setInput(Input.SPRINT,forward);
    }
}
