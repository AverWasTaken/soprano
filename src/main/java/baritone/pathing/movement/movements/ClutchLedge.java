package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.altoclef.AltoClefSettings;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.neural.CatchPolicy;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;

/** Project onto a solid lip, then use the learned longitudinal policy and steer to its chosen column. */
final class ClutchLedge {
    private static final CatchPolicy POLICY = policy();
    final BlockPos lip;
    private final Direction out;
    private final Vec3 axis;
    private final Vec3 lateral;
    private final Vec3 origin;
    private final int slot;
    private int built;
    private int cooldown;
    private boolean aimed;

    private static CatchPolicy policy() {
        try {
            return CatchPolicy.bundled();
        } catch (IOException e) {
            System.err.println("AutoClutch ledge catch unavailable: " + e.getMessage());
            return null;
        }
    }

    private ClutchLedge(BlockPos lip, Direction out, int slot) {
        this.lip = lip;
        this.out = out;
        this.slot = slot;
        axis = out.getUnitVec3();
        lateral = new Vec3(axis.z, 0, -axis.x);
        origin = Vec3.atCenterOf(lip).add(axis.scale(.5)).add(0, .5, 0);
    }

    static ClutchLedge find(Baritone baritone, LocalPlayer p) {
        Vec3 v = p.getDeltaMovement();
        if (POLICY == null || v.horizontalDistance() < .06 || v.horizontalDistance() > .65
                || v.y < -.28 || v.y > .43
                || p.getFoodData().getFoodLevel() <= 6) return null;
        Direction x = v.x > 0 ? Direction.EAST : Direction.WEST;
        Direction z = v.z > 0 ? Direction.SOUTH : Direction.NORTH;
        boolean alongX = Math.abs(v.x) > Math.abs(v.z);
        var plan = find(baritone, p, alongX ? x : z);
        if (plan == null && Math.min(Math.abs(v.x), Math.abs(v.z)) > .05) {
            plan = find(baritone, p, alongX ? z : x);
        }
        return plan;
    }

    private static ClutchLedge find(Baritone baritone, LocalPlayer p, Direction out) {
        BlockPos rear = p.blockPosition().relative(out.getOpposite());
        for (int down = 1; down <= 2; down++) {
            BlockPos lip = rear.below(down);
            var wall = p.level().getBlockState(lip);
            if (!wall.isCollisionShapeFullBlock(p.level(), lip) || MovementHelper.avoidWalkingInto(wall)
                    || !p.level().isEmptyBlock(lip.relative(out))) continue;
            int slot = slot(p, lip);
            // A diagonal hit can carry us several columns along the wall. Project lateral drag
            // through touchdown and the following slide before choosing the supporting face.
            Vec3 side = out.getCounterClockWise().getUnitVec3();
            double time = drift(p.getY() - lip.getY() - 1, p.getDeltaMovement().y);
            double along = p.position().subtract(Vec3.atCenterOf(lip)).dot(side) + time * p.getDeltaMovement().dot(side);
            int near = (int) Math.floor(along + .5);
            if (Math.abs(near) > 3) return null;
            BlockPos column = lip.relative(out.getCounterClockWise(), near);
            if (!AutoClutch.support(baritone, column) || MovementHelper.avoidWalkingInto(p.level().getBlockState(column))) continue;
            var catchPlan = new ClutchLedge(column, out, slot);
            if (catchPlan.viable(baritone, p)) return catchPlan;
        }
        return null;
    }

    static int slot(LocalPlayer p, BlockPos anchor) {
        if (!Baritone.settings().allowPlace.value) return -1;
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            var stack = p.getInventory().getItem(i);
            if (usable(p, stack, anchor) && (slot < 0 || stack.getCount() > p.getInventory().getItem(slot).getCount())) slot = i;
        }
        return slot;
    }

    private static boolean usable(LocalPlayer p, ItemStack stack, BlockPos at) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)
                || !Baritone.settings().acceptableThrowawayItems.value.contains(item)
                || AltoClefSettings.getInstance().isItemProtected(item) || item.getBlock() instanceof FallingBlock) return false;
        var block = item.getBlock().defaultBlockState();
        return block.isCollisionShapeFullBlock(p.level(), at) && !MovementHelper.avoidWalkingInto(block);
    }

    private boolean viable(Baritone b, LocalPlayer p) {
        Vec3 local = p.position().subtract(origin);
        double x = local.dot(axis), y = local.y, vx = p.getDeltaMovement().dot(axis), vy = p.getDeltaMovement().y;
        if (x < .01 || x > .85 || y < .01 || y > 1.45) return false;
        int n = 0;
        while (y + vy > 0 && n < 18) {
            y += vy;
            vy = (vy - .08) * .98;
            x += vx - ClutchForecast.BRAKE;
            vx = (vx - ClutchForecast.BRAKE) * .91;
            ++n;
        }
        int needed = Math.max(0, (int) Math.ceil(x + Math.max(0, vx - ClutchForecast.BRAKE) * (1 + .91 / .454) - .30));
        if (n >= 18 || needed > available(p) || (needed > 0 && (n < 1 + (needed - 1) * delay()
                || !AutoClutch.support(b, lip)))) return false;
        for (int i = 1; i <= needed; ++i) {
            if (!AutoClutch.empty(b, lip.relative(out, i))) return false;
        }
        return true;
    }

    static double drift(double y, double vy) {
        double scale = 1, distance = 0;
        for (int n = 0; n < 18 && y + vy > 0; ++n) {
            distance += scale;
            scale *= .91;
            y += vy;
            vy = (vy - .08) * .98;
        }
        return distance + scale * (1 + .91 / .454);
    }

    private int available(LocalPlayer p) {
        if (slot < 0 || !Baritone.settings().allowPlace.value) return 0;
        var stack = p.getInventory().getItem(slot);
        return usable(p, stack, lip) ? Math.min(stack.getCount(), 2 - built) : 0;
    }

    private static int delay() {
        return Math.max(4, Baritone.settings().rightClickSpeed.value);
    }

    String technique() {
        return aimed || built > 0 ? "BLOCK" : "BRAKE";
    }

    boolean tick(AutoClutch owner, Minecraft mc) {
        LocalPlayer p = mc.player;
        Vec3 v = p.getDeltaMovement();
        Vec3 local = p.position().subtract(origin);
        if (local.y < 0 || local.y > 1.6 || local.dot(axis) > 2.3) return false;
        BlockPos base = lip.relative(out, built);
        if (aimed) {
            aimed = false;
            var hit = AutoClutch.hit(p, base, out, false);
            BlockPos next = base.relative(out);
            if (hit == null || !AutoClutch.empty(owner.bot, next) || !AutoClutch.support(owner.bot, base)
                    || p.getBoundingBox().intersects(new AABB(next)) || available(p) == 0) return false;
            p.getInventory().setSelectedSlot(slot);
            if (!mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit).consumesAction()) return false;
            AutoClutch.swing(p);
            ++built;
            base = next;
            cooldown = delay();
        }
        if (cooldown > 0) --cooldown;
        int available = available(p);
        double side = local.dot(lateral), slide = v.dot(lateral);
        Vec3 face = Vec3.atCenterOf(base).add(axis.scale(.5))
                .add(lateral.scale(Math.clamp(side + slide, -.36, .36)));
        Vec3 eye = p.getEyePosition().add(v);
        // The mouse must aim at the face. Diagonal input keeps the braking direction close
        // to perpendicular even when the useful face is to one side of the player.
        double bearing = Math.atan2(face.subtract(eye).dot(lateral), eye.subtract(face).dot(axis));
        int strafe = Math.clamp((int) Math.round(bearing / (Math.PI / 4)), -1, 1);
        double steer = bearing - strafe * (Math.PI / 4);
        eye = eye.add(axis.scale(-Math.cos(steer) * ClutchForecast.BRAKE))
                .add(lateral.scale(Math.sin(steer) * ClutchForecast.BRAKE));
        boolean canClick = cooldown == 0 && available > 0 && local.y + v.y > 0
                && AutoClutch.empty(owner.bot, base.relative(out)) && AutoClutch.support(owner.bot, base)
                && AutoClutch.ray(p, eye, face.subtract(eye), base, out, false) != null;
        int action = POLICY.act(local.dot(axis), local.y, v.dot(axis), v.y, built, available, cooldown, canClick, delay());
        owner.brake = action != 0;
        if (owner.brake) {
            aimed = action == 2 && canClick;
            owner.strafe = aimed ? strafe : 0;
            double off = side + slide * drift(local.y, v.y);
            double correction = Math.abs(off) < .16 ? 0 : Math.clamp(-off * .6, -.36, .36);
            AutoClutch.look(p, aimed ? face.subtract(eye) : axis.scale(-1).add(lateral.scale(correction)));
            p.setSprinting(true);
        }
        return true;
    }
}
