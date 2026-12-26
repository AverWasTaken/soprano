/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.calc;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalYLevel;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.Moves;
import baritone.pathing.movement.movements.MovementWaterfall;
import baritone.utils.pathing.Favoring;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static baritone.api.pathing.movement.ActionCosts.COST_INF;
import static org.junit.Assert.*;

public class WaterfallTest {
    private final Map<Settings.Setting<Boolean>, Boolean> restore = new HashMap<>();
    private Settings settings;

    @Before public void setup() {
        ItemFixture.boot();
        settings = BaritoneAPI.getSettings();
        for (var option : List.of(settings.cadenceMovement, settings.cadenceInteractions, settings.sprintInWater,
                settings.allowSprint, settings.allowSwimming, settings.allowWaterBucketFall, settings.allowPlace,
                settings.allowBreak, settings.fastMode, settings.considerPotionEffects, settings.chatDebug)) {
            restore.put(option,option.value);
            option.value = option == settings.cadenceMovement || option == settings.cadenceInteractions
                    || option == settings.sprintInWater || option == settings.allowSprint;
        }
    }

    @After public void cleanup() {
        restore.forEach((option, value) -> option.value = value);
    }

    private static BlockState water(int level) {
        return Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,level);
    }

    private static VineLogPathTest.MapWorld stream(int dx, int dz, int height) {
        var w = new VineLogPathTest.MapWorld();
        for (int i = -11; i <= 4; i++) {
            for (int y = 63; y < (i <= 0 ? 64 : 64+height); y++) {
                w.set(i*dx,y,i*dz,Blocks.STONE.defaultBlockState());
            }
            if (i >= -7 && i < 0) w.set(i*dx,64,i*dz,water(-i));
        }
        for (int y = 64; y < 64+height; y++) w.set(0,y,0,water(8));
        w.set(0,64+height,0,water(0));
        return w;
    }

    private static IPath path(VineLogPathTest.MapWorld world, Goal goal) {
        var start = new BetterBlockPos(-11,64,0);
        var c = new VineLogPathTest.Ctx(world);
        var finder = new AStarPathFinder(start,start.x,start.y,start.z,goal,new Favoring(null,c),c);
        try {
            c.claimSearchCaches();
            return finder.calculate0(3000,3000).orElseThrow().postProcess();
        } finally {
            c.releaseSearchCaches();
        }
    }

    @Test public void findsTheBankAndRebuildsAClimbForBothGoalsWithoutItems() {
        for (Goal goal : List.of(new GoalYLevel(72),new GoalBlock(4,72,0))) {
            IPath path = path(stream(1,0,8),goal);
            assertTrue(goal.isInGoal(path.getDest().x,path.getDest().y,path.getDest().z));
            var move = path.movements().stream().filter(MovementWaterfall.class::isInstance)
                    .map(MovementWaterfall.class::cast).findFirst().orElseThrow();
            assertEquals(new BetterBlockPos(-8,64,0),move.getSrc());
            assertEquals(new BetterBlockPos(1,72,0),move.getDest());
            assertNull(move.getPositionToPlace());
            assertTrue(move.getValidPositions().contains(new BetterBlockPos(-4,64,0)));
            assertTrue(move.getValidPositions().contains(new BetterBlockPos(0,69,0)));
        }
    }

    @Test public void acceptsBothSourceHeightsAndRestartsInsideTheWater() {
        settings.cadenceInteractions.value = false;
        settings.allowSwimming.value = true;
        for (var move : List.of(Moves.WATERFALL_EAST,Moves.WATERFALL_WEST,Moves.WATERFALL_SOUTH,Moves.WATERFALL_NORTH)) {
            int dx = move.xOffset, dz = move.zOffset;
            var w = stream(dx,dz,8);
            w.set(0,72,0,Blocks.AIR.defaultBlockState());
            w.set(0,71,0,water(0));
            var c = new VineLogPathTest.Ctx(w);
            assertTrue(Arrays.asList(Moves.live(c)).contains(move));
            for (var start : List.of(new BetterBlockPos(-4*dx,64,-4*dz),new BetterBlockPos(0,68,0))) {
                var climb = move.apply0(c,start);
                assertEquals(new BetterBlockPos(dx,72,dz),climb.getDest());
                assertTrue(climb.calculateCost(c) < COST_INF);
            }
        }
    }

    @Test public void tallStreamsCanExitOnOrdinaryPlantsButNotHazards() {
        var w=stream(1,0,24);
        w.set(1,88,0,Blocks.SHORT_GRASS.defaultBlockState());
        w.set(2,88,0,Blocks.DANDELION.defaultBlockState());
        assertTrue(price(w,-8)<COST_INF);
        w.set(2,88,0,Blocks.WITHER_ROSE.defaultBlockState());
        assertEquals(COST_INF,price(w,-8),0);
        assertEquals(COST_INF,price(stream(1,0,65),-8),0);
    }

    @Test public void allowsSpillOnEitherSideOfTheLip() {
        var w = stream(1,0,8);
        w.set(0,64,0,water(1));
        assertTrue(price(w,-8) < COST_INF);
        for (int y = 64; y < 72; y++) w.set(-1,y,0,water(8));
        for (int i = 1; i <= 7; i++) w.set(-1-i,64,0,water(i));
        w.set(-1,72,0,water(1));
        assertTrue(price(w,-9) < COST_INF);

        w = stream(1,0,8);
        w.set(0,72,0,water(1));
        w.set(1,72,0,water(0));
        w.set(2,72,0,water(1));
        assertTrue(price(w,-8) < COST_INF);
    }

    @Test public void beatsBuildingUpTheCliffWithAPocketFullOfDirt() {
        // swimming allowed, interactions left alone. that's most people
        settings.cadenceInteractions.value = false;
        settings.allowSwimming.value = true;
        settings.allowPlace.value = true;
        settings.allowBreak.value = true;
        for (int height : new int[]{8,24,40}) {
            for (Goal goal : List.of(new GoalYLevel(64+height),new GoalBlock(4,64+height,0))) {
                // out in front, and already standing in the runoff
                for (var start : List.of(new BetterBlockPos(-11,64,0),new BetterBlockPos(-4,64,0))) {
                    var c = new VineLogPathTest.Ctx(stream(1,0,height),true);
                    var finder = new AStarPathFinder(start,start.x,start.y,start.z,goal,new Favoring(null,c),c);
                    IPath path;
                    try {
                        c.claimSearchCaches();
                        path = finder.calculate0(3000,3000).orElseThrow().postProcess();
                    } finally {
                        c.releaseSearchCaches();
                    }
                    assertTrue(height+" "+goal+" "+start+" "+path.movements(),
                            path.movements().stream().anyMatch(MovementWaterfall.class::isInstance));
                    assertTrue(goal.isInGoal(path.getDest().x,path.getDest().y,path.getDest().z));
                }
            }
        }
    }

    private static double price(VineLogPathTest.MapWorld world, int x) {
        var out = new MutableMoveResult();
        Moves.WATERFALL_EAST.apply(new VineLogPathTest.Ctx(world),x,64,0,out);
        return out.cost;
    }

    @Test public void requiresSwimOrCadencePermissionAndAContinuousSafeLane() {
        var w = stream(1,0,8);
        settings.cadenceInteractions.value = false;
        settings.allowSwimming.value = true;
        assertTrue(price(w,-8) < COST_INF);
        settings.allowSwimming.value = false;
        assertEquals(COST_INF,price(w,-8),0);
        settings.cadenceInteractions.value = true;
        for (var option : List.of(settings.cadenceMovement,settings.sprintInWater,settings.cadenceInteractions)) {
            option.value = false;
            assertEquals(COST_INF,price(w,-8),0);
            option.value = true;
        }
        for (var block : List.of(Blocks.BUBBLE_COLUMN,Blocks.LAVA,Blocks.AIR,Blocks.STONE)) {
            w.set(0,68,0,block.defaultBlockState());
            assertEquals(COST_INF,price(w,-8),0);
        }
        for (int[] pos : new int[][]{{-3,63},{1,71},{2,71}}) {
            w = stream(1,0,8);
            w.set(pos[0],pos[1],0,Blocks.AIR.defaultBlockState());
            assertEquals(COST_INF,price(w,-8),0);
        }
        w = stream(1,0,8);
        w.set(0,72,0,Blocks.AIR.defaultBlockState());
        assertEquals(COST_INF,price(w,-8),0);
        w = stream(1,0,8);
        for (int y = 64; y <= 72; y++) w.set(0,y,0,water(0));
        assertEquals(COST_INF,price(w,-8),0);
        for (int[] pos : new int[][]{{-3,64},{0,73},{1,72},{1,73},{2,72}}) {
            w = stream(1,0,8);
            w.set(pos[0],pos[1],0,Blocks.LAVA.defaultBlockState());
            assertEquals(COST_INF,price(w,-8),0);
        }
        assertEquals(COST_INF,price(stream(1,0,65),-8),0);
    }
}
