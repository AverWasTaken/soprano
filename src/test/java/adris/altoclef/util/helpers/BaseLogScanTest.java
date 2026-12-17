package adris.altoclef.util.helpers;

import baritone.api.utils.Dimension;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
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

public class BaseLogScanTest {
    private static BlockState AIR;

    @BeforeClass
    public static void boot() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        AIR = Blocks.AIR.defaultBlockState();
    }

    private static final class FakeStates implements BaseLogScan.States {
        final Map<BlockPos, BlockState> states = new HashMap<>();
        int reads;
        int loadedFrom = Integer.MIN_VALUE;
        int loadedTo = Integer.MAX_VALUE;

        @Override
        public BlockState at(int x, int y, int z) {
            reads++;
            return states.getOrDefault(new BlockPos(x, y, z), AIR);
        }

        @Override
        public boolean loaded(int x, int z) {
            return x >= loadedFrom && x <= loadedTo;
        }
    }

    @Test
    public void settingOffDoesNoWorldReads() {
        FakeStates states = new FakeStates();
        BaseLogScan scan = new BaseLogScan();
        assertTrue(scan.allowed(false, states, Dimension.OVERWORLD, 0, 0, 64, 0, 4));
        assertEquals(0, states.reads);
    }

    @Test
    public void crossingTheChunkEdgeDoesNotSendUsBackToRejectedLogs() {
        FakeStates states = new FakeStates();
        BaseLogScan scan = new BaseLogScan();
        states.states.put(new BlockPos(-78, 64, 8), Blocks.OAK_LOG.defaultBlockState());
        states.states.put(new BlockPos(77, 64, 8), Blocks.OAK_LOG.defaultBlockState());
        // both logs are visible. the last four blocks of the scan come and go as we cross x=0
        states.loadedFrom = -80;
        assertTrue(scan.allowed(true, states, Dimension.OVERWORLD, 0, -78, 64, 8, 4));
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 0, 77, 64, 8, 4));
        states.loadedFrom = -96;
        states.loadedTo = 79;
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 4, -78, 64, 8, 4));
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 41, 77, 64, 8, 4));
        states.loadedFrom = -80;
        states.loadedTo = 95;
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 45, -78, 64, 8, 4));

        // the check was overdue, so we should spot a real tree as soon as the whole box comes back
        states.states.put(new BlockPos(-78, 65, 8), Blocks.OAK_LEAVES.defaultBlockState());
        states.loadedFrom = -96;
        assertTrue(scan.allowed(true, states, Dimension.OVERWORLD, 46, -78, 64, 8, 4));
    }

    @Test
    public void anUnloadedPostStaysRejectedOnlyInItsOwnWorld() {
        BaseLogScan scan = new BaseLogScan();
        FakeStates states = new FakeStates();
        BlockPos log = new BlockPos(77, 64, 8);
        states.states.put(log, Blocks.OAK_LOG.defaultBlockState());
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 0, 77, 64, 8, 4));
        states.loadedTo = 63;
        int reads = states.reads;
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 80, 77, 64, 8, 4));
        assertEquals(reads, states.reads);
        assertTrue(scan.allowed(false, states, Dimension.OVERWORLD, 81, 77, 64, 8, 4));
        FakeStates other = new FakeStates();
        other.loadedTo = 63;
        assertTrue(scan.allowed(true, other, Dimension.OVERWORLD, 82, 77, 64, 8, 4));
    }

    @Test
    public void aReplacementLogDoesNotInheritTheOldRejection() {
        FakeStates states = new FakeStates();
        BaseLogScan scan = new BaseLogScan();
        BlockPos log = new BlockPos(77, 64, 8);
        states.states.put(log, Blocks.OAK_LOG.defaultBlockState());
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 0, 77, 64, 8, 4));
        states.loadedTo = 79;
        states.states.put(log, Blocks.BIRCH_LOG.defaultBlockState());
        assertTrue(scan.allowed(true, states, Dimension.OVERWORLD, 80, 77, 64, 8, 4));
    }

    @Test
    public void entriesExpireOnTheirOwnClock() {
        FakeStates states = new FakeStates();
        states.states.put(new BlockPos(0, 64, 0),
                Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Y));
        BaseLogScan scan = new BaseLogScan();
        assertFalse("no natural leaves yet", scan.allowed(true, states, Dimension.OVERWORLD, 0, 0, 64, 0, 4));
        int readsAfterFirst = states.reads;
        // leaves appear, but the answer is cached for its few seconds
        states.states.put(new BlockPos(1, 68, 0),
                Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, false));
        assertFalse(scan.allowed(true, states, Dimension.OVERWORLD, 10, 0, 64, 0, 4));
        assertEquals(readsAfterFirst, states.reads);
        // once its own entry expires it is read again and sees the leaves
        assertTrue(scan.allowed(true, states, Dimension.OVERWORLD, BaseLogScan.CACHE_TICKS, 0, 64, 0, 4));
        assertTrue(states.reads > readsAfterFirst);
    }
}
