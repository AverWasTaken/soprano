package baritone.pathing.movement.movements;

import adris.altoclef.AltoClef;
import baritone.Baritone;
import baritone.altoclef.AltoClefSettings;
import baritone.api.BaritoneAPI;
import baritone.pathing.movement.MovementHelper;
import baritone.utils.ClutchInputs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** One bounded, client-thread owner of the primary player's input. No goal or idle task required. */
public final class AutoClutch {
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private static AutoClutch owner;
    private static LocalPlayer dismissed;
    private static LocalPlayer retry;
    private static BlockPos missed;
    private static boolean wallTried;
    final Baritone bot;
    private final LocalPlayer player;
    private final ClientLevel world;
    private final int previous;
    private final float yaw, pitch;
    private final ClutchLedge ledge;
    private final ClutchWall wall;
    private final ClutchLanding landing;
    private final ClutchEscape escape;
    private int ticks;
    private int settled;
    boolean brake;
    int strafe;
    private boolean sneak;

    private AutoClutch(Baritone bot, Minecraft mc, ClutchLedge ledge, ClutchLanding landing, ClutchWall wall, ClutchEscape escape) {
        this.bot = bot;
        player = mc.player;
        world = mc.level;
        previous = player.getInventory().getSelectedSlot();
        yaw = player.getYRot();
        pitch = player.getXRot();
        this.ledge = ledge;
        this.wall = wall;
        this.landing = landing;
        this.escape = escape;
    }

    public static boolean active() {
        return owner != null;
    }

    public static boolean owns(Baritone baritone) {
        return owner != null && owner.bot == baritone;
    }

    public static String technique() {
        if (owner == null) return "NONE";
        if (owner.ledge != null) return owner.ledge.technique();
        if (owner.wall != null) return "WALL";
        return owner.landing != null ? owner.landing.technique() : owner.escape.technique();
    }

    public static Input keys() {
        boolean forward = owner != null && owner.brake;
        boolean sneak = owner != null && (owner.sneak || owner.landing != null && owner.landing.sneaking());
        return new Input(forward, false, forward && owner.strafe > 0, forward && owner.strafe < 0, false, sneak, forward);
    }

    private static void clearRetry() {
        retry = null;
        missed = null;
        wallTried = false;
    }

    public static void cancel() {
        if (retry != null) {
            dismissed = retry;
            clearRetry();
        }
        release(false);
    }

    private static void release(boolean allowFallback) {
        AutoClutch old = owner;
        if (old == null) return;
        owner = null;
        var mc = Minecraft.getInstance();
        old.bot.getInputOverrideHandler().clearAllKeys();
        ClutchInputs.release(mc);
        if (old.player == mc.player && old.world == mc.level) {
            if (allowFallback) {
                // A missed ledge click can still leave time for water below. Never repeat that ledge
                // or try the same failed landing twice. Menu/disable always veto the entire fall.
                retry = old.player;
                if (old.landing != null) missed = old.landingFloor;
                if (old.wall != null) wallTried = true;
            } else {
                dismissed = old.player;
            }
            old.player.getInventory().setSelectedSlot(old.previous);
            old.player.setYRot(old.yaw);
            old.player.setXRot(old.pitch);
        }
    }

    public static void tick(Baritone bot, boolean inGame) {
        if (owner == null && dismissed == null && retry == null && !Baritone.settings().autoClutch.value) return;
        if (bot != BaritoneAPI.getProvider().getPrimaryBaritone()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (!inGame || p == null || mc.level == null || (owner != null && (owner.player != p || owner.world != mc.level))) {
            cancel();
            dismissed = null;
            clearRetry();
            return;
        }
        if (retry != null && (p != retry || p.onGround() || p.isInWater() || p.onClimbable() || p.isPassenger())) {
            clearRetry();
        }
        if (p != dismissed || p.onGround() || p.isInWater() || p.onClimbable() || p.isPassenger()) dismissed = null;
        if (dismissed != null) return;
        if (!Baritone.settings().autoClutch.value || bot.bsi == null || mc.gameMode == null
                || mc.gameMode.getPlayerMode() != GameType.SURVIVAL || p.hasInfiniteMaterials()
                || mc.gui.screen() != null || p.containerMenu != p.inventoryMenu || !p.isAlive()
                || p.getAbilities().flying || p.isFallFlying() || p.isPassenger() || p.isSleeping()
                || p.isInLava() || p.isNoGravity() || p.hasEffect(MobEffects.LEVITATION)
                || p.hasEffect(MobEffects.SLOW_FALLING) || AltoClefSettings.getInstance().isInteractionPaused()
                || !bot.getInventoryBehavior().clutchWanted()) {
            cancel();
            return;
        }
        if (owner == null) {
            if (p.onGround() || p.isInWater() || p.onClimbable()) return;
            owner = detect(bot, mc);
            if (owner == null) return;
            if (bot.getPathingBehavior().getCurrent() != null) bot.getPathingBehavior().dropSegmentAndSearch();
            mc.gameMode.stopDestroyBlock();
            if (p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
        }
        boolean keep = false;
        try {
            keep = owner.drive(mc);
            if (TRACE) System.out.println("CADENCE autoClutch " + technique() + " t=" + owner.ticks
                    + " pos=" + p.position() + " vel=" + p.getDeltaMovement() + " brake=" + owner.brake + " keep=" + keep);
        } finally {
            if (!keep && owner != null) {
                release(owner.escape == null && !p.onGround() && !p.isInWater() && !p.onClimbable()
                        && owner.ticks < 64 && !owner.sneak && missed == null);
            }
        }
    }

    private static AutoClutch detect(Baritone bot, Minecraft mc) {
        LocalPlayer p = mc.player;
        var alto = AltoClef.getInstance();
        if (AltoClef.isRunning() && alto.getMLGBucketChain() != null
                && (!alto.getMLGBucketChain().doneMLG() || alto.getMLGBucketChain().isChorusFruiting())) return null;
        var exec = bot.getPathingBehavior().getCurrent();
        if (exec != null && exec.getPosition() < exec.getPath().movements().size()) {
            var move = exec.getPath().movements().get(exec.getPosition());
            if (p.getY() >= move.getDest().y || move instanceof MovementFall fall
                    && fall.ownsFall(p.position(), p.getDeltaMovement())) return null;
        }
        Vec3 v = p.getDeltaMovement();
        // The player needs the jump key to open the elytra after leaving a cliff.
        boolean wings = LivingEntity.canGlideUsing(p.getItemBySlot(EquipmentSlot.CHEST), EquipmentSlot.CHEST);
        boolean early = retry == null && exec == null && v.horizontalDistance() > .06 && v.y >= -.28 && !wings;
        if (!early && v.y > -.25) return null;
        ClutchForecast coast = ClutchForecast.project(p, 0);
        if (coast == null || !coast.dangerous(p, early)) return null;
        if (v.horizontalDistance() > .06) {
            var run = ClutchForecast.project(p, ClutchForecast.BRAKE);
            if (run == null || !run.dangerous(p, early)) return null;
        }
        if (early) {
            var ledge = ClutchLedge.find(bot, p);
            if (ledge != null && !ClutchForecast.turningOntoGround(p, mc.options, ledge.canWait(p))) {
                return new AutoClutch(bot, mc, ledge, null, null, null);
            }
        }
        if (v.y > -.25 || !coast.dangerous(p, false)) return null;
        // Preserve the jump key for an elytra launch, even with pearls in hand.
        // If the player keeps falling, leave time for a last-resort save.
        if (wings && coast.ticks() > 7) return null;
        var landing = missed != null && missed.equals(coast.floor()) ? null : ClutchLanding.find(bot, p, coast);
        if (landing != null) {
            // A route that just lost its floor will otherwise steer back at empty space and
            // replan the fall under a second controller. Planned descents are excluded above.
            if (coast.ticks() > (exec == null ? 7 : 32)) return null;
            AutoClutch next = new AutoClutch(bot, mc, null, landing, null, null);
            next.landingFloor = coast.floor();
            return next;
        }
        if (!wings && !wallTried && p.fallDistance < ClutchWall.FREE_FALL && Baritone.settings().allowPlace.value) {
            var wall = ClutchWall.find(bot, p, coast);
            if (wall != null) {
                // Leave control with the player until the face is reachable.
                // Do not throw a pearl while a safe block catch is approaching.
                if (!wall.ready() || exec == null && retry == null && ClutchForecast.turningOntoGround(p, mc.options, false)) {
                    return null;
                }
                return new AutoClutch(bot, mc, null, null, wall, null);
            }
        }
        if (coast.beyondHorizon()) return null;
        var escape = ClutchEscape.find(mc, coast.floor(), coast.ticks());
        return escape == null ? null : new AutoClutch(bot, mc, null, null, null, escape);
    }

    private BlockPos landingFloor;

    private boolean drive(Minecraft mc) {
        brake = sneak = false;
        strafe = 0;
        if (++ticks > 64) return false;
        if (landing != null) return landing.tick(bot, mc);
        if (player.isInWater() || player.onClimbable()) return false;
        if (ledge != null || wall != null) {
            if (player.onGround()) {
                sneak = true;
                return ++settled < 5 && player.getDeltaMovement().horizontalDistance() > .01;
            }
            return settled == 0 && ticks <= 20 && (wall != null ? wall.tick(this, mc) : ledge.tick(this, mc));
        }
        return (!player.onGround() || escape.waiting()) && escape.tick(mc);
    }

    static int slot(LocalPlayer player, Item item) {
        for (int i = 0; i < 9; i++) if (player.getInventory().getItem(i).is(item)) return i;
        return -1;
    }

    static boolean empty(Baritone b, BlockPos pos) {
        return b.bsi.worldBorder.canPlaceAt(pos.getX(), pos.getZ()) && !AltoClefSettings.getInstance().shouldAvoidPlacingAt(pos)
                && b.getPlayerContext().world().isEmptyBlock(pos);
    }

    static boolean support(Baritone b, BlockPos pos) {
        var level = b.getPlayerContext().world();
        return MovementHelper.canPlaceAgainst(b.bsi, pos) && !MovementHelper.opensWhenClicked(level.getBlockState(pos), level, pos);
    }

    static void look(LocalPlayer p, Vec3 delta) {
        if (delta.horizontalDistance() > .0001) {
            float target = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
            p.setYRot(p.getYRot() + Mth.wrapDegrees(target - p.getYRot()));
        }
        p.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    static BlockHitResult hit(LocalPlayer p, BlockPos pos, Direction face, boolean source) {
        return ray(p, p.getEyePosition(), p.getLookAngle(), pos, face, source);
    }

    static BlockHitResult ray(LocalPlayer p, Vec3 eye, Vec3 direction, BlockPos pos, Direction face, boolean source) {
        var hit = p.level().clip(new ClipContext(eye, eye.add(direction.normalize().scale(p.blockInteractionRange())),
                ClipContext.Block.OUTLINE, source ? ClipContext.Fluid.SOURCE_ONLY : ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)
                && (face == null || hit.getDirection() == face) ? hit : null;
    }

    static void swing(LocalPlayer player) {
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
    }
}
