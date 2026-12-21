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
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.CurrentPlan;
import baritone.pathing.neural.StackPlan;
import baritone.pathing.neural.StairPlan;
import baritone.pathing.neural.WaterExit;
import baritone.utils.BlockStateInterface;
import baritone.utils.ToolSet;
import baritone.utils.pathing.BetterWorldBorder;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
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
        int dx = 1, dz, height = 3, distance = 1;
        int rocks, upper, current;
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
            if (y==64 && x>=2 && x<2+current) return Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,6);
            int gap=distance-x*dx-z*dz;
            if (gap>=1 && gap<=7 && ((y==64 ? rocks : y==65 ? upper : 0) & (1<<gap))!=0)
                return Blocks.STONE.defaultBlockState();
            return (y < 64 || x*dx+z*dz >= distance && y < 64+height ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }

        @Override public boolean isLoaded(int x, int z) { return true; }
        @Override public boolean worldContainsLoadedChunk(int x, int z) { return true; }
    }

    private static class Context extends CalculationContext {
        Context(Cliff cliff, boolean full) {
            this(cliff, full, 0);
        }
        private final int blocks;
        Context(Cliff cliff, boolean full, int blocks) {
            super(null, true, null, null, cliff, new ToolSet(null), blocks>0, full, true, 0, 1f, 20, false);
            this.blocks = blocks;
        }
        @Override public int cadenceSpareBlocks() { return blocks; }
    }

    @Test
    public void vaultAcrossGrassAndARecessDoesNotRequireGapParkour() {
        boolean parkour=settings.allowParkour.value, gapPlace=settings.allowParkourPlace.value;
        try {
            settings.allowParkour.value=false;
            settings.allowParkourPlace.value=false;
            var cliff=new Cliff();
            cliff.distance=6;
            cliff.height=2;
            var start=new BetterBlockPos(0,64,0);
            for (var lane:new Cliff[]{cliff.with(6,64,0,Blocks.AIR),new Cliff().with(2,64,0,Blocks.SHORT_GRASS)}) {
                lane.distance=6;
                lane.height=2;
                var move=Moves.STEP_EAST.apply0(new Context(lane,false,32),start);
                assertTrue(move instanceof MovementCadenceStair);
                assertEquals(start.offset(6,2,0),move.getDest());
            }
            cliff.with(6,64,0,Blocks.LAVA);
            assertEquals(start,Moves.STEP_EAST.apply0(new Context(cliff,false,32),start).getDest());
        } finally {
            settings.allowParkour.value=parkour;
            settings.allowParkourPlace.value=gapPlace;
        }
    }

    @Test
    public void currentHopsOnlySpendOnSupportedWiderRunoff() {
        var start=new BetterBlockPos(0,64,0);
        Cliff stream=new Cliff();
        stream.distance=40;
        boolean place=settings.allowPlace.value, flow=settings.allowPlaceInFluidsFlow.value;
        try {
            settings.allowSwimming.value=false;
            settings.allowPlace.value=false;
            for (int width=1; width<=2; width++) {
                stream.current=width;
                var hop=Moves.RUNOFF_EAST.apply0(new Context(stream,false,0),start);
                assertTrue(hop instanceof MovementCurrentHop);
                assertEquals(start.offset(4,0,0),hop.getDest());
            }
            stream.current=5;
            assertEquals(start,Moves.RUNOFF_EAST.apply0(new Context(stream,false,0),start).getDest());
            settings.allowPlace.value=true;
            settings.allowPlaceInFluidsFlow.value=true;
            var kit=new Context(stream,false,32);
            var hop=Moves.RUNOFF_EAST.apply0(kit,start);
            assertTrue(hop instanceof MovementCurrentHop);
            assertEquals(start.offset(8,0,0),hop.getDest());
            assertTrue(hop.calculateCost(kit)<hop.calculateCost(new Context(stream,false,1)));
            var protectedCell=new Context(stream,false,32) {
                @Override public boolean isPlaceProtected(int x,int y,int z) { return x==3; }
            };
            assertEquals(start,Moves.RUNOFF_EAST.apply0(protectedCell,start).getDest());
            settings.allowPlaceInFluidsFlow.value=false;
            assertEquals(start,Moves.RUNOFF_EAST.apply0(kit,start).getDest());
            settings.allowPlaceInFluidsFlow.value=true;
            for (Block bad:new Block[]{Blocks.MAGMA_BLOCK,Blocks.LAVA,Blocks.AIR})
                assertEquals(start,Moves.RUNOFF_EAST.apply0(new Context(stream.with(4,63,0,bad),false,32),start).getDest());
            assertEquals(start,Moves.RUNOFF_EAST.apply0(new Context(stream.with(4,64,0,Blocks.WATER),false,32),start).getDest());
            stream.edit=null;
            stream.current=7;
            assertEquals(start,Moves.RUNOFF_EAST.apply0(new Context(stream,false,32),start).getDest());
            settings.cadenceInteractions.value=false;
            stream.current=1;
            assertEquals(start,Moves.RUNOFF_EAST.apply0(new Context(stream,false,32),start).getDest());
        } finally {
            settings.allowPlace.value=place;
            settings.allowPlaceInFluidsFlow.value=flow;
        }
    }

    @Test
    public void runoffForecastTakesTheShortestDryOptionAndRejectsSources() {
        for (int[] levels:new int[][]{{7},{7,7},{7,6,7},{7,6,5,6,7},{7,6,5,4,3,2,1}}) {
            var plan=new CurrentPlan(levels);
            var hop=plan.choose(.05,.11,levels.length==7);
            assertNotNull(hop);
            assertEquals(levels.length<=2,hop.support()==0);
            assertTrue(hop.land()<=CurrentPlan.destination(levels.length));
        }
        assertNull(new CurrentPlan(new int[]{7,0,6}).choose(.05,.11,false));
        assertNull(new CurrentPlan(new int[]{7,8,6}).choose(.05,.11,false));
        assertNull(new CurrentPlan(new int[]{7,6,5,4,3,2,1}).choose(.05,.11,false));
    }

    @Test
    public void wallSearchSpendsOnlySpareBlocksAndRebuildsTheSameMove() {
        boolean parkour = settings.allowParkour.value, place = settings.allowParkourPlace.value;
        settings.allowParkour.value = settings.allowParkourPlace.value = true;
        try {
            var origin = new BetterBlockPos(0,64,0);
            for (int height : new int[]{3,4}) {
                Cliff cliff = new Cliff();
                cliff.height = height;
                for (int count : new int[]{0, height-1, 32}) {
                    Context c = new Context(cliff,true,count);
                    var out = new MutableMoveResult();
                    Moves.WALL_EAST.apply(c,0,64,0,out);
                    var move = Moves.WALL_EAST.apply0(c,origin);
                    assertEquals(64+height, out.y);
                    assertEquals(count==32, move instanceof MovementCadenceStack);
                    assertEquals(out.cost,move.calculateCost(c),0);
                }
                Context shortKit = new Context(cliff,false,height-2);
                assertFalse(MovementCadenceStack.offer(shortKit,0,64,0,1,0,new MutableMoveResult()));
                Context protectedTop = new Context(cliff,false,32) {
                    @Override public boolean isPlaceProtected(int x,int y,int z) { return y==65; }
                };
                assertFalse(MovementCadenceStack.offer(protectedTop,0,64,0,1,0,new MutableMoveResult()));
                cliff.distance = 3;
                var running = new Context(cliff,false,32);
                var stack = Moves.WALL_EAST.apply0(running,origin);
                assertTrue(stack instanceof MovementCadenceStack);
                assertEquals(new BetterBlockPos(3,64+height,0),stack.getDest());
                assertEquals(new BetterBlockPos(2,64,0),stack.getPositionToPlace());
                var hole = new Context(cliff.with(1,63,0,Blocks.AIR),false,32);
                assertFalse(MovementCadenceStack.offer(hole,0,64,0,1,0,new MutableMoveResult()));
            }
        } finally {
            settings.allowParkour.value = parkour;
            settings.allowParkourPlace.value = place;
        }
    }

    @Test
    public void staircaseRebuildsInAllDirectionsAndRejectsUnsafeRunways() {
        boolean parkour=settings.allowParkour.value, place=settings.allowParkourPlace.value;
        int delay=settings.rightClickSpeed.value;
        settings.allowParkour.value=settings.allowParkourPlace.value=true;
        settings.rightClickSpeed.value=4;
        try {
            var origin=new BetterBlockPos(0,64,0);
            for (Moves move : new Moves[]{Moves.STEP_EAST,Moves.STEP_WEST,Moves.STEP_NORTH,Moves.STEP_SOUTH}) {
                Cliff cliff=new Cliff();
                cliff.distance=10;
                cliff.dx=move.xOffset;
                cliff.dz=move.zOffset;
                Context c=new Context(cliff,false,32);
                var out=new MutableMoveResult();
                move.apply(c,0,64,0,out);
                assertTrue(out.cost<COST_INF);
                var stair=move.apply0(c,origin);
                assertTrue(stair instanceof MovementCadenceStair);
                assertEquals(new BetterBlockPos(10*cliff.dx,67,10*cliff.dz),stair.getDest());
                assertEquals(out.cost,stair.calculateCost(c),0);
                assertTrue(stair.getValidPositions().contains(new BetterBlockPos(5*cliff.dx,66,5*cliff.dz)));
                assertFalse(move.apply0(new Context(cliff,false,2),origin) instanceof MovementCadenceStair);
                var protectedTop=new Context(cliff,false,32) {
                    @Override public boolean isPlaceProtected(int x,int y,int z) { return y==65; }
                };
                assertFalse(move.apply0(protectedTop,origin) instanceof MovementCadenceStair);
                cliff.with(5*cliff.dx,63,5*cliff.dz,Blocks.AIR);
                assertFalse(move.apply0(new Context(cliff,false,32),origin) instanceof MovementCadenceStair);
                cliff.with(8*cliff.dx,68,8*cliff.dz,Blocks.STONE);
                assertFalse(move.apply0(new Context(cliff,false,32),origin) instanceof MovementCadenceStair);
            }
            Cliff cliff=new Cliff();
            cliff.distance=10;
            settings.rightClickSpeed.value=5;
            assertFalse(Moves.STEP_EAST.apply0(new Context(cliff,false,32),origin) instanceof MovementCadenceStair);
        } finally {
            settings.allowParkour.value=parkour;
            settings.allowParkourPlace.value=place;
            settings.rightClickSpeed.value=delay;
        }
    }

    @Test
    public void runningClimbsUseTheExistingTerrainAndRebuildShortLandings() {
        boolean parkour=settings.allowParkour.value, place=settings.allowParkourPlace.value;
        settings.allowParkour.value=settings.allowParkourPlace.value=true;
        try {
            var start=new BetterBlockPos(0,64,0);
            for (Moves move : new Moves[]{Moves.STEP_WEST,Moves.STEP_SOUTH}) {
                for (int length=5;length<=10;length++) {
                    Cliff cliff=new Cliff();
                    cliff.dx=move.xOffset;
                    cliff.dz=move.zOffset;
                    cliff.distance=length;
                    cliff.height=length>=8 ? 3 : 2;
                    int inset=length<3*cliff.height ? 1 : 0;
                    if (cliff.height==3) cliff.rocks=(1<<(7-inset))|(1<<(4-inset));
                    Context c=new Context(cliff,false,1);
                    var climb=move.apply0(c,start);
                    assertTrue(climb instanceof MovementCadenceStair);
                    assertEquals(start.offset((length+inset)*cliff.dx,cliff.height,(length+inset)*cliff.dz),climb.getDest());
                    assertTrue(climb.calculateCost(c)<COST_INF);
                    if (cliff.height==3) {
                        int cap=length-4+inset;
                        assertEquals(start.offset(cap*cliff.dx,1,cap*cliff.dz),climb.getPositionToPlace());
                        Context veto=new Context(cliff,false,1) {
                            @Override public boolean isPlaceProtected(int x,int y,int z) { return y==65; }
                        };
                        assertFalse(move.apply0(veto,start) instanceof MovementCadenceStair);
                    }
                }
            }
            Cliff cramped=new Cliff();
            cramped.distance=10;
            cramped.rocks=(1<<6)|(1<<4);
            assertFalse(Moves.STEP_EAST.apply0(new Context(cramped,false,32),start) instanceof MovementCadenceStair);
        } finally {
            settings.allowParkour.value=parkour;
            settings.allowParkourPlace.value=place;
        }
    }

    @Test
    public void priceAndRebuildTheActualShelfAndSkipNaturalClicks() throws Exception {
        try (var file=getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stair.bin")) {
            var actor=CadenceModel.readStair(file).new Session();
            var start=new BetterBlockPos(0,64,0);
            for (int[] profile : new int[][]{{8,8,1},{30,0,2},{126,0,1},{126,14,0}}) {
                Cliff cliff=new Cliff();
                cliff.distance=10;
                cliff.rocks=profile[0];
                cliff.upper=profile[1];
                var lane=new StairPlan.Terrain(3,0,cliff.rocks,0,cliff.upper);
                int action=new StairPlan().choose(actor,lane,9.5,0);
                assertTrue(action>=0);
                assertEquals(profile[2],lane.needed());
                int clicks=0;
                for (int i=lane.next(action,0);i<3;i=lane.next(action,i+1)) clicks++;
                assertEquals(profile[2],clicks);
                var c=new Context(cliff,false,Math.max(1,clicks));
                var climb=Moves.STEP_EAST.apply0(c,start);
                assertTrue(climb instanceof MovementCadenceStair);
                assertEquals(start.offset(10,3,0),climb.getDest());
                assertEquals(clicks==0,climb.getPositionToPlace()==null);
                assertTrue(climb.calculateCost(c)<COST_INF);
                if (clicks>1) assertFalse(Moves.STEP_EAST.apply0(new Context(cliff,false,1),start)
                        instanceof MovementCadenceStair);
                cliff.with(4,64,0,Blocks.LAVA);
                assertFalse(Moves.STEP_EAST.apply0(new Context(cliff,false,32),start)
                        instanceof MovementCadenceStair);
            }
        }
    }

    @Test
    public void staircaseLinesUpFromEitherSideWithoutStopping() {
        for (int sign : new int[]{-1,1}) {
            double side=sign*0.4385, lateral=sign*0.118, forward=0, distance=9.5;
            int ticks=0;
            while ((Math.abs(side)>0.3 || Math.abs(lateral)>0.04) && ++ticks<=5) {
                double angle=Math.toRadians(StairPlan.turn(side,lateral));
                lateral+=Math.sin(angle)*0.1274;
                forward+=Math.cos(angle)*0.1274;
                assertTrue(Math.hypot(lateral,forward)>0.18);
                side-=lateral;
                distance-=forward;
                lateral*=0.546;
                forward*=0.546;
            }
            assertTrue(ticks<=5);
            assertTrue(distance>=8.7);
            assertTrue(Math.abs(side)<0.2);
        }
    }

    @Test
    public void linkedVaultSelectsALaunchThatCanUseBothRocks() throws Exception {
        try (var file=getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stair.bin")) {
            var actor=CadenceModel.readStair(file).new Session();
            var plan=new StairPlan();
            var vault=new StairPlan.Terrain(2,0,0);
            var rocks=new StairPlan.Terrain(3,0,(1<<7)|(1<<4));
            // Measured entry from linkrock. Five strides before the first jump
            // land too deep for the second rock. Four preserve both takeoffs.
            int choice=plan.choose(actor,vault,6.85212,.16118,rocks,10);
            assertTrue(choice>=0);
            assertEquals(4,StairPlan.launch(choice));
            assertTrue(Double.isFinite(plan.score(vault,6.85212,.16118,choice)));
        }
    }

    @Test
    public void shortTurnsReachAValidTakeoffWithoutWaitingAtTheWall() throws Exception {
        try (var file=getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stair.bin")) {
            var actor=CadenceModel.readStair(file).new Session();
            var plan=new StairPlan();
            // Sideways arrival measured in the Survival bend run.
            for (int sign : new int[]{-1,1}) {
                double side=.2504*sign, lateral=.153*sign;
                double angle=Math.toRadians(StairPlan.shortTurn(side,lateral));
                lateral+=.1274*Math.sin(angle);
                double forward=.1274*Math.cos(angle);
                assertTrue(Math.abs(side-lateral)<.3 && Math.abs(lateral*.546)<.04);
                for (int run : new int[]{5,6,8,9}) {
                    var lane=new StairPlan.Terrain(run<8 ? 2 : 3,run==5 || run==8 ? 1 : 0,0);
                    assertTrue(plan.choose(actor,lane,run-.5-forward,forward*.546)>=0);
                }
                // Reproduce the end of a wall beside the five-cell runway.
                side=.409*sign;
                lateral=.153*sign;
                double distance=4.5;
                forward=0;
                for (int tick=0;tick<2;tick++) {
                    angle=Math.toRadians(StairPlan.shortTurn(side,lateral));
                    lateral+=.1274*Math.sin(angle);
                    forward+=.1274*Math.cos(angle);
                    distance-=forward;
                    if (distance<4.3) assertTrue(Math.abs(side)<.2);
                    side-=lateral;
                    lateral*=.546;
                    forward*=.546;
                }
                assertTrue(Math.abs(side)<.2 && Math.abs(lateral)<.04);
                assertTrue(plan.choose(actor,new StairPlan.Terrain(2,1,0),distance,forward)>=0);
            }
        }
    }

    @Test
    public void staircasePolicyChecksBothClicksBeforeItCommits() throws Exception {
        try (var data=getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stair.bin")) {
            var actor=CadenceModel.readStair(data).new Session();
            var plan=new StairPlan();
            var flat=new StairPlan.Terrain(3,0,0);
            for (double distance : new double[]{9.1,9.5,9.95}) {
                for (double speed : new double[]{0,0.15,0.25}) {
                    int choice=plan.choose(actor,flat,distance,speed);
                    assertTrue(choice>=0);
                    assertTrue(StairPlan.single(choice)-StairPlan.pair(choice)>=2);
                    assertTrue(Double.isFinite(plan.score(flat,distance,speed,choice)));
                }
            }
            assertEquals(-1,plan.choose(actor,flat,5,0.15));
            assertEquals(-1,plan.choose(actor,flat,9.5,0.45));
        }
    }

    @Test
    public void stackPolicyHandlesBothHeightsAndRejectsDrift() throws Exception {
        try (var file = getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-2-Stack.bin")) {
            var actor = CadenceModel.readStack(file).new Session();
            var plan = new StackPlan();
            for (int height : new int[]{3,4}) {
                int action = plan.choose(actor,0.7,0.15,height);
                assertTrue(action>=0);
                assertTrue(Double.isFinite(plan.score(0.7,0.15,height,action)));
                int running = plan.choose(actor,2.85,0.15,height);
                assertTrue(running>=0);
                assertNotEquals(action,running);
                assertEquals(-1,plan.choose(actor,3.3,0.15,height));
            }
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
