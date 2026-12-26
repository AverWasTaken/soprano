/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Moves;
import baritone.utils.BlockStateInterface;
import baritone.utils.ToolSet;
import baritone.utils.pathing.BetterWorldBorder;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import static baritone.api.pathing.movement.ActionCosts.COST_INF;
import static baritone.api.pathing.movement.ActionCosts.SPRINT_ONE_BLOCK_COST;
import static org.junit.Assert.*;

public class RunningWaterAscentTest {
    private static final BetterBlockPos START = new BetterBlockPos(312,282,330);
    private Settings settings;
    private boolean interactions, swim, potions, parkour, place;

    @Before
    public void setUp() {
        ItemFixture.boot();
        try {
            settings = BaritoneAPI.getSettings();
        } catch (Throwable unavailable) {
            Assume.assumeNoException("needs the shadow BaritoneAPI from the bench harness", unavailable);
        }
        interactions = settings.cadenceInteractions.value;
        swim = settings.allowSwimming.value;
        potions = settings.considerPotionEffects.value;
        parkour = settings.allowParkour.value;
        place = settings.allowParkourPlace.value;
        settings.cadenceInteractions.value = settings.allowSwimming.value = true;
        settings.allowParkour.value = settings.allowParkourPlace.value = true;
        settings.considerPotionEffects.value = false;
    }

    @After
    public void tearDown() {
        if (settings == null) return;
        settings.cadenceInteractions.value = interactions;
        settings.allowSwimming.value = swim;
        settings.considerPotionEffects.value = potions;
        settings.allowParkour.value = parkour;
        settings.allowParkourPlace.value = place;
    }

    private static final class Cliff extends BlockStateInterface {
        private final Moves direction;
        private final int distance, height;

        Cliff(Moves direction, int distance, int height) {
            super(new BetterWorldBorder(new WorldBorder()), -64, 384);
            this.direction = direction;
            this.distance = distance;
            this.height = height;
        }

        @Override protected BlockState getUncached(int x, int y, int z) {
            int h = y - 64 - START.y;
            int forward = (x-START.x)*direction.xOffset + (z-START.z)*direction.zOffset;
            return (h < 0 || forward >= distance && h < height ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }

        @Override public boolean isLoaded(int x, int z) { return true; }
        @Override public boolean worldContainsLoadedChunk(int x, int z) { return true; }
    }

    private static class Context extends CalculationContext {
        private final int blocks;
        Context(Cliff cliff, int blocks) {
            super(null, true, null, null, cliff, new ToolSet(null), blocks>0, true, true, 0, 1f, 20, false);
            this.blocks = blocks;
        }
        @Override public int cadenceSpareBlocks() { return blocks; }
    }

    private static double cost(CalculationContext c, Moves direction) {
        var out = new MutableMoveResult();
        direction.apply(c,START.x,START.y,START.z,out);
        return out.cost;
    }

    @Test
    public void runningPriceAndReconstructionUseTheSameFace() {
        for (Moves direction : new Moves[]{Moves.WALL_EAST, Moves.WALL_WEST, Moves.WALL_SOUTH, Moves.WALL_NORTH}) {
            int dx = direction.xOffset, dz = direction.zOffset;
            for (int h = 3; h <= 4; h++) {
                double stationary = cost(new Context(new Cliff(direction,1,h),0),direction);
                for (int d = 2; d <= 4; d++) {
                    Context c = new Context(new Cliff(direction,d,h),0);
                    double price = cost(c,direction);
                    assertTrue(price >= stationary && price < stationary + (d-1)*SPRINT_ONE_BLOCK_COST);
                    var move = direction.apply0(c,START);
                    assertTrue(move instanceof MovementCadenceWater);
                    assertEquals(START.offset(dx*d,h,dz*d),move.getDest());
                    assertEquals(price,move.calculateCost(c),0);
                    for (int i = 0; i < d; i++)
                        assertTrue(move.getValidPositions().contains(START.offset(dx*i,0,dz*i)));
                    assertTrue(move.getValidPositions().contains(START.offset(dx*(d-1),h,dz*(d-1))));
                    assertFalse(move.getValidPositions().contains(START.above(h)));
                    assertEquals(COST_INF,move.calculateCost(new Context(new Cliff(direction,d-1,h),0)),0);
                }
                assertEquals(COST_INF,cost(new Context(new Cliff(direction,5,h),0),direction),0);
            }
        }
    }

    @Test
    public void waterAndStackStillCompeteForTheSameRunningEdge() {
        Cliff cliff = new Cliff(Moves.WALL_SOUTH,3,4);
        assertTrue(Moves.WALL_SOUTH.apply0(new Context(cliff,6),START) instanceof MovementCadenceWater);
        assertTrue(Moves.WALL_SOUTH.apply0(new Context(cliff,32),START) instanceof MovementCadenceStack);
    }

    @Test
    public void protectsTheRunAndTheSpillAroundTheActualSource() {
        Cliff cliff = new Cliff(Moves.WALL_SOUTH,4,4);
        // Z333 is the base. A torch eight blocks to its side is outside the start's footprint.
        Context torch = new Context(cliff,0) {
            @Override public BlockState get(int x, int y, int z) {
                return x == 320 && y == 282 && z == 333 ? Blocks.TORCH.defaultBlockState() : super.get(x,y,z);
            }
        };
        assertEquals(COST_INF,cost(torch,Moves.WALL_SOUTH),0);
        Context protectedHead = new Context(cliff,0) {
            @Override public boolean isPlaceProtected(int x, int y, int z) {
                return x == 312 && y == 283 && z == 330;
            }
        };
        assertEquals(COST_INF,cost(protectedHead,Moves.WALL_SOUTH),0);
        Context hole = new Context(cliff,0) {
            @Override public BlockState get(int x, int y, int z) {
                return x == 312 && y == 281 && z == 331 ? Blocks.AIR.defaultBlockState() : super.get(x,y,z);
            }
        };
        assertEquals(COST_INF,cost(hole,Moves.WALL_SOUTH),0);
        Context falling = new Context(cliff,0) {
            @Override public BlockState get(int x, int y, int z) {
                if (x == 312 && y == 284 && z == 332) return Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,8);
                return super.get(x,y,z);
            }
        };
        assertEquals(COST_INF,cost(falling,Moves.WALL_SOUTH),0);
        assertTrue(WaterAscentTerrain.approach(falling,312,282,333,0,1,3,286,true));
    }
}
