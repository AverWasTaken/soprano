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

    private static BlockState leaves(Block block, boolean persistent) {
        return block.defaultBlockState().setValue(LeavesBlock.PERSISTENT, persistent);
    }

    private static BlockState leaves(boolean persistent) {
        return leaves(Blocks.OAK_LEAVES, persistent);
    }

    // a vertical trunk from bottom to top inclusive
    private static void trunk(FakeView view, int x, int bottom, int top, int z) {
        trunk(view, Blocks.OAK_LOG, x, bottom, top, z);
    }

    private static void trunk(FakeView view, Block log, int x, int bottom, int top, int z) {
        for (int y = bottom; y <= top; y++) {
            view.put(x, y, z, log(log, Direction.Axis.Y));
        }
    }

    private static FakeView oakTree() {
        FakeView view = new FakeView();
        trunk(view, 0, 64, 68, 0);
        view.put(1, 68, 0, leaves(false));
        return view;
    }

    @Test
    public void aLogBesideAFurnaceIsRejected() {
        FakeView view = oakTree();
        view.put(2, 64, 1, Blocks.FURNACE.defaultBlockState());
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void aLogBesideOurOwnCraftingTableIsAllowed() {
        FakeView view = oakTree();
        view.put(2, 64, 1, Blocks.CRAFTING_TABLE.defaultBlockState());
        view.own(2, 64, 1);
        assertTrue(BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
    }

    @Test
    public void aLogBesideOurOwnNonSolidBlocksIsAllowed() {
        FakeView view = oakTree();
        view.put(1, 64, 0, Blocks.TORCH.defaultBlockState());
        view.put(2, 64, 0, Blocks.BED.asList().get(0).defaultBlockState());
        view.put(2, 64, 1, Blocks.OAK_DOOR.defaultBlockState());
        view.put(2, 64, -1, Blocks.GLASS.defaultBlockState());
        view.put(0, 64, 1, Blocks.LADDER.defaultBlockState());
        view.put(1, 64, 1, Blocks.LANTERN.defaultBlockState());
        view.put(0, 64, 2, Blocks.CHEST.defaultBlockState());
        view.put(1, 64, 2, Blocks.WOOL.white().defaultBlockState());
        for (int x = 0; x <= 2; x++) {
            for (int z = -1; z <= 2; z++) {
                if (!(x == 0 && z == 0)) {
                    view.own(x, 64, z);
                }
            }
        }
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

    private record TreeCase(Block log, Block leaf, int height) {
    }

    @Test
    public void bigTreeShapesKeepFindingTheirCanopy() {
        // tall jungle, cherry, mangrove, pale oak and a thick dark oak: each has a vertical log column with natural
        // leaves around the top, well beyond the old "a few blocks up" guess for the tallest trunks
        TreeCase[] trees = {
                new TreeCase(Blocks.JUNGLE_LOG, Blocks.JUNGLE_LEAVES, 14),
                new TreeCase(Blocks.CHERRY_LOG, Blocks.CHERRY_LEAVES, 8),
                new TreeCase(Blocks.MANGROVE_LOG, Blocks.MANGROVE_LEAVES, 10),
                new TreeCase(Blocks.PALE_OAK_LOG, Blocks.PALE_OAK_LEAVES, 11),
                new TreeCase(Blocks.DARK_OAK_LOG, Blocks.DARK_OAK_LEAVES, 9)
        };
        for (TreeCase tree : trees) {
            FakeView view = new FakeView();
            Block log = tree.log();
            Block leaf = tree.leaf();
            int top = 64 + tree.height();
            trunk(view, log, 0, 64, top, 0);
            // dark oak and pale oak also have a thick trunk; the candidate column still rolls up to the canopy
            view.put(1, 64, 0, log(log, Direction.Axis.Y));
            view.put(1, 65, 0, log(log, Direction.Axis.Y));
            view.put(2, top, 0, leaves(leaf, false));
            view.put(-1, top - 1, 1, leaves(leaf, false));
            assertTrue(log + " tree at bottom", BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
            assertTrue(log + " tree near top", BaseLogRules.allowed(true, view, 0, top - 2, 0, BaseLogRules.DEFAULT_RADIUS));
        }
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
    }

    @Test
    public void aSidewaysLogInABuildIsRejectedByItsNeighbours() {
        Block[] buildPieces = {
                Blocks.CHEST,
                Blocks.OAK_PLANKS,
                Blocks.OAK_STAIRS,
                Blocks.OAK_SLAB,
                Blocks.OAK_FENCE,
                Blocks.WOOL.white(),
                Blocks.CARPET.asList().get(0)
        };
        for (Block piece : buildPieces) {
            FakeView view = new FakeView();
            view.put(0, 64, 0, log(Blocks.OAK_LOG, Direction.Axis.X));
            view.put(2, 64, 0, piece.defaultBlockState());
            assertFalse("sideways log next to " + piece, BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
        }
    }

    @Test
    public void netherStemsAreAllowedWithNoLeavesButStillRejectBuilds() {
        Block[] stems = {Blocks.CRIMSON_STEM, Blocks.WARPED_STEM, Blocks.STRIPPED_CRIMSON_STEM,
                Blocks.STRIPPED_WARPED_STEM, Blocks.CRIMSON_HYPHAE, Blocks.WARPED_HYPHAE,
                Blocks.STRIPPED_CRIMSON_HYPHAE, Blocks.STRIPPED_WARPED_HYPHAE};
        for (Block stem : stems) {
            FakeView view = new FakeView();
            trunk(view, stem, 0, 64, 68, 0);
            // nether wart blocks / shroomlight are the canopy; no LeavesBlock anywhere
            view.put(1, 68, 0, Blocks.NETHER_WART_BLOCK.defaultBlockState());
            assertTrue(stem + " should be gatherable in the nether",
                    BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS, true));
            assertFalse(stem + " is a build pillar in the overworld",
                    BaseLogRules.allowed(true, view, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS));
            FakeView withBase = new FakeView();
            trunk(withBase, stem, 0, 64, 68, 0);
            withBase.put(2, 64, 1, Blocks.CHEST.defaultBlockState());
            assertFalse(stem + " next to a chest is a base in the nether too",
                    BaseLogRules.allowed(true, withBase, 0, 64, 0, BaseLogRules.DEFAULT_RADIUS, true));
        }
    }

    @Test
    public void theRadiusSettingBoundsTheBuildScanAndClampsAtEight() {
        FakeView view = oakTree();
        view.put(5, 64, 0, Blocks.FURNACE.defaultBlockState());
        assertTrue(BaseLogRules.allowed(true, view, 0, 64, 0, 4));
        assertFalse(BaseLogRules.allowed(true, view, 0, 64, 0, 5));

        FakeView far = oakTree();
        far.put(9, 64, 0, Blocks.FURNACE.defaultBlockState());
        assertTrue("radius 100 clamps to 8, so 9 blocks away is outside", BaseLogRules.allowed(true, far, 0, 64, 0, 100));
        FakeView edge = oakTree();
        edge.put(8, 64, 0, Blocks.FURNACE.defaultBlockState());
        assertFalse("8 blocks is still inside the clamped radius", BaseLogRules.allowed(true, edge, 0, 64, 0, 100));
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
