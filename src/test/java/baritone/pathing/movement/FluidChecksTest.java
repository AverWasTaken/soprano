/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.pathing.movement;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.altoclef.AltoClefSettings;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.pathing.movement.LavaWake.Cell;
import baritone.utils.BlockStateInterface;
import baritone.utils.pathing.BetterWorldBorder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

// 26.2 and 26.3 have a still and a flowing fluid each (WATER and FLOWING_WATER, LAVA and FLOWING_LAVA), 26.4 folded them
// into one with a source flag. WATER on its own means still water only here, so every check is spelled with both fluids
// or with the still one on purpose. these pin what the checks answer, block state by block state, the same answers the
// 26.4 build pins for its own fluids, so a quiet change of meaning on either line shows up here
public class FluidChecksTest {

    private static final class MapWorld extends BlockStateInterface {
        final Map<Long, BlockState> blocks = new HashMap<>();

        MapWorld() {
            super(new BetterWorldBorder(new WorldBorder()), -64, 384);
        }

        MapWorld set(int x, int y, int z, BlockState s) {
            blocks.put(BlockPos.asLong(x, y, z), s);
            return this;
        }

        @Override
        protected BlockState getUncached(int x, int y, int z) {
            // y comes in shifted by -minY
            return blocks.getOrDefault(BlockPos.asLong(x, y - 64, z), Blocks.STONE.defaultBlockState());
        }

        @Override
        public boolean isLoaded(int x, int z) {
            return true;
        }

        @Override
        public boolean worldContainsLoadedChunk(int x, int z) {
            return true;
        }
    }

    private Settings settings;
    private boolean walkOnWater;
    private boolean swimLava;

    @Before
    public void setUp() {
        ItemFixture.boot();
        swimLava = AltoClefSettings.getInstance().canSwimThroughLava();
        AltoClefSettings.getInstance().allowSwimThroughLava(false);
        try {
            settings = BaritoneAPI.getSettings();
            walkOnWater = settings.assumeWalkOnWater.value;
            settings.assumeWalkOnWater.value = false;
        } catch (Throwable t) {
            settings = null;
        }
    }

    @After
    public void tearDown() {
        AltoClefSettings.getInstance().allowSwimThroughLava(swimLava);
        if (settings != null) {
            settings.assumeWalkOnWater.value = walkOnWater;
        }
    }

    private static BlockState water(int level) {
        return Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, level);
    }

    private static BlockState lava(int level) {
        return Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, level);
    }

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    // the block level to fluid mapping everything below leans on: 0 is the source, 1-7 run off it, 8 and up fall
    @Test
    public void blockLevelsMapToTheSameFluidStatesAsBefore() {
        FluidState still = water(0).getFluidState();
        assertTrue(still.isSource());
        assertEquals(8, still.getAmount());
        assertEquals(Fluids.WATER.getSource(false), still);
        assertEquals(Fluids.WATER, still.getType());
        for (int level = 1; level <= 7; level++) {
            FluidState f = water(level).getFluidState();
            assertFalse(f.isSource());
            assertFalse(f.getValue(FlowingFluid.FALLING));
            assertEquals(Fluids.FLOWING_WATER, f.getType());
            assertEquals(8 - level, f.getAmount());
        }
        for (int level = 8; level <= 15; level++) {
            FluidState f = water(level).getFluidState();
            assertFalse(f.isSource());
            assertTrue(f.getValue(FlowingFluid.FALLING));
            assertEquals(Fluids.FLOWING_WATER, f.getType());
            assertEquals(8, f.getAmount());
        }
        assertTrue(lava(0).getFluidState().isSource());
        assertEquals(Fluids.LAVA, lava(0).getFluidState().getType());
        assertFalse(lava(3).getFluidState().isSource());
        assertEquals(Fluids.FLOWING_LAVA, lava(3).getFluidState().getType());
    }

    @Test
    public void waterIsWaterWhetherItFlowsOrNot() {
        for (int level = 0; level <= 15; level++) {
            assertTrue("level " + level, MovementHelper.isWater(water(level)));
            assertTrue("level " + level, MovementHelper.isRealWater(water(level)));
            assertFalse("level " + level, MovementHelper.isLava(water(level)));
        }
    }

    @Test
    public void lavaIsLavaWhetherItFlowsOrNot() {
        for (int level = 0; level <= 15; level++) {
            assertTrue("level " + level, MovementHelper.isLava(lava(level)));
            assertFalse("level " + level, MovementHelper.isWater(lava(level)));
            assertFalse("level " + level, MovementHelper.isRealWater(lava(level)));
            assertTrue("level " + level, MovementHelper.avoidWalkingInto(lava(level)));
        }
    }

    @Test
    public void swimThroughLavaMakesAllLavaWaterButNeverRealWater() {
        AltoClefSettings.getInstance().allowSwimThroughLava(true);
        for (int level = 0; level <= 15; level++) {
            assertTrue("level " + level, MovementHelper.isWater(lava(level)));
            assertFalse("level " + level, MovementHelper.isRealWater(lava(level)));
        }
    }

    @Test
    public void dryBlocksAreNeither() {
        for (BlockState s : new BlockState[]{AIR, Blocks.STONE.defaultBlockState(), Blocks.MAGMA_BLOCK.defaultBlockState()}) {
            assertFalse(MovementHelper.isWater(s));
            assertFalse(MovementHelper.isLava(s));
            assertFalse(isFlowingWater(s.getFluidState()));
        }
    }

    // the check canWalkOn makes on the block above: Fluids.FLOWING_WATER, everything but the source, falling water included
    private static boolean isFlowingWater(FluidState fluidState) {
        return fluidState.getType() == Fluids.FLOWING_WATER;
    }

    @Test
    public void flowingWaterIsEverythingButTheSource() {
        assertFalse(isFlowingWater(water(0).getFluidState()));
        for (int level = 1; level <= 15; level++) {
            assertTrue("level " + level, isFlowingWater(water(level).getFluidState()));
        }
        assertFalse(isFlowingWater(lava(0).getFluidState()));
        assertFalse(isFlowingWater(lava(4).getFluidState()));
    }

    // falling water is full height, so it never counted as "possibly flowing" for its neighbours
    @Test
    public void possiblyFlowingSkipsSourcesAndFallingWater() {
        assertFalse(MovementHelper.possiblyFlowing(water(0)));
        assertFalse(MovementHelper.possiblyFlowing(lava(0)));
        for (int level = 1; level <= 7; level++) {
            assertTrue("level " + level, MovementHelper.possiblyFlowing(water(level)));
            assertTrue("level " + level, MovementHelper.possiblyFlowing(lava(level)));
        }
        assertFalse(MovementHelper.possiblyFlowing(water(8)));
        assertFalse(MovementHelper.possiblyFlowing(AIR));
    }

    @Test
    public void isFlowingLooksAtTheNeighboursOfASource() {
        MapWorld still = new MapWorld().set(0, 64, 0, water(0)).set(1, 64, 0, water(0));
        assertFalse(MovementHelper.isFlowing(0, 64, 0, water(0), still));
        MapWorld runOff = new MapWorld().set(0, 64, 0, water(0)).set(1, 64, 0, water(1));
        assertTrue(MovementHelper.isFlowing(0, 64, 0, water(0), runOff));
        assertTrue(MovementHelper.isFlowing(0, 64, 0, water(3), still));
    }

    // a source is what wakes, anything that runs off one is flow, water is just another block
    @Test
    public void lavaWakeTellsSourceFromFlow() {
        assertEquals(Cell.SOURCE, LavaWake.cell(lava(0)));
        for (int level = 1; level <= 15; level++) {
            assertEquals("level " + level, Cell.FLOW, LavaWake.cell(lava(level)));
        }
        assertEquals(Cell.OTHER, LavaWake.cell(water(0)));
        assertEquals(Cell.OTHER, LavaWake.cell(water(2)));
        assertEquals(Cell.AIR, LavaWake.cell(AIR));
    }

    private void needSettings() {
        Assume.assumeTrue("needs the shadow BaritoneAPI from the bench harness", settings != null);
    }

    // standing in water: a still surface with air above is walkable, flowing water and lava are not
    @Test
    public void walkThroughStillWaterButNotFlowingWaterOrLava() {
        needSettings();
        MapWorld w = new MapWorld().set(0, 64, 0, water(0)).set(0, 65, 0, AIR);
        assertTrue(MovementHelper.canWalkThroughPosition(w, 0, 64, 0, water(0)));
        MapWorld flowing = new MapWorld().set(0, 64, 0, water(2)).set(0, 65, 0, AIR);
        assertFalse(MovementHelper.canWalkThroughPosition(flowing, 0, 64, 0, water(2)));
        MapWorld lake = new MapWorld().set(0, 64, 0, lava(0)).set(0, 65, 0, AIR);
        assertFalse(MovementHelper.canWalkThroughPosition(lake, 0, 64, 0, lava(0)));
        MapWorld lavaFlow = new MapWorld().set(0, 64, 0, lava(2)).set(0, 65, 0, AIR);
        assertFalse(MovementHelper.canWalkThroughPosition(lavaFlow, 0, 64, 0, lava(2)));
    }

    // standing on water means water above it too (you sink to the bottom block and swim). flowing water above or below
    // takes the flowing branch, which gives the same answer while assumeWalkOnWater is off
    @Test
    public void walkOnWaterOnlyUnderMoreWater() {
        needSettings();
        assertTrue(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, water(0)), 0, 64, 0, water(0)));
        assertFalse(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, AIR), 0, 64, 0, water(0)));
        assertTrue(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, water(3)), 0, 64, 0, water(0)));
        assertTrue(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, water(0)), 0, 64, 0, water(3)));
        assertFalse(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, AIR), 0, 64, 0, water(3)));
    }

    @Test
    public void jesusModeOnlyWalksOnStillWaterWithNothingAbove() {
        needSettings();
        settings.assumeWalkOnWater.value = true;
        assertTrue(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, AIR), 0, 64, 0, water(0)));
        assertFalse(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, water(0)), 0, 64, 0, water(0)));
        // the flowing branch: flowing water above still water, or still water that runs off, is never a floor here
        assertFalse(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, water(3)), 0, 64, 0, water(0)));
        assertFalse(MovementHelper.canWalkOnPosition(new MapWorld().set(0, 65, 0, AIR), 0, 64, 0, water(3)));
    }
}
