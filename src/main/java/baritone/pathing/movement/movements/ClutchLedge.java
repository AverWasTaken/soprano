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
    // Leave the ordinary jump limit in place unless we took over a higher arc.
    private double ceiling;
    private boolean needsStep;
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
        Landing atLip = braking(x, y, vx, vy);
        // A slab or path raises the launch above the supporting block.
        // Follow that predicted jump, but hand off after a fresh upward hit.
        ceiling = Math.max(1.6, atLip.apex + .02);
        int needed = Math.max(0, (int) Math.ceil(atLip.overhang));
        if (needed == 0) {
            // A slab can block the return even when we'd coast back over the
            // full block. Check whether braking reaches its higher surface.
            double height = coverHeight(p);
            if (height > 0 && (y < height || braking(x, y - height, vx, vy).overhang >= 0)) {
                needsStep = true;
                needed = 1;
            }
        }
        if (atLip.ticks >= 18 || needed > available(p) || (needed > 0 && (atLip.ticks < 1 + (needed - 1) * delay()
                || !AutoClutch.support(b, lip)))) return false;
        for (int i = 1; i <= needed; ++i) {
            if (!AutoClutch.empty(b, lip.relative(out, i))) return false;
        }
        return true;
    }

    private double coverHeight(LocalPlayer p) {
        BlockPos above = lip.above();
        var shape = p.level().getBlockState(above).getCollisionShape(p.level(), above);
        if (shape.isEmpty() || shape.toAabbs().size() != 1) return 0;
        AABB box = shape.bounds();
        return box.minX == 0 && box.minZ == 0 && box.minY == 0 && box.maxX == 1 && box.maxZ == 1
                && box.maxY < 1 ? box.maxY : 0;
    }

    record Landing(int ticks, double apex, double overhang) {}

    static Landing braking(double x, double y, double vx, double vy) {
        int ticks = 0;
        double apex = y;
        while (y + vy > 0 && ticks < 18) {
            y += vy;
            apex = Math.max(apex, y);
            vy = (vy - .08) * .98;
            x += vx - ClutchForecast.BRAKE;
            vx = (vx - ClutchForecast.BRAKE) * .91;
            ++ticks;
        }
        return new Landing(ticks, apex, x + Math.max(0, vx - ClutchForecast.BRAKE) * (1 + .91 / .454) - .30);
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

    boolean canWait(LocalPlayer p) {
        // Assume the player continues forward for another tick. A one-block
        // rescue can become a two-block one before we leave the start cell.
        Vec3 local = p.position().subtract(origin), v = p.getDeltaMovement();
        double speed = v.dot(axis) + ClutchForecast.BRAKE;
        double x = local.dot(axis) + speed, y = local.y + v.y;
        double vy = (v.y - .08) * .98;
        if (x < .01 || x > .85 || y < .01 || y > 1.45 || vy < -.28) return false;
        Landing next = braking(x, y, speed * .91, vy);
        int blocks = Math.max(needsStep ? 1 : 0, (int) Math.ceil(next.overhang));
        return next.ticks < 18 && blocks <= available(p)
                && (blocks == 0 || next.ticks >= 1 + (blocks - 1) * delay());
    }

    boolean tick(AutoClutch owner, Minecraft mc) {
        LocalPlayer p = mc.player;
        Vec3 v = p.getDeltaMovement();
        Vec3 local = p.position().subtract(origin);
        if (local.y < 0 || local.y > ceiling || local.dot(axis) > 2.3) return false;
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
        if (needsStep && built == 0 && canClick) action = 2;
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
