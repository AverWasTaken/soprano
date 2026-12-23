package baritone.pathing.calc;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.altoclef.AltoClefSettings;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Moves;
import baritone.pathing.movement.movements.MovementCadenceJump;
import baritone.pathing.movement.movements.MovementCadenceWade;
import baritone.utils.BlockStateInterface;
import baritone.utils.ToolSet;
import baritone.utils.pathing.Favoring;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

// the two search shortcuts: the moves that can't say yes get skipped (must give the same search, node for node) and the
// walk-through rules get remembered per block (must give the same path for a rule that doesn't change, and ask far less).
// same harness (and the same skip when the shadow BaritoneAPI isn't there) as VineLogPathTest
public class PathPerfTest {
    private static final int FLOOR = 63;

    private Settings settings;
    private boolean parkour, climb, neos, momentum, potions, chat, cadence, diagonal;

    @Before
    public void setUp() {
        ItemFixture.boot();
        try {
            settings = BaritoneAPI.getSettings();
        } catch (Throwable t) {
            Assume.assumeNoException("needs the shadow BaritoneAPI from the bench harness", t);
        }
        parkour = settings.allowParkour.value;
        cadence = settings.cadenceMovement.value;
        diagonal = settings.sprintJumpingDiagonals.value;
        settings.cadenceMovement.value = false;
        climb = settings.allowClimbJumps.value;
        neos = settings.allowNeos.value;
        momentum = settings.allowMomentumJumps.value;
        potions = settings.considerPotionEffects.value;
        chat = settings.chatDebug.value;
        settings.considerPotionEffects.value = false;
        settings.chatDebug.value = false;
    }

    @After
    public void tearDown() {
        if (settings == null) {
            return;
        }
        settings.allowParkour.value = parkour;
        settings.cadenceMovement.value = cadence;
        settings.sprintJumpingDiagonals.value = diagonal;
        settings.allowClimbJumps.value = climb;
        settings.allowNeos.value = neos;
        settings.allowMomentumJumps.value = momentum;
        settings.considerPotionEffects.value = potions;
        settings.chatDebug.value = chat;
        AltoClefSettings.getInstance().getForceAvoidWalkThroughPredicates().clear();
    }

    private static final class Ctx extends CalculationContext {
        Ctx(BlockStateInterface bsi, boolean canSprint) {
            super(null, true, null, null, bsi, new ToolSet(null) {
                @Override
                public double getStrVsBlock(BlockState state) {
                    float hardness = state.getBlock().defaultDestroyTime();
                    return hardness < 0 ? -1 : hardness == 0 ? 1 : 8.0 / (hardness * 30);
                }
            }, true, false, canSprint, 0, 1.0f, 20.0, false);
        }
    }

    // a stone floor with a two wide trench across it and a few walls, so there is something for every kind of move to chew on
    private static VineLogPathTest.MapWorld world() {
        VineLogPathTest.MapWorld w = new VineLogPathTest.MapWorld();
        for (int x = -16; x <= 16; x++) {
            for (int z = -16; z <= 16; z++) {
                if (z == 4 || z == 5) {
                    continue; // the trench, nothing under it
                }
                w.set(x, FLOOR, z, Blocks.STONE.defaultBlockState());
            }
        }
        for (int x = -6; x <= 6; x++) {
            w.set(x, FLOOR + 1, -3, Blocks.STONE.defaultBlockState());
            w.set(x, FLOOR + 2, -3, Blocks.STONE.defaultBlockState());
        }
        // something to climb
        for (int y = FLOOR + 1; y <= FLOOR + 4; y++) {
            w.set(8, y, 0, Blocks.STONE.defaultBlockState());
        }
        return w;
    }

    private static final class Run {
        final Optional<IPath> path;
        final int nodes, moves;

        Run(Optional<IPath> path, int nodes, int moves) {
            this.path = path;
            this.nodes = nodes;
            this.moves = moves;
        }

        List<BetterBlockPos> positions() {
            return path.map(IPath::positions).orElse(List.of());
        }
    }

    private static Run search(CalculationContext ctx, Goal goal, Moves[] override, boolean claim) {
        BetterBlockPos start = new BetterBlockPos(0, FLOOR + 1, -8);
        AStarPathFinder pf = new AStarPathFinder(start, start.x, start.y, start.z, goal, new Favoring(null, ctx), ctx);
        pf.movesOverride = override;
        Optional<IPath> p;
        try {
            if (claim) {
                ctx.claimSearchCaches();
            }
            p = pf.calculate0(5000, 5000);
        } finally {
            if (claim) {
                ctx.releaseSearchCaches();
            }
        }
        return new Run(p, pf.numNodesConsidered, pf.numMovementsConsidered);
    }

    private void flags(boolean parkourOn, boolean neosOn, boolean momentumOn, boolean climbOn) {
        settings.allowParkour.value = parkourOn;
        settings.allowNeos.value = neosOn;
        settings.allowMomentumJumps.value = momentumOn;
        settings.allowClimbJumps.value = climbOn;
    }

    private void sameSearch(boolean parkourOn, boolean neosOn, boolean momentumOn, boolean climbOn, boolean canSprint, int expectedMoves) {
        flags(parkourOn, neosOn, momentumOn, climbOn);
        VineLogPathTest.MapWorld w = world();
        // across the trench, over the walls
        Goal goal = new GoalBlock(2, FLOOR + 1, 12);
        CalculationContext ctx = new Ctx(w, canSprint);
        Moves[] live = Moves.live(ctx);
        assertEquals("live move count for parkour=" + parkourOn + " neo=" + neosOn + " momentum=" + momentumOn
                + " climb=" + climbOn + " sprint=" + canSprint, expectedMoves, live.length);
        Run full = search(new Ctx(w, canSprint), goal, Moves.values(), true);
        Run cut = search(new Ctx(w, canSprint), goal, null, true);
        assertTrue("the world has a way across", full.path.isPresent());
        assertEquals(full.positions(), cut.positions());
        assertEquals(full.nodes, cut.nodes);
        assertTrue(cut.moves <= full.moves);
        System.out.println("PERFCOUNT moves parkour=" + parkourOn + " neo=" + neosOn + " momentum=" + momentumOn + " climb=" + climbOn
                + " sprint=" + canSprint + " nodes=" + full.nodes + "/" + cut.nodes + " applies=" + full.moves + "->" + cut.moves);
        if (expectedMoves < Moves.values().length) {
            assertTrue("skipped moves are skipped", cut.moves < full.moves);
        }
    }

    @Test
    public void cadenceFordsRequireABedDryHeadroomAndWadePermission() {
        flags(false,false,false,false);
        VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
        int y=FLOOR+1;
        for (int z=-8;z<=0;z++) {
            w.set(0,y-1,z,Blocks.STONE.defaultBlockState());
            if (z>-8 && z<0) w.set(0,y,z,Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,z+8));
        }
        Ctx disabled=new Ctx(w,true);
        assertTrue(java.util.Arrays.stream(Moves.live(disabled)).noneMatch(m->m.ford));
        MutableMoveResult blocked=new MutableMoveResult();
        Moves.FORD_SOUTH.apply(disabled,0,y,-8,blocked);
        assertTrue(blocked.cost>=1e6);
        settings.cadenceMovement.value=true;
        Ctx active=new Ctx(w,true);
        assertEquals(4,java.util.Arrays.stream(Moves.live(active)).filter(m->m.ford).count());
        IPath path=search(active,new GoalBlock(0,y,0),null,true).path.orElseThrow().postProcess();
        assertEquals(new BetterBlockPos(0,y,0),path.positions().getLast());
        assertEquals(8,path.movements().size());
        assertTrue(path.movements().stream().allMatch(m->m instanceof MovementCadenceWade));
        MutableMoveResult against=new MutableMoveResult();
        Moves.FORD_NORTH.apply(active,0,y,-5,against);
        assertTrue(against.cost>=1e6);
        for (var state:List.of(Blocks.WATER.defaultBlockState(),
                Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,8),
                Blocks.BUBBLE_COLUMN.defaultBlockState(),Blocks.LAVA.defaultBlockState())) {
            w.set(0,y,-7,state);
            MutableMoveResult probe=new MutableMoveResult();
            Moves.FORD_SOUTH.apply(new Ctx(w,true),0,y,-8,probe);
            assertTrue(probe.cost>=1e6);
        }
        w.set(0,y,-7,Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL,1));
        for (var hazard:List.of(Blocks.MAGMA_BLOCK,Blocks.AIR,Blocks.WATER,Blocks.OAK_FENCE,Blocks.POWDER_SNOW)) {
            w.set(0,y-1,-7,hazard.defaultBlockState());
            MutableMoveResult probe=new MutableMoveResult();
            Moves.FORD_SOUTH.apply(new Ctx(w,true),0,y,-8,probe);
            assertTrue(probe.cost>=1e6);
        }
        w.set(0,y-1,-7,Blocks.STONE.defaultBlockState());
        w.set(0,y+1,-7,Blocks.STONE.defaultBlockState());
        MutableMoveResult low=new MutableMoveResult();
        Moves.FORD_SOUTH.apply(new Ctx(w,true),0,y,-8,low);
        assertTrue(low.cost>=1e6);
    }

    @Test
    public void cadencePostEdgesRespectTheSameParkourPermissions() {
        flags(true, false, false, false);
        VineLogPathTest.MapWorld w = new VineLogPathTest.MapWorld();
        w.set(0,FLOOR,-8,Blocks.STONE.defaultBlockState());
        w.set(0,FLOOR,-6,Blocks.OAK_FENCE.defaultBlockState());
        w.set(1,FLOOR,-4,Blocks.GLASS_PANE.defaultBlockState());
        w.set(1,FLOOR,-1,Blocks.COBBLESTONE_WALL.defaultBlockState());
        w.set(1,FLOOR,1,Blocks.STONE.defaultBlockState());
        settings.sprintJumpingDiagonals.value = true;
        Ctx disabled = new Ctx(w,true);
        settings.cadenceMovement.value = true;
        Ctx active = new Ctx(w,true);
        Ctx hungry = new Ctx(w,false);
        settings.sprintJumpingDiagonals.value = false;
        Ctx axial = new Ctx(w,true);
        settings.allowParkour.value = false;
        Ctx walking = new Ctx(w,true);
        for (CalculationContext c : List.of(disabled,hungry,walking)) {
            assertTrue(java.util.Arrays.stream(Moves.live(c)).noneMatch(m -> m.cadence));
            MutableMoveResult out = new MutableMoveResult();
            Moves.CADENCE_S1.apply(c,0,FLOOR+1,-8,out);
            assertTrue(out.cost >= 1e6);
        }
        assertEquals(4, java.util.Arrays.stream(Moves.live(axial)).filter(m -> m.cadence).count());
        assertEquals(32, java.util.Arrays.stream(Moves.live(active)).filter(m -> m.cadence).count());
        Run r=search(active,new GoalBlock(1,FLOOR+1,1),null,true);
        assertTrue(r.positions().contains(new BetterBlockPos(0,FLOOR+1,-6)));
        assertTrue(r.positions().contains(new BetterBlockPos(1,FLOOR+1,-4)));
        assertEquals(new BetterBlockPos(1,FLOOR+1,1), r.positions().getLast());
        for (var hazard:List.of(Blocks.LAVA,Blocks.COBWEB,Blocks.WATER)) {
            w.set(0,FLOOR,-7,hazard.defaultBlockState());
            MutableMoveResult out = new MutableMoveResult();
            Moves.CADENCE_S1.apply(active,0,FLOOR+1,-8,out);
            assertTrue(out.cost>=1e6);
        }
    }

    @Test
    public void iceTakeoffCarriesThroughThePlannerToAPost() {
        flags(true,false,false,false);
        settings.cadenceMovement.value=true;
        for (var ice:List.of(Blocks.ICE,Blocks.PACKED_ICE,Blocks.BLUE_ICE)) {
            VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
            w.set(0,FLOOR,-8,ice.defaultBlockState());
            // Two 3-block jumps. A single 4-block jump could skip the pane.
            w.set(0,FLOOR,-5,Blocks.GLASS_PANE.defaultBlockState());
            w.set(0,FLOOR,-2,ice.defaultBlockState());
            IPath path=search(new Ctx(w,true),new GoalBlock(0,FLOOR+1,-2),null,true)
                    .path.orElseThrow().postProcess();
            assertEquals(new BetterBlockPos(0,FLOOR+1,-2),path.positions().getLast());
            assertEquals(new BetterBlockPos(0,FLOOR+1,-5),path.positions().get(1));
            assertEquals(2,path.movements().size());
            assertTrue(path.movements().stream().allMatch(m->m instanceof MovementCadenceJump));
        }
    }

    @Test
    public void descendingIslandsNeedARealGapAndASafeLanding() {
        flags(true,false,false,false);
        settings.cadenceMovement.value=true;
        settings.sprintJumpingDiagonals.value=true;
        VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
        w.set(0,FLOOR,-8,Blocks.SMOOTH_QUARTZ.defaultBlockState());
        w.set(0,FLOOR-1,-6,Blocks.STONE.defaultBlockState());
        w.set(1,FLOOR-2,-4,Blocks.STONE.defaultBlockState());
        IPath path=search(new Ctx(w,true),new GoalBlock(1,FLOOR-1,-4),null,true)
                .path.orElseThrow().postProcess();
        assertEquals(new BetterBlockPos(1,FLOOR-1,-4),path.positions().getLast());
        assertEquals(2,path.movements().size());
        assertTrue(path.movements().stream().allMatch(m->m instanceof MovementCadenceJump));
        Ctx noDrops=new Ctx(w,true);
        noDrops.maxFallHeightNoWater=0;
        MutableMoveResult high=new MutableMoveResult();
        Moves.CADENCE_S1.apply(noDrops,0,FLOOR+1,-8,high);
        assertTrue("no permission to drop",high.cost>=1e6);

        w.set(0,FLOOR-1,-7,Blocks.STONE.defaultBlockState());
        MutableMoveResult walk=new MutableMoveResult();
        Moves.CADENCE_S1.apply(new Ctx(w,true),0,FLOOR+1,-8,walk);
        assertTrue("ordinary step down",walk.cost>=1e6);
        w.set(0,FLOOR-1,-7,Blocks.AIR.defaultBlockState());
        for (var hazard:List.of(Blocks.LAVA,Blocks.WATER,Blocks.MAGMA_BLOCK,Blocks.SLIME_BLOCK)) {
            w.set(0,FLOOR-1,-6,hazard.defaultBlockState());
            MutableMoveResult bad=new MutableMoveResult();
            Moves.CADENCE_S1.apply(new Ctx(w,true),0,FLOOR+1,-8,bad);
            assertTrue("unsafe landing "+hazard,bad.cost>=1e6);
        }
    }

    @Test
    public void diagonalTakeoffChecksBothShoulders() {
        flags(true,false,false,false);
        settings.cadenceMovement.value=true;
        settings.sprintJumpingDiagonals.value=true;
        for (int dx : new int[]{-3,3}) for (int dz : new int[]{-1,1}) {
            VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
            w.set(0,FLOOR,0,Blocks.STONE.defaultBlockState());
            w.set(dx,FLOOR,dz,Blocks.STONE.defaultBlockState());
            MutableMoveResult free=new MutableMoveResult();
            MovementCadenceJump.price(new Ctx(w,true),0,FLOOR+1,0,dx,dz,free);
            assertTrue("open diagonal",free.cost<1e6);
            for (int x : new int[]{0,dx}) {
                int z=x==0 ? dz:0;
                w.set(x,FLOOR+1,z,Blocks.STONE.defaultBlockState());
                MutableMoveResult blocked=new MutableMoveResult();
                MovementCadenceJump.price(new Ctx(w,true),0,FLOOR+1,0,dx,dz,blocked);
                assertTrue("body would hit wall",blocked.cost>=1e6);
                w.set(x,FLOOR+1,z,Blocks.AIR.defaultBlockState());
            }
        }
    }

    @Test
    public void cadenceWallJumpsNeedPermissionHeadroomAndADrySide() {
        flags(true,true,false,false);
        settings.cadenceMovement.value=true;
        settings.sprintJumpingDiagonals.value=true;
        for (int d=2;d<=3;d++) {
            VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
            for (int z=-8;z<=-8+d;z++) {
                int height=z==-8 || z==-8+d ? 0:4;
                for (int y=0;y<=height;y++) w.set(0,FLOOR+y,z,Blocks.STONE.defaultBlockState());
            }
            // A bare start has no extra runway. One side is closed.
            w.set(1,FLOOR+1,-7,Blocks.STONE.defaultBlockState());
            IPath path=search(new Ctx(w,true),new GoalBlock(0,FLOOR+1,-8+d),null,true)
                    .path.orElseThrow().postProcess();
            assertEquals(new BetterBlockPos(0,FLOOR+1,-8+d),path.positions().getLast());
            assertEquals(1,path.movements().size());
            assertTrue(path.movements().getFirst() instanceof MovementCadenceJump);
            settings.allowNeos.value=false;
            Ctx noNeos=new Ctx(w,true);
            settings.allowNeos.value=true;
            settings.sprintJumpingDiagonals.value=false;
            Ctx noTurns=new Ctx(w,true);
            settings.sprintJumpingDiagonals.value=true;
            settings.cadenceMovement.value=false;
            Ctx noActor=new Ctx(w,true);
            settings.cadenceMovement.value=true;
            for (CalculationContext c:List.of(noNeos,noTurns,noActor,new Ctx(w,false))) {
                MutableMoveResult denied=new MutableMoveResult();
                Moves.CADENCE_S1.apply(c,0,FLOOR+1,-8,denied);
                assertTrue(denied.cost>=1e6);
            }
            for (int h:new int[]{-1,0,1,2,3,4}) {
                w.set(-1,FLOOR+h,-7,(h<1?Blocks.LAVA:Blocks.STONE).defaultBlockState());
                MutableMoveResult blocked=new MutableMoveResult();
                Moves.CADENCE_S1.apply(new Ctx(w,true),0,FLOOR+1,-8,blocked);
                assertTrue("side layer "+h,blocked.cost>=1e6);
                w.set(-1,FLOOR+h,-7,Blocks.AIR.defaultBlockState());
            }
        }
    }

    @Test
    public void cadenceMeasuresTheActualRiseBetweenSmallLandings() {
        flags(true,false,false,false);
        boolean ascend=settings.allowParkourAscend.value;
        boolean slab=settings.allowWalkOnBottomSlab.value;
        try {
            settings.allowParkourAscend.value=true;
            settings.allowWalkOnBottomSlab.value=true;
            settings.cadenceMovement.value=true;
            settings.sprintJumpingDiagonals.value=true;
            VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
            w.set(0,FLOOR,-8,Blocks.OAK_FENCE.defaultBlockState());
            w.set(1,FLOOR+1,-6,Blocks.GLASS_PANE.defaultBlockState());
            MutableMoveResult hit=new MutableMoveResult();
            Moves.CADENCE_E1S2.apply(new Ctx(w,true),0,FLOOR+1,-8,hit);
            assertTrue("half-block rise", hit.cost<1e6);
            assertEquals(FLOOR+2,hit.y);
            assertTrue(Moves.CADENCE_E1S2.dynamicY);
            // A legal price is insufficient. The reconstructed path must
            // still have the rising edge when handed to the executor.
            IPath path=search(new Ctx(w,true),new GoalBlock(1,FLOOR+2,-6),null,true)
                    .path.orElseThrow().postProcess();
            assertEquals(new BetterBlockPos(1,FLOOR+2,-6),path.positions().getLast());
            assertEquals(1,path.movements().size());
            settings.allowParkourAscend.value=false;
            MutableMoveResult blocked=new MutableMoveResult();
            Moves.CADENCE_E1S2.apply(new Ctx(w,true),0,FLOOR+1,-8,blocked);
            assertTrue("ascends disabled", blocked.cost>=1e6);
            settings.allowParkourAscend.value=true;
            w.set(0,FLOOR,-8,Blocks.STONE.defaultBlockState());
            w.set(1,FLOOR+1,-6,Blocks.OAK_FENCE.defaultBlockState());
            MutableMoveResult tall=new MutableMoveResult();
            Moves.CADENCE_E1S2.apply(new Ctx(w,true),0,FLOOR+1,-8,tall);
            assertTrue("top 1.5 blocks above takeoff", tall.cost>=1e6);
            w.set(0,FLOOR,-6,Blocks.STONE_SLAB.defaultBlockState());
            MutableMoveResult low=new MutableMoveResult();
            Moves.CADENCE_S1.apply(new Ctx(w,true),0,FLOOR+1,-8,low);
            assertTrue("drop onto a dry half slab", low.cost<1e6);
            settings.allowWalkOnBottomSlab.value=false;
            MutableMoveResult forbidden=new MutableMoveResult();
            Moves.CADENCE_S1.apply(new Ctx(w,true),0,FLOOR+1,-8,forbidden);
            assertTrue("slabs disabled", forbidden.cost>=1e6);
            VineLogPathTest.MapWorld lower=new VineLogPathTest.MapWorld();
            lower.set(0,FLOOR,-8,Blocks.GLASS_PANE.defaultBlockState());
            lower.set(1,FLOOR-1,-6,Blocks.GLASS_PANE.defaultBlockState());
            settings.allowParkourAscend.value=false;
            IPath down=search(new Ctx(lower,true),new GoalBlock(1,FLOOR,-6),null,true)
                    .path.orElseThrow().postProcess();
            assertEquals(new BetterBlockPos(1,FLOOR,-6),down.positions().getLast());
            assertEquals(1,down.movements().size());
            Ctx noDrops=new Ctx(lower,true);
            noDrops.maxFallHeightNoWater=0;
            MutableMoveResult unsafe=new MutableMoveResult();
            Moves.CADENCE_E1S2.apply(noDrops,0,FLOOR+1,-8,unsafe);
            assertTrue("lower post disabled",unsafe.cost>=1e6);
            lower.set(0,FLOOR,-8,Blocks.OAK_FENCE.defaultBlockState());
            MutableMoveResult far=new MutableMoveResult();
            Moves.CADENCE_E1S2.apply(new Ctx(lower,true),0,FLOOR+1,-8,far);
            assertTrue("a 1.5-block drop is out of range",far.cost>=1e6);
            // The final slab on Slab Ridge is half a block above the
            // exit platform. The empty space at the slab's own level
            // must not cause the search to skip the platform below.
            settings.allowWalkOnBottomSlab.value=true;
            VineLogPathTest.MapWorld exit=new VineLogPathTest.MapWorld();
            exit.set(0,FLOOR,-8,Blocks.STONE_SLAB.defaultBlockState());
            exit.set(0,FLOOR-1,-6,Blocks.SMOOTH_QUARTZ.defaultBlockState());
            IPath finish=search(new Ctx(exit,true),new GoalBlock(0,FLOOR,-6),null,true)
                    .path.orElseThrow().postProcess();
            assertEquals(new BetterBlockPos(0,FLOOR,-6),finish.positions().getLast());
            assertTrue(finish.movements().getFirst() instanceof MovementCadenceJump);
        } finally {
            settings.allowParkourAscend.value=ascend;
            settings.allowWalkOnBottomSlab.value=slab;
        }
    }

    @Test
    public void wideJumpsSurvivePathReconstructionInEveryDirection() {
        settings.cadenceMovement.value=true;
        settings.sprintJumpingDiagonals.value=true;
        for (int[] pair:new int[][]{{3,2},{3,3},{4,1},{4,2},{4,3},{5,1}}) {
            flags(true,false,pair[0]==5,false);
            for (int dir=0;dir<8;dir++) {
                int dx=((dir&1)==0?1:-1)*pair[dir>>2];
                int dz=((dir&2)==0?1:-1)*pair[1-(dir>>2)];
                VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
                w.set(0,FLOOR,-8,Blocks.GRASS_BLOCK.defaultBlockState());
                w.set(dx,FLOOR,dz-8,Blocks.GRASS_BLOCK.defaultBlockState());
                if (pair[0]==5) for (int i=1;i<=3;i++) {
                    w.set(-i*(dx/5),FLOOR,-8-i*(dz/5),Blocks.GRASS_BLOCK.defaultBlockState());
                }
                IPath path=search(new Ctx(w,true),new GoalBlock(dx,FLOOR+1,dz-8),null,true)
                        .path.orElseThrow().postProcess();
                assertEquals(new BetterBlockPos(dx,FLOOR+1,dz-8),path.positions().getLast());
                assertEquals(1,path.movements().size());
                assertTrue(path.movements().getFirst() instanceof MovementCadenceJump);
            }
        }
    }

    private static boolean offersRavine(Ctx c) {
        MutableMoveResult m=new MutableMoveResult();
        Moves.CADENCE_E1S3.apply(c,0,FLOOR+1,0,m);
        return m.cost<1e6 && m.x==1 && m.y==FLOOR+1 && m.z==5;
    }

    @Test
    public void ravineNeedsMomentumClearanceAndASolidRunway() {
        flags(true,false,false,false);
        settings.cadenceMovement.value=true;
        settings.sprintJumpingDiagonals.value=true;
        VineLogPathTest.MapWorld w=new VineLogPathTest.MapWorld();
        for (int z=-3;z<=0;z++) w.set(0,FLOOR,z,Blocks.STONE.defaultBlockState());
        w.set(1,FLOOR,5,Blocks.STONE.defaultBlockState());
        assertTrue(!offersRavine(new Ctx(w,true)));
        flags(true,false,true,false);
        assertTrue(offersRavine(new Ctx(w,true)));
        assertTrue(!offersRavine(new Ctx(w,false)));
        Ctx slowed=new Ctx(w,true);
        slowed.cadenceRunUp=false;
        assertTrue(!offersRavine(slowed));
        settings.sprintJumpingDiagonals.value=false;
        assertTrue(!offersRavine(new Ctx(w,true)));
        settings.sprintJumpingDiagonals.value=true;
        for (int[] cell:new int[][]{{0,0,-3},{0,0,0},{1,0,5}}) {
            for (var hazard:List.of(Blocks.AIR,Blocks.GLASS_PANE,Blocks.HONEY_BLOCK,Blocks.ICE,Blocks.LAVA,Blocks.MAGMA_BLOCK)) {
                w.set(cell[0],FLOOR,cell[2],hazard.defaultBlockState());
                assertTrue(!offersRavine(new Ctx(w,true)));
            }
            w.set(cell[0],FLOOR,cell[2],Blocks.STONE.defaultBlockState());
        }
        for (int[] cell:new int[][]{{0,4,-2},{1,3,2},{0,1,3},{1,2,5}}) {
            w.set(cell[0],FLOOR+cell[1],cell[2],Blocks.STONE.defaultBlockState());
            assertTrue(!offersRavine(new Ctx(w,true)));
            w.set(cell[0],FLOOR+cell[1],cell[2],Blocks.AIR.defaultBlockState());
        }
        assertTrue(offersRavine(new Ctx(w,true)));
    }

    @Test
    public void everythingOnSkipsNothing() {
        sameSearch(true, true, true, true, true, 42);
    }

    @Test
    public void parkourOffSkipsAllTheJumps() {
        sameSearch(false, true, true, true, true, 18);
    }

    @Test
    public void neosOffSkipsTheNeos() {
        sameSearch(true, false, true, true, true, 38);
    }

    @Test
    public void momentumOffSkipsTheMomentums() {
        sameSearch(true, true, false, true, true, 34);
    }

    @Test
    public void climbsOffSkipsTheClimbs() {
        sameSearch(true, true, true, false, true, 34);
    }

    @Test
    public void notSprintingSkipsNeosAndMomentums() {
        sameSearch(true, true, true, true, false, 30);
    }

    // every move that gets dropped has to say no everywhere, not just on the one world the search happens to look at
    @Test
    public void droppedMovesAlwaysSayNo() {
        flags(false, true, true, true);
        VineLogPathTest.MapWorld w = world();
        // ladders and vines hanging in the gap so the climbs have something to find if they were allowed to look
        w.set(0, FLOOR + 1, 4, Blocks.LADDER.defaultBlockState());
        CalculationContext ctx = new Ctx(w, true);
        java.util.Set<Moves> kept = new java.util.HashSet<>(java.util.Arrays.asList(Moves.live(ctx)));
        MutableMoveResult res = new MutableMoveResult();
        int dropped = 0;
        for (Moves m : Moves.values()) {
            if (kept.contains(m)) {
                continue;
            }
            dropped++;
            for (int x = -12; x <= 12; x++) {
                for (int z = -12; z <= 12; z++) {
                    for (int y = FLOOR; y <= FLOOR + 3; y++) {
                        res.reset();
                        m.apply(ctx, x, y, z, res);
                        assertTrue(m + " at " + x + " " + y + " " + z, res.cost >= 1e6);
                    }
                }
            }
        }
        // No parkour, landing probes, wades, steps, walls, waterfalls, runoff hops or cliff jumps.
        assertEquals(24 + 32 + 4 + 5 * 4, dropped);
    }

    // a rule that doesn't change gets the same path with or without the memo, and the memo is what makes it cheap
    @Test
    public void walkThroughMemoKeepsThePathAndSavesTheCalls() {
        flags(false, true, true, true);
        AtomicInteger calls = new AtomicInteger();
        // a block of air on the way that we are not to walk through, so the path has to go around
        Predicate<BlockPos> zone = pos -> {
            calls.incrementAndGet();
            return pos.getX() >= -2 && pos.getX() <= 2 && pos.getZ() >= -2 && pos.getZ() <= 2;
        };
        AltoClefSettings.getInstance().getForceAvoidWalkThroughPredicates().add(zone);
        VineLogPathTest.MapWorld w = world();
        Goal goal = new GoalBlock(2, FLOOR + 1, 12);

        calls.set(0);
        Run plain = search(new Ctx(w, true), goal, null, false);
        int plainCalls = calls.get();
        calls.set(0);
        Run memo = search(new Ctx(w, true), goal, null, true);
        int memoCalls = calls.get();

        System.out.println("PERFCOUNT walkthrough nodes=" + plain.nodes + "/" + memo.nodes + " predicateCalls=" + plainCalls + "->" + memoCalls);
        assertTrue(plain.path.isPresent());
        assertEquals(plain.positions(), memo.positions());
        assertEquals(plain.nodes, memo.nodes);
        // the neighbours overlap a lot but not everywhere, about 30% of the asks go away on this map. a regression would
        // put it back near 100%
        assertTrue("memo asks less: " + memoCalls + " vs " + plainCalls, memoCalls * 10 < plainCalls * 8);
    }
}
