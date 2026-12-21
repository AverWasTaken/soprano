/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.WaterExit;
import baritone.utils.BlockStateInterface;
import baritone.utils.ToolSet;
import baritone.utils.pathing.BetterWorldBorder;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import static baritone.api.pathing.movement.ActionCosts.COST_INF;
import static org.junit.Assert.*;

public class MovementCadenceWaterTest {
    private Settings settings;
    private boolean swim, interactions, potions;

    @Test
    public void trainedExitImprovesBothObservedClimbsAndRejectsSlowStarts() throws Exception {
        try (var file = getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-2-Water.bin")) {
            var actor = CadenceModel.readWaterExit(file).new Session();
            WaterExit exit = new WaterExit();
            for (double[] start : new double[][]{{1.52091, 0.23760}, {1.57078, 0.25902}}) {
                double depth = start[0], speed = start[1];
                int action = exit.choose(actor, depth, speed);
                assertTrue(exit.score(depth, speed, action) < exit.score(depth, speed, 0));
            }
            assertEquals(0, exit.choose(actor, 1.5, 0.07));
            assertEquals(0, exit.choose(actor, 2.0, 0.25));
        }
    }

    @Before
    public void setUp() {
        ItemFixture.boot();
        try {
            settings = BaritoneAPI.getSettings();
        } catch (Throwable unavailable) {
            Assume.assumeNoException("needs the shadow BaritoneAPI from the bench harness", unavailable);
        }
        swim = settings.allowSwimming.value;
        interactions = settings.cadenceInteractions.value;
        potions = settings.considerPotionEffects.value;
        settings.cadenceInteractions.value = true;
        settings.allowSwimming.value = true;
        settings.considerPotionEffects.value = false;
    }

    @After
    public void tearDown() {
        if (settings == null) return;
        settings.allowSwimming.value = swim;
        settings.cadenceInteractions.value = interactions;
        settings.considerPotionEffects.value = potions;
    }

    private static final class Cliff extends BlockStateInterface {
        int dx = 1, dz, height = 3;
        BlockPos edit;
        Block block;

        Cliff() {
            super(new BetterWorldBorder(new WorldBorder()), -64, 384);
        }

        Cliff with(int x, int y, int z, Block block) {
            edit = new BlockPos(x,y,z);
            this.block = block;
            return this;
        }

        @Override
        protected BlockState getUncached(int x, int y, int z) {
            y -= 64;
            if (new BlockPos(x,y,z).equals(edit)) return block.defaultBlockState();
            return (y < 64 || x*dx+z*dz >= 1 && y < 64+height ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }

        @Override public boolean isLoaded(int x, int z) { return true; }
        @Override public boolean worldContainsLoadedChunk(int x, int z) { return true; }
    }

    private static class Context extends CalculationContext {
        Context(Cliff cliff, boolean full) {
            super(null, true, null, null, cliff, new ToolSet(null), false, full, true, 0, 1f, 20, false);
        }
    }

    private static MutableMoveResult price(CalculationContext c, int dx, int dz) {
        MutableMoveResult out = new MutableMoveResult();
        MovementCadenceWater.price(c,0,64,0,dx,dz,out);
        return out;
    }

    @Test
    public void landsOnTheFirstDryBlockInAllDirections() {
        Cliff cliff = new Cliff();
        for (int[] dir : new int[][]{{1,0},{0,1},{-1,0},{0,-1}}) {
            cliff.dx = dir[0];
            cliff.dz = dir[1];
            for (int h = 3; h <= 4; h++) {
                cliff.height = h;
                Context c = new Context(cliff,true);
                MutableMoveResult out = price(c,cliff.dx,cliff.dz);
                assertTrue(out.cost < COST_INF);
                assertEquals(cliff.dx,out.x);
                assertEquals(cliff.dz,out.z);
                assertEquals(64+h,out.y);
                MovementCadenceWater move = new MovementCadenceWater(c,new BetterBlockPos(0,64,0),
                        new BetterBlockPos(out.x,out.y,out.z));
                assertEquals(out.cost,move.calculateCost(c),0);
            }
        }
    }

    @Test
    public void requiresAnEnabledBucketAndTheExactWall() {
        Cliff cliff = new Cliff();
        assertEquals(COST_INF,price(new Context(cliff,false),1,0).cost,0);
        assertEquals(COST_INF,price(new Context(cliff,true),1,1).cost,0);
        cliff.height = 2;
        reject(cliff);
        cliff.height = 5;
        reject(cliff);
        settings.cadenceInteractions.value = false;
        reject(new Cliff());
    }

    private static void reject(Cliff cliff) {
        assertEquals(COST_INF,price(new Context(cliff,true),1,0).cost,0);
    }

    @Test
    public void rejectsDropsBuildsAndFluidsThroughoutTheSpill() {
        reject(new Cliff().with(-8,63,0,Blocks.AIR));
        reject(new Cliff().with(0,64,8,Blocks.TORCH));
        reject(new Cliff().with(-9,64,0,Blocks.LAVA));
        reject(new Cliff().with(0,65,-1,Blocks.STONE));
        reject(new Cliff().with(-7,63,0,Blocks.AIR));
        reject(new Cliff().with(-3,64,-4,Blocks.TORCH));
        reject(new Cliff().with(0,64,2,Blocks.REDSTONE_WIRE));
        reject(new Cliff().with(0,64,3,Blocks.OAK_PLANKS));
        reject(new Cliff().with(-8,64,0,Blocks.LAVA));
        reject(new Cliff().with(0,66,0,Blocks.WATER));
        reject(new Cliff().with(0,66,-1,Blocks.LAVA));
        Context protectedFloor = new Context(new Cliff(),true) {
            @Override public boolean isPlaceProtected(int x, int y, int z) {
                return x == -4 && y == 64 && z == 1;
            }
        };
        assertEquals(COST_INF,price(protectedFloor,1,0).cost,0);
    }

    @Test
    public void onlyAcceptsTheThreeSideFlowsAfterPour() {
        for (int[] direction : new int[][]{{-1,0},{0,1},{0,-1}}) {
            Cliff cliff = new Cliff().with(direction[0],66,direction[1],Blocks.WATER);
            BlockState flowing = Blocks.WATER.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL,1);
            var c = new Context(cliff,true) {
                @Override public BlockState get(int x,int y,int z) {
                    return cliff.edit.equals(new BlockPos(x,y,z)) ? flowing : super.get(x,y,z);
                }
            };
            assertFalse(WaterAscentTerrain.lane(c,0,64,0,1,0,67,false));
            assertTrue(WaterAscentTerrain.lane(c,0,64,0,1,0,67,true));
            assertFalse(WaterAscentTerrain.lane(new Context(cliff,true),0,64,0,1,0,67,true));
        }
    }

    @Test
    public void needsAContinuousFaceAndClearSupportedExit() {
        reject(new Cliff().with(1,65,0,Blocks.AIR));
        reject(new Cliff().with(1,66,0,Blocks.CHEST));
        reject(new Cliff().with(1,68,0,Blocks.STONE));
        reject(new Cliff().with(2,66,0,Blocks.AIR));
        reject(new Cliff().with(2,67,0,Blocks.LAVA));
    }
}
