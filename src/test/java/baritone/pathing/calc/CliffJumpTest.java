/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.calc;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Moves;
import baritone.pathing.movement.movements.MovementCliffJump;
import baritone.pathing.movement.movements.MovementDescend;
import baritone.pathing.neural.CliffArc;
import baritone.utils.ToolSet;
import baritone.utils.pathing.Favoring;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.world.level.block.Blocks;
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

public class CliffJumpTest {
    private Settings settings;
    private final Map<Settings.Setting<Boolean>,Boolean> restore = new HashMap<>();

    @Before public void setup() {
        ItemFixture.boot();
        settings = BaritoneAPI.getSettings();
        for (var option : List.of(settings.cadenceMovement,settings.cadenceInteractions,settings.allowWaterBucketFall,
                settings.allowPlace,settings.allowBreak,settings.fastMode,settings.allowSprint,settings.allowParkour,
                settings.autoClutch,settings.considerPotionEffects,settings.chatDebug)) {
            restore.put(option,option.value);
            option.value = option==settings.allowPlace || option==settings.allowWaterBucketFall || option==settings.allowSprint;
        }
    }

    @After public void cleanup() {
        restore.forEach((s,v)->s.value=v);
    }

    private static class Context extends CalculationContext {
        Context(VineLogPathTest.MapWorld world,boolean bucket, boolean sprint, int hp) {
            super(null,true,null,null,world,new ToolSet(null) {
                @Override public double getStrVsBlock(BlockState block) { return 0; }
            },false,bucket,sprint,0,1.0f,hp,false);
        }
    }

    private static VineLogPathTest.MapWorld cliff(int dx,int dz,int depth) {
        var w = new VineLogPathTest.MapWorld();
        for (int i=-12; i<=18; i++) for (int j=-2; j<=2; j++) {
            w.set(dx*i+dz*j,79-(i>=3 ? depth : 0),dz*i-dx*j,Blocks.STONE.defaultBlockState());
        }
        return w;
    }

    private static MutableMoveResult east(Context c) {
        var out = new MutableMoveResult();
        Moves.CLIFF_EAST.apply(c,0,80,0,out);
        return out;
    }

    @Test public void plannerUsesOrdinaryBucketSettingAndRebuildsTheFlight() {
        var c = new Context(cliff(1,0,10),true,true,20);
        var start = new BetterBlockPos(-9,80,0);
        var goal = new GoalBlock(15,70,0);
        var finder = new AStarPathFinder(start,start.x,start.y,start.z,goal,new Favoring(null,c),c);
        c.claimSearchCaches();
        try {
            var path = finder.calculate0(3000,3000).orElseThrow().postProcess();
            var jump = path.movements().stream().filter(MovementCliffJump.class::isInstance)
                    .map(MovementCliffJump.class::cast).findFirst().orElseThrow();
            assertEquals(new BetterBlockPos(0,80,0),jump.getSrc());
            assertEquals(new BetterBlockPos(9,70,0),jump.getDest());
            assertTrue(jump.getValidPositions().contains(new BetterBlockPos(5,81,0)));
            assertTrue(jump.calculateCost(c)<COST_INF);
        } finally {
            c.releaseSearchCaches();
        }
    }

    @Test public void cardinalLandingsAndLaunchPhase() {
        for (int depth=CliffArc.MIN; depth<=CliffArc.MAX; depth++) {
            CliffArc arc = CliffArc.forDrop(depth);
            for (Moves m : List.of(Moves.CLIFF_EAST,Moves.CLIFF_WEST,Moves.CLIFF_NORTH,Moves.CLIFF_SOUTH)) {
                var c = new Context(cliff(m.xOffset,m.zOffset,depth),true,true,20);
                var out = new MutableMoveResult();
                m.apply(c,0,80,0,out);
                assertTrue(depth+" "+m,out.cost<COST_INF);
                assertEquals(80-depth,out.y);
                assertEquals((3+arc.landing())*m.xOffset,out.x);
                assertEquals((3+arc.landing())*m.zOffset,out.z);
            }
            for (int i=-30; i<=0; i+=3) for (double v : new double[]{0.14,0.153,0.16}) {
                int release = arc.release(depth,i/100.0,v);
                assertTrue(release>0 && release<=arc.ticks()-3);
            }
        }
    }

    @Test public void noLaunchWithoutBucketSprintHealthOrPermission() {
        var w = cliff(1,0,10);
        for (Context c : List.of(new Context(w,false,true,20),new Context(w,true,false,20))) {
            assertFalse(Arrays.asList(Moves.live(c)).contains(Moves.CLIFF_EAST));
            assertEquals(COST_INF,east(c).cost,0);
        }
        assertEquals(COST_INF,east(new Context(w,true,true,9)).cost,0);
        settings.allowWaterBucketFall.value = false;
        assertEquals(COST_INF,east(new Context(w,true,true,20)).cost,0);
        settings.allowWaterBucketFall.value = true;
        settings.allowPlace.value = false;
        assertEquals(COST_INF,east(new Context(w,true,true,20)).cost,0);
    }

    @Test public void rejectsBonksWetOrNarrowPadsAndHazards() {
        for (int[] p : List.of(new int[]{2,82,0},new int[]{5,83,0},new int[]{8,72,0},new int[]{9,70,0},
                new int[]{11,69,0},new int[]{9,69,-1})) {
            var w = cliff(1,0,10);
            w.set(p[0],p[1],p[2],(p[1]==69 ? Blocks.LAVA : p[1]==70 ? Blocks.WATER : Blocks.STONE).defaultBlockState());
            assertEquals(Arrays.toString(p),COST_INF,east(new Context(w,true,true,20)).cost,0);
        }
    }

    @Test public void bucketMustPourAboveTheFloorOnBothKindsOfDrop() {
        for (var block : List.of(Blocks.STONE, Blocks.OAK_LEAVES, Blocks.CRAFTING_TABLE, Blocks.BARREL, Blocks.FURNACE)) {
            var w = cliff(1,0,10);
            w.set(9,69,0,block.defaultBlockState());
            w.set(3,69,0,block.defaultBlockState());
            var c = new Context(w,true,true,20);
            assertEquals(block.toString(),block == Blocks.STONE,east(c).cost < COST_INF);
            assertEquals(block.toString(),block == Blocks.STONE,MovementDescend.dynamicFallCost(
                    c,2,80,0,3,0,0,c.get(3,78,0),new MutableMoveResult()));
        }
    }

    @Test public void countsTheApexAgainstTheFallLimit() {
        int prior = settings.maxFallHeightBucket.value;
        try {
            settings.maxFallHeightBucket.value = 11;
            assertEquals(COST_INF,east(new Context(cliff(1,0,10),true,true,20)).cost,0);
            assertTrue(east(new Context(cliff(1,0,9),true,true,20)).cost<COST_INF);
        } finally {
            settings.maxFallHeightBucket.value = prior;
        }
    }
}
