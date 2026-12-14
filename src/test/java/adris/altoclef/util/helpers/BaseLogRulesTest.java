package adris.altoclef.util.helpers;

import baritone.Baritone;
import baritone.api.utils.Dimension;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BaseLogRulesTest {
    private static BlockState AIR;

    @BeforeClass
    public static void boot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        AIR = Blocks.AIR.defaultBlockState();
    }

    private static final class FakeView implements BaseLogRules.View {
        private final Map<BlockPos, BlockState> states = new HashMap<>();
        private final OurBuildBlocks ours = new OurBuildBlocks();

        void put(int x, int y, int z, BlockState state) {
            states.put(new BlockPos(x, y, z), state);
        }

        void own(int x, int y, int z) {
            ours.record(Dimension.OVERWORLD, x, y, z);
        }

        @Override
        public BlockState stateAt(int x, int y, int z) {
            return states.getOrDefault(new BlockPos(x, y, z), AIR);
        }

        @Override
        public boolean placedByUs(int x, int y, int z) {
            return ours.ours(Dimension.OVERWORLD, x, y, z);
        }
    }

    private static BlockState log(Block block, Direction.Axis axis) {
        return block.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    private static BlockState leaves(boolean persistent) {
        return Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, persistent);
    }

    // a vertical trunk from bottom to top inclusive
    private static void trunk(FakeView view, int x, int bottom, int top, int z) {
        for (int y = bottom; y <= top; y++) {
            view.put(x, y, z, log(Blocks.OAK_LOG, Direction.Axis.Y));
        }
    }

    @Test
    public void aLogBesideAFurnaceIsRejected() {
        FakeView view = new FakeView();
        trunk(view, 0, 64, 68, 0);
        view.put(1, 68, 0, leaves(false));
        view.put(2, 64, 1, Blocks.FURNACE.defaultBlockState());
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void aLogBesideOurOwnCraftingTableIsAllowed() {
        FakeView view = new FakeView();
        trunk(view, 0, 64, 68, 0);
        view.put(1, 68, 0, leaves(false));
        view.put(2, 64, 1, Blocks.CRAFTING_TABLE.defaultBlockState());
        view.own(2, 64, 1);
        assertTrue(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void aTreeWithNaturalLeavesIsAllowed() {
        FakeView view = new FakeView();
        // tall trunk (a big jungle/dark oak style tree) so the leaf check has to find the top
        trunk(view, 0, 64, 76, 0);
        view.put(1, 76, 0, leaves(false));
        assertTrue(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
        assertTrue(BaseLogRules.allowed(true, view, 0, 70, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void aLogPillarWithOnlyPersistentLeavesIsRejected() {
        FakeView view = new FakeView();
        trunk(view, 0, 64, 68, 0);
        view.put(1, 68, 0, leaves(true));
        view.put(0, 68, 1, leaves(true));
        view.put(0, 69, 0, leaves(true));
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void aFallenHorizontalLogIsAllowed() {
        FakeView view = new FakeView();
        view.put(0, 64, 0, log(Blocks.OAK_LOG, Direction.Axis.X));
        view.put(1, 64, 0, log(Blocks.OAK_LOG, Direction.Axis.X));
        assertTrue(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
        // but a horizontal log in a build still has a build block near it
        view.put(2, 64, 0, Blocks.CHEST.defaultBlockState());
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void theRadiusSettingBoundsTheBuildScan() {
        FakeView view = new FakeView();
        trunk(view, 0, 64, 68, 0);
        view.put(1, 68, 0, leaves(false));
        view.put(5, 64, 0, Blocks.FURNACE.defaultBlockState());
        assertTrue(BaseLogRules.allowed(true, view, 0, 64, 0, 4));
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, 5));
    }

    @Test
    public void settingOffSkipsAllFiltering() {
        FakeView view = new FakeView();
        trunk(view, 0, 64, 68, 0);
        view.put(2, 64, 1, Blocks.FURNACE.defaultBlockState());
        view.put(1, 68, 0, leaves(true));
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
        assertTrue(BaseLogRules.allowed(false, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
        assertTrue(Baritone.settings().ignoreBasesWhenMining.defaultValue);
        assertEquals(4, (int) Baritone.settings().ignoreBasesWhenMiningRadius.defaultValue);
    }
}
