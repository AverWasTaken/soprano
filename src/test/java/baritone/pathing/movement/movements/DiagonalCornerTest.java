package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.sim.BoxList;
import baritone.pathing.sim.CollisionProvider;
import baritone.pathing.sim.PlayerSim;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.*;

public class DiagonalCornerTest {
    private static final BetterBlockPos SRC = new BetterBlockPos(0, 64, 0);
    private static final BetterBlockPos DEST = new BetterBlockPos(1, 64, 1);

    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    // Both steering and the simulator see the game's actual collision shapes.
    private record Corner(BetterBlockPos obstacle, Direction facing, BlockState state) implements BlockGetter, CollisionProvider {
        Corner(BetterBlockPos pod, Direction facing) {
            this(pod, facing, Blocks.COCOA.defaultBlockState().setValue(CocoaBlock.AGE, 1).setValue(CocoaBlock.FACING, facing));
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (pos.equals(obstacle)) return state;
            if (pos.equals(obstacle.relative(facing))) return Blocks.JUNGLE_LOG.defaultBlockState();
            if (pos.getY() == 63 || pos.equals(DEST.south())) return Blocks.GRASS_BLOCK.defaultBlockState();
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public void boxes(int x, int y, int z, BoxList out) {
            BlockPos pos = new BlockPos(x, y, z);
            getBlockState(pos).getCollisionShape(this, pos).forAllBoxes((a, b, c, d, e, f) ->
                    out.add(x + a, y + b, z + c, x + d, y + e, z + f));
        }

        @Override public boolean plain(int x, int y, int z) { return true; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return 384; }
        @Override public int getMinY() { return -64; }
    }

    private static AABB body(double x, double z) {
        double r = PlayerSim.Params.vanilla().width() / 2;
        return new AABB(x - r, 64, z - r, x + r, 65.8, z + r);
    }

    private static MovementDiagonal diagonal() {
        return new MovementDiagonal(null, SRC, Direction.EAST, Direction.SOUTH, 0);
    }

    @Test
    public void clearsThePodBeforeTheGrassStep() {
        for (int height = 0; height <= 1; height++) {
            Corner world = new Corner(SRC.east().above(height), Direction.EAST);
            assertFalse("aiming straight into the pod stays pinned", reachesStep(world, false, false));
            assertTrue("recover past the pod at height " + height, reachesStep(world, true, false));
        }
    }

    @Test
    public void roundsTheEndOfAFenceFromThePreviousDiagonal() {
        Corner fence = new Corner(SRC.east(), Direction.EAST, Blocks.OAK_FENCE.defaultBlockState()
                .setValue(FenceBlock.EAST, true).setValue(FenceBlock.WEST, true));
        checkTurn(fence);
    }

    @Test
    public void clearsTheFullWidthOfAnOpenTrapdoor() {
        Corner trapdoor = new Corner(SRC.east(), Direction.EAST, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.OPEN, true).setValue(TrapDoorBlock.FACING, Direction.NORTH));
        checkTurn(trapdoor);
    }

    private static void checkTurn(Corner world) {
        assertFalse(reachesStep(world, false, true));
        assertTrue(reachesStep(world, true, true));
    }

    private static boolean reachesStep(Corner world, boolean recover, boolean approach) {
        MovementDiagonal movement = diagonal();
        PlayerSim player = new PlayerSim(PlayerSim.Params.vanilla(), world);
        player.x = approach ? 1.5 : .98;
        player.y = 64;
        player.z = approach ? -.5 : .01;
        player.vx = approach ? 0 : .33;
        player.vy = -.0784;
        player.vz = approach ? 0 : -.06;
        player.onGround = true;
        for (int tick = 0; tick < 40; tick++) {
            BetterBlockPos feet = new BetterBlockPos(player.x, player.y, player.z);
            if (feet.equals(DEST)) return true;
            if (feet.equals(SRC)) approach = false;
            boolean backOut = !approach && recover && player.onGround
                    && movement.backOutOfCorner(world, feet, body(player.x, player.z), player.horizontalCollision);
            BetterBlockPos aim = approach || backOut ? SRC : DEST;
            float yaw = (float) Math.toDegrees(Math.atan2(player.x - aim.x - .5, aim.z + .5 - player.z));
            assertTrue(player.tick(new PlayerSim.Controls(1, 0, false, false, yaw)));
        }
        return false;
    }

    @Test
    public void slidingAlongThePodDoesNotTurnBack() {
        Corner world = new Corner(SRC.east(), Direction.EAST);
        // Flush against the west face. South is open even though east is blocked.
        assertFalse(diagonal().backOutOfCorner(world, SRC.east(), body(1.2625, .5), true));
    }

    @Test
    public void checksTheOtherCornerAndTheDirectionOfTravel() {
        Corner world = new Corner(SRC.south(), Direction.SOUTH);
        AABB pressed = body(.0125, 1.5);
        MovementDiagonal movement = diagonal();
        assertTrue(movement.backOutOfCorner(world, SRC.south(), pressed, true));
        assertTrue(movement.backOutOfCorner(world, SRC, body(.1, .9), false));
        movement.reset();
        assertFalse(movement.backOutOfCorner(world, SRC, body(.1, .9), false));
        assertFalse(new MovementDiagonal(null, SRC, Direction.WEST, Direction.SOUTH, 0)
                .backOutOfCorner(world, SRC.south(), pressed, true));
        assertFalse(new MovementDiagonal(null, SRC, Direction.EAST, Direction.SOUTH, 1)
                .backOutOfCorner(world, SRC.south(), pressed, true));
    }
}
