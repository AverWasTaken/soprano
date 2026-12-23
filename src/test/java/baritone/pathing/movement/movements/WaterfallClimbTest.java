/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.neural.Body;
import baritone.pathing.neural.Keys;
import baritone.pathing.neural.Material;
import baritone.pathing.neural.MotionSim;
import baritone.pathing.neural.MotionWorld;
import baritone.pathing.sim.BoxList;
import baritone.utils.BlockStateInterface;
import baritone.utils.ToolSet;
import baritone.utils.pathing.BetterWorldBorder;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

// pours real buckets down real looking cliffs, then swims up them with the same keys the movement holds
public class WaterfallClimbTest {
    private static final int[][] SIDES = {{1,0},{-1,0},{0,1},{0,-1}};
    private final Map<Settings.Setting<Boolean>, Boolean> restore = new HashMap<>();
    private Settings settings;

    @Before public void setup() {
        ItemFixture.boot();
        settings = BaritoneAPI.getSettings();
        for (var option : List.of(settings.cadenceMovement, settings.cadenceInteractions, settings.sprintInWater,
                settings.allowSprint, settings.allowSwimming, settings.fastMode, settings.considerPotionEffects)) {
            restore.put(option,option.value);
            option.value = option == settings.cadenceMovement || option == settings.sprintInWater || option == settings.allowSprint
                    || option == settings.allowSwimming;
        }
    }

    @After public void cleanup() {
        restore.forEach((option, value) -> option.value = value);
    }

    /** Stone, air and water that spreads by the vanilla rules. */
    static final class Creek extends BlockStateInterface implements MotionWorld {
        // -1 stone, 0..15 a water level, missing is air
        final Map<Long, Integer> cells = new HashMap<>();
        final ArrayDeque<BlockPos> ticks = new ArrayDeque<>();

        Creek() {
            super(new BetterWorldBorder(new WorldBorder()), -64, 384);
        }

        void stone(int x, int y, int z) {
            cells.put(BlockPos.asLong(x,y,z),-1);
        }

        private Integer cell(int x, int y, int z) {
            return cells.get(BlockPos.asLong(x,y,z));
        }

        private boolean stone(BlockPos p) {
            return Integer.valueOf(-1).equals(cells.get(p.asLong()));
        }

        private int level(BlockPos p) {
            Integer l = cells.get(p.asLong());
            return l == null ? -1 : l;
        }

        private static int amount(int level) {
            return level < 0 ? 0 : level == 0 || level >= 8 ? 8 : 8-level;
        }

        // FlowingFluid.getNewLiquid
        private int wanted(BlockPos p) {
            int most = 0, sources = 0;
            for (int[] d : SIDES) {
                int l = level(p.offset(d[0],0,d[1]));
                if (l == 0) sources++;
                most = Math.max(most,amount(l));
            }
            if (sources >= 2 && (stone(p.below()) || level(p.below()) == 0)) return 0;
            if (level(p.above()) >= 0) return 8;
            return most-1 <= 0 ? -1 : 8-(most-1);
        }

        private void put(BlockPos p, int level) {
            if (level < 0) cells.remove(p.asLong());
            else cells.put(p.asLong(),level);
            ticks.add(p);
            ticks.add(p.above());
            for (int[] d : SIDES) ticks.add(p.offset(d[0],0,d[1]));
        }

        private int slope(BlockPos p, int depth, int[] from) {
            int best = 1000;
            for (int[] d : SIDES) {
                BlockPos q = p.offset(d[0],0,d[1]);
                if (d[0] == -from[0] && d[1] == -from[1] || stone(q) || level(q) == 0) continue;
                if (!stone(q.below())) return depth;
                if (depth < 4) best = Math.min(best,slope(q,depth+1,d));
            }
            return best;
        }

        Creek pour(int x, int y, int z) {
            put(new BlockPos(x,y,z),0);
            int budget = 2_000_000;
            while (!ticks.isEmpty() && budget-- > 0) {
                BlockPos p = ticks.poll();
                int l = level(p);
                if (l < 0) continue;
                if (l != 0) {
                    int now = wanted(p);
                    if (now != l) {
                        put(p,now);
                        if (now < 0) continue;
                        l = now;
                    }
                }
                BlockPos under = p.below();
                if (!stone(under) && level(under) < 0) {
                    put(under,8);
                    continue;
                }
                boolean hole = !stone(under);
                if (l != 0 && hole || (l >= 8 ? 7 : amount(l)-1) <= 0) continue;
                int best = 1000;
                Map<BlockPos, Integer> spread = new HashMap<>();
                for (int[] d : SIDES) {
                    BlockPos q = p.offset(d[0],0,d[1]);
                    if (stone(q) || level(q) == 0) continue;
                    int run = !stone(q.below()) ? 0 : slope(q,1,d);
                    if (run < best) spread.clear();
                    if (run <= best) {
                        spread.put(q,wanted(q));
                        best = run;
                    }
                }
                spread.forEach((q, n) -> {
                    if (level(q) < 0 && n >= 0) put(q,n);
                });
            }
            assertTrue("still flowing",ticks.isEmpty());
            return this;
        }

        @Override protected BlockState getUncached(int x, int y, int z) {
            Integer l = cell(x,y-64,z);
            return l == null ? Blocks.AIR.defaultBlockState() : l < 0 ? Blocks.STONE.defaultBlockState()
                    : Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,l);
        }

        @Override public boolean isLoaded(int x, int z) { return true; }
        @Override public boolean worldContainsLoadedChunk(int x, int z) { return true; }

        @Override public Material at(int x, int y, int z) {
            Integer l = cell(x,y,z);
            return l == null ? Material.AIR : l < 0 ? Material.STONE : Material.WATER;
        }

        @Override public int liquidState(int x, int y, int z) {
            return cell(x,y,z);
        }

        @Override public void boxes(int x, int y, int z, BoxList out) {
            if (at(x,y,z) == Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static CalculationContext context(Creek w) {
        return new CalculationContext(null,true,null,null,w,new ToolSet(null) {
            @Override public double getStrVsBlock(BlockState state) { return 0.1; }
        },true,false,true,0,1.0f,20.0,false) {};
    }

    /** The top of the ground at each step into the cliff, from x=-16. The last one runs on as the plateau. */
    private static Creek cliff(int... tops) {
        Creek w = new Creek();
        for (int i = -16; i < tops.length+20; i++) {
            int top = i < 0 ? 64 : tops[Math.min(i,tops.length-1)];
            for (int z = -16; z <= 16; z++) for (int y = 60; y < top; y++) w.stone(i,y,z);
        }
        return w;
    }

    private static int[] wall(int top) {
        return new int[]{top};
    }

    private record Climb(int ticks, int gasp, double cost, BetterBlockPos dest) {}

    private static MovementWaterfall.Route route(Creek w, int x, int y, int z, int dx, int dz) {
        return MovementWaterfall.find(context(w),x,y,z,dx,dz);
    }

    private Climb climb(Creek w, MovementWaterfall.Route r, boolean swimSetting) {
        return climb(w,r,swimSetting,0,0);
    }

    // back and speed are how we were walking when the movement took over
    private Climb climb(Creek w, MovementWaterfall.Route r, boolean swimSetting, double back, double speed) {
        assertNotNull("no route",r);
        BetterBlockPos src = r.cells().get(0), dest = r.dest();
        Body b = new Body();
        b.x = src.x+0.5-back;
        b.vx = speed;
        b.y = src.y;
        b.z = src.z+0.5;
        b.ground = w.at(src.x,src.y-1,src.z) == Material.STONE;
        MotionSim sim = new MotionSim(w);
        sim.reset(b);
        int at = 0, under = 0, gasp = 0;
        for (int t = 0; t < 900; t++) {
            int fx = (int)Math.floor(b.x), fy = (int)Math.floor(b.y+0.1251), fz = (int)Math.floor(b.z);
            if (b.ground && fy == dest.y && (fx == dest.x && fz == dest.z || fx == dest.x+r.dx() && fz == dest.z+r.dz()))
                return new Climb(t,gasp,r.cost(),dest);
            at = r.locate(b.x,b.y,b.z,at);
            double depth = dest.y-b.y;
            double pastLip = (b.x-dest.x-0.5)*r.dx()+(b.z-dest.z-0.5)*r.dz()+0.5;
            boolean landed = at >= r.cells().size()-1;
            var k = MovementWaterfall.steer(r,at,b.y,p -> w.at(p.getX(),p.getY(),p.getZ()) == Material.STONE,
                    p -> w.at(p.getX(),p.getY(),p.getZ()) == Material.WATER);
            double ax = landed ? dest.x+0.5 : k.x(), az = landed ? dest.z+0.5 : k.z();
            boolean sprint = depth > 0 || !landed && k.wet();
            if (b.water) b.sprint = sprint;
            if (swimSetting && b.water && sprint) b.swim = true; // MixinEntity
            float yaw = (float)Math.toDegrees(Math.atan2(-(ax-b.x),az-b.z));
            sim.step(new Keys(!landed || pastLip < .25 || b.ground ? 1 : 0,0,b.water && !landed && k.jump(),sprint,false,
                    yaw,!landed && k.climb() ? -80 : 0));
            int eye = (int)Math.floor(b.y+(b.height == 0.6f ? 0.4 : 1.62));
            under = w.at((int)Math.floor(b.x),eye,(int)Math.floor(b.z)) == Material.WATER ? under+1 : 0;
            gasp = Math.max(gasp,under);
            if (Boolean.getBoolean("creek")) System.out.printf("%d %.2f %.2f %.2f v %.2f %.2f %.2f at=%d swim=%b%n",t,b.x,b.y,b.z,b.vx,b.vy,b.vz,at,b.swim);
        }
        fail("never got out, stuck at "+b.x+" "+b.y+" "+b.z+" cell "+at+" of "+r.cells());
        return null;
    }

    // the dry cell somebody walking up to the cliff would step in from
    private static MovementWaterfall.Route fromTheFront(Creek w) {
        for (int x = -1; x >= -14; x--) {
            if (w.cell(x,64,0) != null) continue;
            var r = route(w,x,64,0,1,0);
            if (r != null) return r;
        }
        return null;
    }

    private void climbs(String name, Creek w, int top) {
        var r = fromTheFront(w);
        assertNotNull(name,r);
        assertEquals(name,top,r.dest().y);
        assertNull(name+" lands in the current",w.cell(r.dest().x,top,r.dest().z));
        // swimming allowed, or only cadence interactions. where the bobbing leaves us when we
        // reach the column depends on how we walked in, so walk in a few different ways
        for (boolean swim : new boolean[]{true,false}) for (double back : new double[]{-0.4,-0.2,0,0.2,0.4}) for (double speed : new double[]{0,0.13,0.25}) {
            Climb c = climb(w,r,swim,back,speed);
            assertTrue(name+" "+swim+" "+back+" "+speed+" "+c,c.gasp < 230 && c.ticks < c.cost+60);
        }
    }

    @Test public void swimsUpASheerWallFromWhereverTheBucketWent() {
        for (int h : new int[]{3,8,24,48,64}) {
            int top = 64+h;
            climbs("on the lip "+h,cliff(wall(top)).pour(0,top,0),top);
            climbs("against the face "+h,cliff(wall(top)).pour(-1,top-1,0),top);
            climbs("over the edge "+h,cliff(wall(top)).pour(-1,top,0),top);
            for (int back : new int[]{1,2,4,6}) climbs("back "+back+" from the lip "+h,cliff(wall(top)).pour(back,top,0),top);
        }
        assertNull(fromTheFront(cliff(wall(129)).pour(0,129,0)));
    }

    @Test public void leavesTheFrontColumnForTheOneOnTheWall() {
        Creek w = cliff(wall(92)).pour(-1,92,0);
        var r = fromTheFront(w);
        int front = r.cells().indexOf(new BetterBlockPos(-2,64,0));
        assertTrue(front > 0);
        for (double y : new double[]{64,65.7,71,85}) {
            // already lifted off the bed, last seen one cell earlier
            int at = r.locate(-1.5,y,0.5,front-1);
            assertEquals(front,at);
            var k = MovementWaterfall.steer(r,at,y,p -> w.at(p.getX(),p.getY(),p.getZ()) == Material.STONE,
                    p -> w.at(p.getX(),p.getY(),p.getZ()) == Material.WATER);
            assertEquals(-0.5,k.x(),0);
            assertEquals(0.5,k.z(),0);
        }
    }

    @Test public void followsTheWaterOverLedges() {
        climbs("one wide",cliff(70,76,82).pour(2,82,0),82);
        climbs("two wide",cliff(70,70,76,76,84).pour(4,84,0),84);
        climbs("mixed",cliff(67,72,72,73,80,80,80,92).pour(8,92,0),92);
        climbs("hillside",cliff(65,66,68,69,71,72,75).pour(6,75,0),75);
    }

    @Test public void stopsAtALedgeInTheMiddleIfThatIsWhereWeAreGoing() {
        Creek w = cliff(70,70,76,76,84).pour(4,84,0);
        var top = fromTheFront(w);
        BetterBlockPos at = top.cells().get(0);
        var first = route(w,at.x,64,0,-1,0);
        assertNotNull(first);
        assertEquals(70,first.dest().y);
        assertNull(w.cell(first.dest().x,70,first.dest().z));
        climb(w,first,true);
        // and the next one up is a move from there
        boolean next = false;
        for (int[] d : SIDES) {
            var r = route(w,first.dest().x,70,first.dest().z,d[0],d[1]);
            if (r == null || r.dest().y != 76) continue;
            climb(w,r,true);
            next = true;
        }
        assertTrue(next);
    }

    @Test public void walksToTheExitWhenTheCurrentDropsUsBesideIt() {
        for (int h : new int[]{3,8}) for (int back : new int[]{0,1,5}) for (int z = -2; z <= 2; z++) {
            Creek w = cliff(wall(64+h)).pour(back,64+h,0);
            for (int x = -1; x >= -14; x--) {
                if (w.cell(x,64,z) != null) continue;
                var r = route(w,x,64,z,1,0);
                if (r == null) continue;
                for (double off : new double[]{-0.4,-0.2,0,0.2,0.4}) climb(w,r,true,off,0.13);
                break;
            }
        }
    }

    @Test public void doesNotNeedAWallTheWholeWayUp() {
        Creek w = cliff(wall(84));
        for (int y = 70; y < 73; y++) for (int z = -1; z <= 1; z++) w.cells.remove(BlockPos.asLong(0,y,z));
        climbs("hole in the wall",w.pour(0,84,0),84);
    }

    @Test public void startsAnywhereInTheRunoffOrTheColumn() {
        Creek w = cliff(wall(84)).pour(1,84,0);
        for (int[] at : new int[][]{{-3,64,0},{-2,64,3},{-1,64,-4},{-1,64,0},{-1,70,0},{-1,82,0},{-1,83,0},{-1,84,0}}) {
            var r = route(w,at[0],at[1],at[2],1,0);
            assertNotNull(at[0]+" "+at[1]+" "+at[2],r);
            assertEquals(84,r.dest().y);
            for (boolean swim : new boolean[]{true,false}) climb(w,r,swim);
        }
        // walking in from the side, along the foot of the wall
        climb(w,route(w,-1,64,8,0,-1),false);
    }

    @Test public void leavesStillWaterAndDrainingWaterAlone() {
        Creek w = cliff(wall(72));
        for (int y = 64; y < 72; y++) for (int x = -9; x < 0; x++) for (int z = -5; z <= 5; z++) w.cells.put(BlockPos.asLong(x,y,z),0);
        assertNull(fromTheFront(w));
        assertNull(route(w,-9,64,0,1,0));
        w = cliff(wall(72)).pour(-1,71,0);
        w.cells.put(BlockPos.asLong(-1,71,0),8);
        for (int[] d : SIDES) if (!(d[0] == 1)) w.cells.remove(BlockPos.asLong(-1+d[0],71,d[1]));
        assertNull(fromTheFront(w));
    }
}
