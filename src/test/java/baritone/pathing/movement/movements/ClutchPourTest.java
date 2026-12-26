/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.BucketPour;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

// where a rescue bucket really ends up, with the vanilla shapes and the vanilla ray. the floor is y 0, so y 1 is where we land
public class ClutchPourTest {

    private static final BlockPos FLOOR = BlockPos.ZERO, OVER = FLOOR.above();

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class World implements BlockGetter {
        private final Map<BlockPos, BlockState> blocks = new HashMap<>();

        World with(BlockPos pos, Block block) {
            blocks.put(pos, block.defaultBlockState());
            return this;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return -64;
        }
    }

    // eyes 3.6 over the floor block's top, looking at this point
    private static BlockHitResult look(World world, double x, double y, double z) {
        Vec3 eye = new Vec3(.5, 4.6, .5);
        Vec3 end = eye.add(new Vec3(x, y, z).subtract(eye).normalize().scale(4.5));
        var hit = world.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
        assertEquals(HitResult.Type.BLOCK, hit.getType());
        return hit;
    }

    private static BlockPos pour(World world, double x, double y, double z) {
        var hit = look(world, x, y, z);
        return BucketPour.waterGoesTo(world, hit.getBlockPos(), hit.getDirection());
    }

    @Test
    public void plantsGetTheWaterOnTop() {
        for (Block plant : new Block[]{Blocks.SHORT_GRASS, Blocks.FERN, Blocks.SNOW}) {
            var world = new World().with(FLOOR, Blocks.STONE).with(OVER, plant);
            assertEquals(OVER, look(world, .5, 1, .5).getBlockPos());
            assertEquals(OVER.above(), pour(world, .5, 1, .5));
        }
        // the click has to be on the floor itself for the grass to go
        assertEquals(OVER, BucketPour.waterGoesTo(new World().with(FLOOR, Blocks.STONE).with(OVER, Blocks.SHORT_GRASS), FLOOR, Direction.UP));
    }

    @Test
    public void shortFloorsThatDontSoakGetItOnTop() {
        assertEquals(OVER, pour(new World().with(FLOOR, Blocks.DIRT_PATH), .5, .9375, .5));
        assertEquals(OVER, pour(new World().with(FLOOR, Blocks.STONE), .5, 1, .5));
    }

    @Test
    public void slabsStairsAndLeavesKeepIt() {
        for (Block floor : new Block[]{Blocks.STONE_SLAB, Blocks.STONE_STAIRS, Blocks.OAK_LEAVES}) {
            assertEquals(FLOOR, pour(new World().with(FLOOR, floor), .5, .5, .5));
        }
    }

    @Test
    public void sneakFillsTheAirAboveTheSupport() {
        for (Block floor : new Block[]{Blocks.STONE_SLAB, Blocks.STONE_STAIRS, Blocks.OAK_LEAVES, Blocks.OAK_FENCE}) {
            var world = new World().with(FLOOR, floor);
            assertEquals(FLOOR, BucketPour.waterGoesTo(world, FLOOR, Direction.UP));
            assertEquals(OVER, BucketPour.waterGoesTo(world, FLOOR, Direction.UP, true));
        }
    }

    @Test
    public void aWallGetsItOverTheStairs() {
        var world = new World().with(FLOOR, Blocks.STONE_STAIRS).with(OVER.east(), Blocks.STONE);
        var hit = look(world, 1, 1.8, .5);
        assertEquals(Direction.WEST, hit.getDirection());
        assertEquals(OVER, pour(world, 1, 1.8, .5));
    }
}
