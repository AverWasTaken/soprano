package baritone.pathing.movement.movements;

import baritone.pathing.movement.MovementHelper;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.List;

/** A short vanilla air trajectory. An unknown or already cushioned landing never authorizes an item. */
// floor is the block that stops us, contact is where our feet are when it does (so a slab is half a block up), and path is
// the feet at every tick start from right now until then
record ClutchForecast(BlockPos floor, int ticks, double fall, Vec3 contact, List<Vec3> path) {
    static final double BRAKE = .02548;
    private static final int HORIZON = 64;

    static boolean dangerous(double fall, float health, boolean lip) {
        int damage = (int) Math.floor(fall + 1e-6) - 3;
        return damage > 0 && (damage >= (lip ? 2 : 5) || health - damage <= 6);
    }

    boolean dangerous(LocalPlayer p, boolean lip) {
        return floor == null || dangerous(fall, p.getHealth() + p.getAbsorptionAmount(), lip);
    }

    static ClutchForecast project(LocalPlayer p, double thrust) {
        Vec3 velocity = p.getDeltaMovement();
        return project(p, new Vec3(velocity.x, 0, velocity.z).normalize().scale(thrust), false);
    }

    boolean beyondHorizon() {
        return floor == null && ticks == HORIZON;
    }

    // A player cutting across a gap may already be turning onto a side platform.
    // Only defer the early block catch for this tick. A hit or loss of the
    // landing leaves the normal escape options available immediately.
    static boolean turningOntoGround(LocalPlayer p, Options keys, boolean canWait) {
        if (p.hurtTime > 0 || p.fallDistance >= 4) return false;
        int forward = (keys.keyUp.isDown() ? 1 : 0) - (keys.keyDown.isDown() ? 1 : 0);
        int left = (keys.keyLeft.isDown() ? 1 : 0) - (keys.keyRight.isDown() ? 1 : 0);
        if (forward == 0 && left == 0) return false;
        double yaw = Math.toRadians(p.getYRot()) - Math.atan2(left, forward);
        double thrust = p.isSprinting() ? BRAKE : .0196;
        // At the last chance to place, don't assume a player running straight
        // will suddenly steer sideways. Still respect a turn already underway.
        Vec3 v = p.getDeltaMovement();
        double across = Math.cos(yaw) * v.x + Math.sin(yaw) * v.z;
        int bearings = canWait || Math.abs(across) > .02 ? 9 : 1;
        for (int i = 0; i < bearings; ++i) {
            double angle = yaw + ((i + 1) / 2) * (i % 2 == 0 ? 1 : -1) * Math.PI / 8;
            var direction = new Vec3(-Math.sin(angle) * thrust, 0, Math.cos(angle) * thrust);
            var turn = project(p, direction, true);
            if (turn == null || turn.floor == null || turn.dangerous(p, true)) continue;
            // The last stride can cross a cell boundary on a larger platform.
            BlockPos end = BlockPos.containing(turn.contact.add(0, -.01, 0));
            if (end.getY() != turn.floor.getY() || !p.level().hasChunkAt(end)) continue;
            var state = p.level().getBlockState(end);
            if (!MovementHelper.avoidWalkingInto(state) && state.isCollisionShapeFullBlock(p.level(), end)
                    && !MovementHelper.avoidWalkingInto(p.level().getBlockState(turn.floor))) return true;
        }
        return false;
    }

    private static ClutchForecast project(LocalPlayer p, Vec3 acceleration, boolean turn) {
        Vec3 velocity = p.getDeltaMovement();
        AABB box = p.getBoundingBox();
        double fall = p.fallDistance;
        var world = p.level();
        List<Vec3> path = new ArrayList<>();
        path.add(box.getBottomCenter());
        for (int t = 1; t <= (turn ? 22 : HORIZON); t++) {
            Vec3 v = velocity.add(acceleration);
            Vec3 step = Entity.collideBoundingBox(p, v, box, world, List.of());
            AABB next = box.move(step);
            Vec3 from = box.getBottomCenter(), feet = next.getBottomCenter();
            if (!world.hasChunkAt(BlockPos.containing(feet))) return null;
            path.add(feet);
            // Include skipped cells at high speed. A portal, ladder or water can break a fall before impact.
            // the epsilon is so that a floor we're standing on by a rounding error doesn't count as fallen into
            for (int y = Mth.floor(box.minY); y >= Mth.floor(next.minY + 1e-6); --y) {
                var state = world.getBlockState(BlockPos.containing(feet.x, y, feet.z));
                if (state.is(Blocks.END_PORTAL) || state.is(BlockTags.FALL_DAMAGE_RESETTING)
                        || state.is(Blocks.POWDER_SNOW)) return null;
                if (state.getFluidState().is(FluidTags.LAVA)) return new ClutchForecast(null, t, fall, feet, path);
                // any corner of us getting wet is enough
                for (int x = Mth.floor(next.minX); x <= Mth.floor(next.maxX); ++x) {
                    for (int z = Mth.floor(next.minZ); z <= Mth.floor(next.maxZ); ++z) {
                        var pos = new BlockPos(x, y, z);
                        var fluid = world.getFluidState(pos);
                        if (fluid.is(FluidTags.WATER) && p.collidedWithFluid(fluid, pos, from, feet)) return null;
                    }
                }
            }
            fall = step.y > 0 ? 0 : fall - step.y;
            if (turn && fall >= 5) return null;
            if (step.y > v.y && v.y < 0) {
                // down goes first, the stride after. so it's the footprint from before the stride that got caught
                BlockPos floor = supporting(p, world, box.move(0, step.y, 0));
                if (floor == null) return null;
                var state = world.getBlockState(floor);
                if (state.is(Blocks.SLIME_BLOCK) || state.is(Blocks.HAY_BLOCK) || state.is(Blocks.HONEY_BLOCK)) return null;
                return new ClutchForecast(floor, t, fall, feet, path);
            }
            if (next.minY < world.getMinY()) return new ClutchForecast(null, t, fall, feet, path);
            velocity = new Vec3(step.x == v.x ? v.x * .91 : 0,
                    ((step.y == v.y ? v.y : 0) - p.getGravity()) * .98, step.z == v.z ? v.z * .91 : 0);
            box = next;
        }
        // A loaded, empty shaft can be deeper than the projected fall. The
        // ledge and wall are still real, but no impact time is known for an item.
        return turn ? null : new ClutchForecast(null, HORIZON, fall, box.getBottomCenter(), path);
    }

    // the block under this box that's holding it up, the one closest to our middle if there are a few. same pick vanilla
    // makes. shapes instead of full cubes, and one lower as well, because a fence post is 1.5 tall
    private static BlockPos supporting(LocalPlayer p, Level world, AABB box) {
        AABB sole = new AABB(box.minX + 1e-6, box.minY - 1e-4, box.minZ + 1e-6, box.maxX - 1e-6, box.minY + 1e-4, box.maxZ - 1e-6);
        Vec3 middle = box.getBottomCenter();
        BlockPos best = null;
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(sole.minX), Mth.floor(sole.minY) - 1, Mth.floor(sole.minZ),
                Mth.floor(sole.maxX), Mth.floor(sole.minY), Mth.floor(sole.maxZ))) {
            if (best != null && best.distToCenterSqr(middle) <= pos.distToCenterSqr(middle)) continue;
            for (AABB part : world.getBlockState(pos).getCollisionShape(world, pos, CollisionContext.of(p)).toAabbs()) {
                if (part.move(pos).intersects(sole)) {
                    best = pos.immutable();
                    break;
                }
            }
        }
        return best;
    }
}
