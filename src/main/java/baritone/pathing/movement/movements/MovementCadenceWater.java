/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.BucketPour;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.altoclef.AltoClefSettings;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.Rotation;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.VecUtils;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementState;
import baritone.pathing.movement.MovementState.MovementTarget;
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.WaterExit;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** Swim up a temporary waterfall beside a dry, three or four block ledge. */
public final class MovementCadenceWater extends Movement {
    private static final BetterBlockPos[] EMPTY = new BetterBlockPos[0];
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");

    private final int dx, dz, run;
    private final BetterBlockPos base, wall, source;
    private WaterAscent ascent = new WaterAscent();
    private int slot = -1;
    private int previousSlot = -1;
    private int exitAction = -1, exitTicks;

    private static final class Policy {
        static final CadenceModel MODEL = load();
        static CadenceModel load() {
            try (var file = Policy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-2-Water.bin")) {
                return CadenceModel.readWaterExit(file);
            } catch (IOException ex) {
                System.err.println("Cadence-2 using full upward stroke: " + ex.getMessage());
                return null;
            }
        }
    }

    public MovementCadenceWater(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(), src, dest, EMPTY);
        dx = Integer.signum(dest.x - src.x);
        dz = Integer.signum(dest.z - src.z);
        run = Math.max(0, Math.abs(dest.x - src.x) + Math.abs(dest.z - src.z) - 1);
        wall = dest.below();
        source = new BetterBlockPos(wall.x - dx, wall.y, wall.z - dz);
        base = new BetterBlockPos(source.x, src.y, source.z);
    }

    // The sprint and the fall run concurrently. Allow a tick to line up
    // the moving ray and two ticks for acceleration on a cold start.
    private static double estimate(int rise, int run) {
        int fall = 5 * (rise - 1);
        double wait = run == 0 ? fall : Math.max(1 + fall, 2 + run * SPRINT_ONE_BLOCK_COST);
        return 12 + wait + 5 * rise;
    }

    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        if (!c.cadenceWater || Math.abs(dx) + Math.abs(dz) != 1 || c.blockReach < 3) return;
        // Match the stack offer's first face. Never look past an obstruction
        // to find a more favourable wall, even with a long interaction range.
        int run = 0;
        while (c.get(x+dx,y+2,z+dz).isAir()) {
            if (++run > 3) return;
            x += dx;
            z += dz;
        }
        int rise = WaterAscentTerrain.rise(c,x,y,z,dx,dz,run);
        if (rise == 0 || Math.hypot(run + 0.5, rise - 2) > c.blockReach) return;
        out.x = x + dx;
        out.y = y + rise;
        out.z = z + dz;
        out.cost = estimate(rise,run);
    }

    @Override
    public double calculateCost(CalculationContext c) {
        // The bucket is now empty and the dry column at the wall is underwater.
        if (ascent.committed()) return estimate(dest.y - src.y,run);
        MutableMoveResult result = new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,result);
        return result.x == dest.x && result.y == dest.y && result.z == dest.z ? result.cost : COST_INF;
    }

    @Override
    protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int i = 0; i < run; i++) {
            BetterBlockPos step = new BetterBlockPos(src.x+i*dx,src.y,src.z+i*dz);
            positions.add(step);
            positions.add(step.above());
        }
        for (int h = 0; h <= dest.y - src.y + 1; h++) positions.add(base.above(h));
        positions.add(dest);
        positions.add(dest.above());
        return positions;
    }

    @Override
    protected boolean controlsSwimming() {
        return true;
    }

    @Override
    protected boolean safeToCancel(MovementState state) {
        return !ascent.committed() || state.getStatus().isComplete();
    }

    @Override
    public void reset() {
        if (ascent.committed()) return;
        super.reset();
        ascent = new WaterAscent();
        previousSlot = slot = -1;
        exitAction = -1;
        exitTicks = 0;
    }

    @Override
    public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus() != MovementStatus.RUNNING) return state;
        state.setTarget(new MovementTarget());
        LocalPlayer player = ctx.player();
        Inventory inv = player.getInventory();
        CalculationContext live = new CalculationContext(baritone);
        boolean allowed = !player.hasInfiniteMaterials() && !player.isInLava() && !player.isPassenger()
                && !player.isUsingItem() && player.containerMenu == player.inventoryMenu
                && !live.isPlaceProtected(source.x,source.y,source.z) && !live.isBreakProtected(source.x,source.y,source.z);
        // #stop clears the process immediately. It cannot authorize a new pour,
        // but the existing pour still belongs to this movement until pickup.
        // A temporary handoff gets a bounded wait with no clicks or slot changes.
        var owner = baritone.getPathingControlManager().mostRecentInControl().orElse(null);
        boolean handFree = (owner == null || owner == baritone.getCustomGoalProcess())
                && !AltoClefBridge.userTaskActive() && !AltoClefSettings.getInstance().isInteractionPaused();
        boolean canClimb = handFree && live.cadenceWaterAllowed && !player.hasEffect(MobEffects.LEVITATION)
                && !((Baritone) baritone).getInputOverrideHandler().sprintLocked()
                && (ascent.committed() ? WaterAscentTerrain.lane(live,base.x,base.y,base.z,dx,dz,dest.y,true)
                        && WaterAscentTerrain.approach(live,base.x,base.y,base.z,dx,dz,run,dest.y,true)
                        : calculateCost(live) < COST_INF);
        // Hunger or combat can take away sprint after the pour. Stop
        // climbing, but reclaim the water if we still control the hand.
        if (!canClimb && ascent.committed()) ascent.abortClimb();
        BetterBlockPos feet = ctx.playerFeet();
        boolean onExit = player.onGround() && (feet.equals(dest) || feet.equals(dest.offset(dx,0,dz)));
        ItemStack bucket = slot < 0 ? ItemStack.EMPTY : inv.getNonEquipmentItems().get(slot);
        boolean still = ctx.world().getBlockState(source).is(Blocks.WATER) && BucketPour.isWaterSource(ctx.world(),source);
        WaterAscent.Phase phase = ascent.tick(allowed && (canClimb || ascent.committed()), bucket.is(Items.WATER_BUCKET),
                bucket.is(Items.BUCKET) && bucket.getCount() == 1, still,
                player.isInWater() && columnFilled(), onExit);
        if (TRACE) System.out.println("CADENCE water phase=" + phase + " allowed=" + allowed + " run=" + run
                + " source=" + still + " slot=" + slot + " at=" + player.position());
        // Aim from the dry approach, then keep closing the distance while
        // waiting for both confirmations and the falling water. A late aim
        // settles into the original stationary pour at the foot of the wall.
        boolean advancing = ascent.advancing() && player.onGround() && onApproach(feet);
        if (advancing) {
            state.setInput(Input.MOVE_FORWARD,true);
            state.setInput(Input.SPRINT,true);
            state.setTarget(new MovementTarget(forward(0),false));
        }
        switch (phase) {
            case AIM -> {
                if ((advancing || player.onGround() && feet.equals(base)) && !player.isInWater()) pour(state,advancing);
            }
            case CLIMB -> swim(state);
            case PICKUP -> fetch(state);
            case RECOVER -> {
                if (!handFree) break;
                // Sink under control. Removing the stream in midair can
                // turn a failed climb into a four-block fall.
                player.setSprinting(false);
                if (player.onGround()) fetch(state);
                else if (player.isInWater()) state.setInput(Input.SNEAK,true);
            }
            case DONE, FAILED -> {
                if (allowed && handFree && previousSlot >= 0 && inv.getSelectedSlot() == slot) inv.setSelectedSlot(previousSlot);
                if (phase == WaterAscent.Phase.DONE) {
                    // Hand the next edge a forward heading, not the look back over the lip.
                    state.setTarget(new MovementTarget(forward(0),false));
                    return state.setStatus(MovementStatus.SUCCESS);
                }
                return state.setStatus(MovementStatus.FAILED);
            }
            default -> { /* Waiting for the click or flow. */ }
        }
        return state;
    }

    private boolean onApproach(BetterBlockPos feet) {
        int ahead = (feet.x-src.x)*dx + (feet.z-src.z)*dz;
        return ahead >= 0 && ahead < run && feet.y == src.y
                && feet.x == src.x + ahead*dx && feet.z == src.z + ahead*dz;
    }

    private boolean columnFilled() {
        for (int h = 0; h < source.y - base.y; h++) {
            BlockState cell = ctx.world().getBlockState(base.above(h));
            if (!cell.is(Blocks.WATER) || cell.getFluidState().isSource()) return false;
        }
        return true;
    }

    private boolean ready() {
        Baritone bot = (Baritone) baritone;
        return !bot.getInputOverrideHandler().settleActive() && !bot.getInventoryBehavior().handWaitingOnSwap()
                && bot.getInputOverrideHandler().getBlockPlaceHelper().ready();
    }

    // Match Item.getPlayerPOVHitResult at the angle vanilla will read during
    // the click. Keep the stricter reach cap and the separate pour face check.
    private BlockHitResult bucketRay(Rotation checked, ClipContext.Fluid fluid) {
        LocalPlayer p = ctx.player();
        Vec3 eye = p.getEyePosition();
        Vec3 look = Entity.calculateViewVector(checked.getPitch(),checked.getYaw());
        double reach = Math.min(p.blockInteractionRange(), ctx.playerController().getBlockReachDistance());
        return ctx.world().clip(new ClipContext(eye, eye.add(look.scale(reach)), ClipContext.Block.OUTLINE, fluid, p));
    }

    private void pour(MovementState state, boolean advancing) {
        Vec3 face = VecUtils.getBlockPosCenter(wall).add(-0.5*dx, 0, -0.5*dz);
        Rotation checked = ctx.playerRotations();
        state.setPlacementTarget(RotationUtils.calcRotationFromVec3d(ctx.playerHead(),face,checked));
        Vec3 motion = ctx.playerMotion();
        if (!ready() || (!advancing && Math.hypot(motion.x,motion.z) > 0.04)) return;
        BlockHitResult hit = bucketRay(checked,ClipContext.Fluid.NONE);
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(wall)
                || !source.equals(BucketPour.waterGoesTo(ctx.world(),wall,hit.getDirection()))
                || !(ctx.objectMouseOver() instanceof BlockHitResult cursor) || cursor.getType() != HitResult.Type.BLOCK
                || !BucketPour.aimedRight(cursor.getBlockPos(),cursor.getDirection(),wall,hit.getDirection())) return;
        Inventory inv = ctx.player().getInventory();
        int bucketSlot = inv.findSlotMatchingItem(new ItemStack(Items.WATER_BUCKET));
        if (!Inventory.isHotbarSlot(bucketSlot)) return;
        slot = bucketSlot;
        previousSlot = inv.getSelectedSlot();
        inv.setSelectedSlot(slot);
        state.setInput(Input.CLICK_RIGHT,true);
        ascent.pourSent();
    }

    private Rotation forward(float pitch) {
        Rotation toward = RotationUtils.calcRotationFromVec3d(ctx.playerHead(),
                VecUtils.getBlockPosCenter(dest).add(dx,0,dz),ctx.playerRotations());
        return new Rotation(toward.getYaw(),pitch);
    }

    private void swim(MovementState state) {
        LocalPlayer p = ctx.player();
        double depth = dest.y-p.getY();
        double pastLip = (p.getX()-base.x-0.5)*dx + (p.getZ()-base.z-0.5)*dz - 0.5;
        boolean sprint = depth > 0 && p.isInWater();
        if (exitAction < 0 && depth <= 1.6 && depth >= 0.8 && p.isSwimming()
                && Math.abs(pastLip + 0.3) < 0.005 && p.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY) == 0
                && !p.hasEffect(MobEffects.DOLPHINS_GRACE) && !p.hasEffect(MobEffects.SLOW_FALLING)
                && Policy.MODEL != null) {
            exitAction = new WaterExit().choose(Policy.MODEL.new Session(),depth,p.getDeltaMovement().y);
            if (TRACE) System.out.println("CADENCE water exitAction="+exitAction+" depth="+depth+" vy="+p.getDeltaMovement().y);
        }
        // A correction or a missed exit gets the original full upward stroke.
        int action = exitAction > 0 && exitTicks++ < 7 && p.getDeltaMovement().y > 0 ? exitAction : 0;
        state.setTarget(new MovementTarget(forward(WaterExit.pitch(action,depth)),false));
        state.setInput(Input.SPRINT,sprint);
        p.setSprinting(sprint);
        state.setInput(Input.JUMP,WaterExit.jump(action,depth));
        // Stop pushing once the body will land over the ledge. Walking too
        // far makes the top block screen the water from the bucket ray.
        state.setInput(Input.MOVE_FORWARD,WaterExit.forward(depth,pastLip));
    }

    private void fetch(MovementState state) {
        Vec3 water = VecUtils.getBlockPosCenter(source).add(0,0.2,0);
        Rotation checked = ctx.playerRotations();
        state.setPlacementTarget(RotationUtils.calcRotationFromVec3d(ctx.playerHead(),water,checked));
        if (!ready()) return;
        BlockHitResult hit = bucketRay(checked,ClipContext.Fluid.SOURCE_ONLY);
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(source)) return;
        ctx.player().getInventory().setSelectedSlot(slot);
        // As in BoatTrip, use the main hand directly. BlockPlaceHelper drops
        // clicks that miss solid blocks, including a bucket aimed over a cliff.
        ((Baritone) baritone).getLookBehavior().withClickRotation(checked,
                () -> ctx.playerController().processRightClick(ctx.player(),ctx.world(),InteractionHand.MAIN_HAND));
        ascent.pickupSent();
    }
}
