package adris.altoclef.util.helpers;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;

// putting ourselves out with a water bucket. pure, the chain hands in the world and what it can reach
public final class DunkRules {

    // a click on `face` of `hit` puts the water in `lands`
    public record Face(BlockPos hit, Direction face, BlockPos lands) {
    }

    // Knockback can move the player across a block boundary between aiming and the server's bucket ray.
    // Remember which nearby cells could gain water so we never take the portal's existing water instead.
    public record Pour(Face aim, List<BlockPos> dry, int tick, int settleTicks) {
        public static Pour start(BlockGetter world, Face aim, int tick, int pingMs) {
            List<BlockPos> dry = new ArrayList<>();
            BlockPos at = aim.lands();
            for (BlockPos p : BlockPos.betweenClosed(at.offset(-1, -1, -1), at.offset(1, 1, 1))) {
                if (world.getFluidState(p).isEmpty()) dry.add(p.immutable());
            }
            return new Pour(aim, dry, tick, BucketPour.settleTicks(pingMs));
        }

        public boolean waiting(int now) {
            return GameClock.since(tick, now) < settleTicks;
        }

        public Face locate(BlockGetter world) {
            if (source(world, aim.lands())) return aim;
            BlockPos found = null;
            for (BlockPos p : dry) {
                if (!source(world, p)) continue;
                if (found != null) return null;
                found = p;
            }
            return found == null ? null : new Face(found.below(), Direction.UP, found);
        }

        private static boolean source(BlockGetter world, BlockPos p) {
            return world.getBlockState(p).is(Blocks.WATER) && BucketPour.isWaterSource(world, p);
        }
    }

    // a look that never lands must not hold the wheel for the whole burn. about half a second is plenty for the camera
    public static final int MAX_AIM_TICKS = 10;
    // walking to a pond is for ponds we can see from here. past this the burn runs out faster than the walk does
    public static final double FAR_WATER_BLOCKS = 8;

    private DunkRules() {
    }

    public static boolean dryBank(BlockGetter world, BlockPos feet) {
        BlockPos below = feet.below();
        return world.getFluidState(feet).isEmpty() && world.getFluidState(below).isEmpty()
                && world.getBlockState(below).isFaceSturdy(world, below, Direction.UP);
    }

    // a dunk that gave up gets another go when something changed: we stand in a different cell, or we left the ground and came
    // back down. a clock would hand the wheel back and forth with the walk out every second, and neither of these can repeat
    // while we stand in one spot and fail
    public static boolean retry(BlockPos gaveUpAt, BlockPos feet, boolean leftGround, boolean airborne) {
        return !feet.equals(gaveUpAt) || leftGround && !airborne;
    }

    // the floor under us and the four walls beside us, but only where the bucket really puts the water in our own cell.
    // vanilla puts it where the crosshair says, not where we asked, so every face goes through waterGoesTo. a wall of air
    // is no face (the ray goes through it), a floor of air means we're falling and there is nothing to dunk on
    public static List<Face> candidates(BlockGetter world, BlockPos feet) {
        List<Face> out = new ArrayList<>();
        // already wet. the client keeps burning a tick or two after the pour and a second bucket would go in on top
        if (BucketPour.isWaterSource(world, feet)) {
            return out;
        }
        add(out, world, feet.below(), Direction.UP, feet);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            add(out, world, feet.relative(side), side.getOpposite(), feet);
        }
        return out;
    }

    private static void add(List<Face> out, BlockGetter world, BlockPos hit, Direction face, BlockPos feet) {
        if (world.getBlockState(hit).isAir() || !world.getFluidState(hit).isEmpty()) {
            return;
        }
        if (feet.equals(BucketPour.waterGoesTo(world, hit, face))) {
            out.add(new Face(hit, face, feet));
        }
    }

    public static boolean keepAiming(int aimTicks) {
        return aimTicks < MAX_AIM_TICKS;
    }

    public static boolean walkWorthIt(double distance) {
        return distance <= FAR_WATER_BLOCKS;
    }
}
