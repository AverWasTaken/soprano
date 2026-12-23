/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.VecUtils;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.MovementState;
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.WaterExit;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Predicate;

/** Follow an existing stream from its runoff, over any ledges, to a dry exit. */
public final class MovementWaterfall extends Movement {
    private static final BetterBlockPos[] EMPTY = new BetterBlockPos[0];
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    // A source over air can spill one cell sideways before spreading seven
    // more on the ground. Include the first dry cell in the approach.
    private static final int MAX_RUN = 9;
    // a full breath is 300 ticks and a block of column takes about 3, so this surfaces with a third of it left
    private static final int MAX_RISE = 64;
    // nobody's bucket makes more stream than this. an ocean does, and it can wait
    private static final int MAX_CELLS = 1000;
    private static final double UP = 3.5, SIDE = 5;
    private static final int[][] SIDES = {{1,0},{-1,0},{0,1},{0,-1}};
    private final int fromX, fromZ;
    private Route route;
    private boolean ascending;
    private int at; // which of route.cells we are in
    // the last push over the lip. the model gets asked once per climb, -1 means the plain full stroke
    private int stroke = -1, strokeTicks;
    private boolean decided;

    private static final class StreamPolicy {
        static final CadenceModel MODEL = load();

        private static CadenceModel load() {
            try (var file = StreamPolicy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stream.bin")) {
                return CadenceModel.readWaterExit(file);
            } catch (IOException ex) {
                System.err.println("Cadence using full waterfall stroke: " + ex.getMessage());
                return null;
            }
        }
    }

    /** Every cell from the approach to the exit, one step apart. dx,dz is the way out. */
    record Route(List<BetterBlockPos> cells, int dx, int dz, double cost) {
        BetterBlockPos dest() {
            return cells.get(cells.size()-1);
        }

        boolean up(int i) {
            return cells.get(i+1).y > cells.get(i).y;
        }

        int firstRise() {
            int i = 0;
            while (i < cells.size()-2 && !up(i)) i++;
            return i;
        }

        // the highest cell we are in. being washed back down the stream moves us back along it too
        int locate(double x, double y, double z, int last) {
            int a = (int)Math.floor(x), h = (int)Math.floor(y+0.2), b = (int)Math.floor(z);
            int under = -1;
            for (int i = cells.size()-1; i >= 0; i--) {
                BetterBlockPos c = cells.get(i);
                if (c.x != a || c.z != b) continue;
                if (c.y == h) return i;
                if (c.y < h && (under < 0 || c.y > cells.get(under).y)) under = i;
            }
            // floating over a cell still counts as being in it. a source hanging off the edge makes a second
            // column in front of the real one, and losing our place in there means riding it all the way up
            return under < 0 ? last : under;
        }
    }

    // flat is how far we have waded since the last climb, fell is whether we have seen falling water yet
    private static final class Step {
        final int x, y, z, flat;
        final boolean fell;
        final double cost;
        final Step from;

        Step(int x, int y, int z, int flat, boolean fell, double cost, Step from) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.flat = flat;
            this.fell = fell;
            this.cost = cost;
            this.from = from;
        }

        // wading straight on into the bank is free, swinging round to another one isn't
        boolean turns(int[] d) {
            return from != null && from.y == y && (from.x+d[0] != x || from.z+d[1] != z);
        }
    }

    public MovementWaterfall(CalculationContext context, BetterBlockPos src, BetterBlockPos dest) {
        super(context.getBaritone(), src, dest, EMPTY);
        // a stream can turn on its way down, so the ends alone don't say which side we were offered from
        int[] side = SIDES[0];
        for (int[] d : SIDES) {
            Route r = find(context,src.x,src.y,src.z,d[0],d[1]);
            if (r != null && r.dest().equals(dest) && (route == null || r.cost < route.cost)) {
                route = r;
                side = d;
            }
        }
        fromX = side[0];
        fromZ = side[1];
    }

    private static boolean known(CalculationContext c, int x, int z) {
        return c.worldBorder.entirelyContains(x,z) && c.bsi.worldContainsLoadedChunk(x,z);
    }

    private static boolean solid(CalculationContext c, int x, int y, int z) {
        BlockState block = c.get(x,y,z);
        return !block.isAir() && !block.is(Blocks.MAGMA_BLOCK) && !block.is(Blocks.SLIME_BLOCK)
                && !MovementHelper.avoidWalkingInto(block)
                && !Baritone.settings().blocksToAvoid.value.contains(block.getBlock())
                && MovementHelper.isBlockNormalCube(block) && MovementHelper.canWalkOn(c,x,y,z,block);
    }

    private static boolean falling(BlockState block) {
        return block.is(Blocks.WATER) && block.getValue(LiquidBlock.LEVEL) >= 8;
    }

    private static boolean open(CalculationContext c, int x, int y, int z) {
        BlockState s=c.get(x,y,z);
        if (c.altoAvoidsWalkThrough(x,y,z)) return false;
        return s.isAir() || (s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN)
                || s.is(Blocks.LEAF_LITTER) || s.is(Blocks.DANDELION) || s.is(Blocks.POPPY)
                || s.is(Blocks.OXEYE_DAISY) || s.is(Blocks.CORNFLOWER))
                && !s.is(Blocks.WITHER_ROSE) && !Baritone.settings().blocksToAvoid.value.contains(s.getBlock())
                && MovementHelper.canWalkThrough(c,x,y,z,s);
    }

    private static boolean landing(CalculationContext c, int x, int y, int z) {
        BlockState feet = c.get(x,y,z);
        return (open(c,x,y,z) || feet.is(Blocks.WATER) && !falling(feet))
                && !c.altoAvoidsWalkThrough(x,y,z) && open(c,x,y+1,z) && open(c,x,y+2,z);
    }

    private static boolean wet(CalculationContext c, int x, int y, int z) {
        return c.get(x,y,z).is(Blocks.WATER);
    }

    private static boolean clear(CalculationContext c, int x, int y, int z) {
        return wet(c,x,y,z) || open(c,x,y,z);
    }

    // somewhere the stream can hold us: on its bed, or at the top of a drop
    private static boolean held(CalculationContext c, int x, int y, int z) {
        return solid(c,x,y-1,z) || falling(c.get(x,y-1,z)) && !falling(c.get(x,y,z));
    }

    // two columns side by side cost the same. the one on the wall wins, treading water in the open one is wobbly
    private static boolean leans(CalculationContext c, int x, int y, int z) {
        for (int[] d : SIDES) if (solid(c,x+d[0],y,z+d[1])) return true;
        return false;
    }

    // coming out of the water we slide most of a block. either there is floor for that or something to bump into
    private static boolean runout(CalculationContext c, int x, int y, int z) {
        return known(c,x,z) && (solid(c,x,y,z) || solid(c,x,y-1,z) && landing(c,x,y,z));
    }

    // Falling cells linger while a removed source drains. The last
    // water at the crest must still have a source or horizontal feed.
    private static boolean crest(CalculationContext c, Step s, BlockState here, boolean floor) {
        return (floor || !falling(here.is(Blocks.WATER) ? here : c.get(s.x,s.y-1,s.z)))
                && open(c,s.x,s.y+1,s.z) && open(c,s.x,s.y+2,s.z);
    }

    // can we climb out of this cell on side d and stay out
    private static boolean bank(CalculationContext c, Step s, int[] d) {
        int x = s.x+d[0], z = s.z+d[1];
        return known(c,x,z) && solid(c,x,s.y-1,z) && landing(c,x,s.y,z) && runout(c,x+d[0],s.y,z+d[1]);
    }

    // every cell of every beach asks this, so no lists until there is a current to look at
    private static boolean flows(CalculationContext c, int x, int y, int z, int dx, int dz) {
        for (int i = 0; i <= MAX_RUN; i++) {
            BlockState s = c.get(x+i*dx,y,z+i*dz);
            if (!s.is(Blocks.WATER)) {
                if (i == 0) continue;
                return false;
            }
            if (s.getValue(LiquidBlock.LEVEL) != 0 || falling(c.get(x+i*dx,y+1,z+i*dz))) return true;
        }
        return false;
    }

    // Keep the current out of the ordinary traverse and ford rules. Only
    // enter it if the full swim and landing are already present.
    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        Route r = find(c,x,y,z,dx,dz);
        if (r == null) return;
        BetterBlockPos dest = r.dest();
        out.x = dest.x;
        out.y = dest.y;
        out.z = dest.z;
        out.cost = r.cost;
        if (TRACE) System.out.println("CADENCE waterfall offer x=" + dest.x + " y=" + dest.y + " z=" + dest.z
                + " cells=" + r.cells.size() + " cost=" + out.cost);
    }

    // From dry land dx,dz is the way in. From inside the water it is the way
    // out, so the four copies of this move can offer four different banks.
    // a cliff is never flat, so this follows the water over every ledge it
    // lands on instead of asking for one perfect wall
    static Route find(CalculationContext c, int x, int y, int z, int dx, int dz) {
        if (!c.cadenceWaterfall || Math.abs(dx) + Math.abs(dz) != 1 || y <= c.minY) return null;
        boolean inside = wet(c,x,y,z);
        // walking in one side leaves the copy facing the other way with nothing to do, so it offers the first
        // ledge instead of the top. somebody who wants a ledge in the middle can hop between them
        boolean ledge = false;
        if (!inside) {
            if (!wet(c,x+dx,y,z+dz)) {
                if (!wet(c,x-dx,y,z-dz)) return null;
                ledge = true;
                dx = -dx;
                dz = -dz;
            }
            if (!c.get(x,y,z).isAir()) return null;
        }
        boolean bed = solid(c,x,y-1,z);
        if (!known(c,x,z) || c.altoAvoidsWalkThrough(x,y,z) || !clear(c,x,y+1,z) || !clear(c,x,y+2,z)
                || !bed && !(inside && falling(c.get(x,y-1,z)))) return null;

        if (bed && !flows(c,x,y,z,dx,dz)) return null;

        // already hanging in the column, any way out will do
        int minRise = bed ? 2 : 0;
        PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble((Step s) -> s.cost));
        Set<Long> done = new HashSet<>();
        queue.add(new Step(x,y,z,0,!bed,6,null));
        Step best = null;
        boolean bestDry = false;
        while (!queue.isEmpty() && done.size() < MAX_CELLS) {
            Step s = queue.poll();
            if (!done.add(BlockPos.asLong(s.x,s.y,s.z))) continue;
            BlockState here = c.get(s.x,s.y,s.z);
            boolean water = here.is(Blocks.WATER);
            boolean floor = solid(c,s.x,s.y-1,s.z);

            if (s.y-y >= minRise && s.fell && (s.from != null || inside) && crest(c,s,here,floor)) {
                for (int[] d : SIDES) {
                    if (inside && (d[0] != dx || d[1] != dz) || !bank(c,s,d)) continue;
                    int a = s.x+d[0], b = s.z+d[1];
                    // A wet landing washes us straight back off the lip. Only
                    // take one if the water up there never ends, like a lake.
                    boolean dry = !wet(c,a,s.y,b);
                    if (ledge && !dry) continue;
                    double cost = s.cost + SIDE + (s.turns(d) ? 2 : 0);
                    // height first, then dry feet, then cost
                    if (best == null || (ledge ? s.y < best.y : s.y > best.y)
                            || s.y == best.y && (dry == bestDry ? cost < best.cost : dry)) {
                        best = new Step(a,s.y,b,0,true,cost,s);
                        bestDry = dry;
                    }
                }
            }
            if (!water && s.from != null) continue; // out of the top of the stream, the only way on is off it

            BlockState above = c.get(s.x,s.y+1,s.z);
            if (water && s.y-y < MAX_RISE && s.y+4 <= c.maxY && !c.altoAvoidsWalkThrough(s.x,s.y+1,s.z)) {
                boolean fell = falling(here) || falling(above);
                // Flow may already have turned horizontal on the bed. Demand
                // falling water on one side of the step, so a pool never qualifies.
                if (above.is(Blocks.WATER) ? fell : s.fell && !falling(here) && open(c,s.x,s.y+1,s.z)) {
                    queue.add(new Step(s.x,s.y+1,s.z,0,s.fell || fell,
                            s.cost+UP+(leans(c,s.x,s.y+1,s.z) ? 0 : 0.1),s));
                }
            }
            if (s.flat >= MAX_RUN || water && falling(here) && !floor) continue;
            for (int[] d : SIDES) {
                int a = s.x+d[0], b = s.z+d[1];
                if (s.from == null && !inside && (d[0] != dx || d[1] != dz)) continue;
                if (done.contains(BlockPos.asLong(a,s.y,b)) || !wet(c,a,s.y,b)) continue;
                // at the bottom only wade still water in a straight line. searching a
                // whole ocean from every cell of it is how you get a very slow ocean
                if (!s.fell && c.get(a,s.y,b).getValue(LiquidBlock.LEVEL) == 0
                        && (a-x != dx*(s.flat+1) || b-z != dz*(s.flat+1))) continue;
                if (!known(c,a,b) || c.altoAvoidsWalkThrough(a,s.y,b) || !held(c,a,s.y,b)
                        || !clear(c,a,s.y+1,b) || !clear(c,a,s.y+2,b)) continue;
                queue.add(new Step(a,s.y,b,s.flat+1,s.fell,s.cost+SIDE,s));
            }
        }
        if (best == null) return null;
        ArrayList<BetterBlockPos> cells = new ArrayList<>();
        for (Step s = best; s != null; s = s.from) cells.add(new BetterBlockPos(s.x,s.y,s.z));
        Collections.reverse(cells);
        return new Route(cells,best.x-best.from.x,best.z-best.from.z,best.cost);
    }

    @Override
    public double calculateCost(CalculationContext c) {
        Route r = find(c,src.x,src.y,src.z,fromX,fromZ);
        return r != null && r.dest().equals(dest) ? r.cost : COST_INF;
    }

    @Override
    protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        positions.add(src);
        positions.add(dest);
        if (route != null) positions.addAll(route.cells);
        for (BetterBlockPos cell : List.copyOf(positions)) positions.add(cell.above());
        return positions;
    }

    @Override
    protected boolean controlsSwimming() {
        return true;
    }

    @Override
    protected boolean safeToCancel(MovementState state) {
        // Feet cross a Y goal before we have actually cleared the lip.
        return !ascending || state.getStatus().isComplete();
    }

    @Override
    public void reset() {
        super.reset();
        ascending = false;
        at = 0;
        stroke = -1;
        strokeTicks = 0;
        decided = false;
    }

    private boolean waterLevel(BlockPos pos, int level) {
        BlockState block = ctx.world().getBlockState(pos);
        return block.is(Blocks.WATER) && block.getValue(LiquidBlock.LEVEL) == level;
    }

    private boolean dryFloor(BlockPos feet) {
        return ctx.world().getBlockState(feet).isAir()
                && ctx.world().getBlockState(feet.below()).getBlock().getFriction() == 0.6f;
    }

    // Match the current used by WaterExit. A higher source, a stream over
    // the lip, or a channel with different side flow keeps its old controls.
    private boolean dryExit(BetterBlockPos exit) {
        int dx = route.dx, dz = route.dz;
        BlockPos source = dest.offset(-dx, -1, -dz);
        return dryFloor(dest) && dryFloor(exit)
                && ctx.world().getBlockState(source.above()).isAir()
                && waterLevel(source, 0) && falling(ctx.world().getBlockState(source.below()))
                && waterLevel(source.offset(-dx, 0, -dz), 1)
                && waterLevel(source.offset(-dz, 0, dx), 1) && waterLevel(source.offset(dz, 0, -dx), 1);
    }

    // the stream model only ever swam like this. no potions, no depth strider, no low gravity
    private static boolean ordinarySwimmer(LocalPlayer p) {
        return Math.abs(p.getAttributeValue(Attributes.GRAVITY) - 0.08) <= 1e-6 && p.getBbWidth() == 0.6f
                && p.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY) == 0
                && !p.hasEffect(MobEffects.DOLPHINS_GRACE) && !p.hasEffect(MobEffects.SLOW_FALLING);
    }

    private int streamStroke(LocalPlayer p, double depth, double pastLip, boolean straight, BetterBlockPos exit) {
        int dx = route.dx, dz = route.dz;
        if (decided ? stroke < 0 : depth < 0.8 || depth > 1.6) return -1;
        var motion = p.getDeltaMovement();
        double side = (p.getX() - dest.x - 0.5) * dz - (p.getZ() - dest.z - 0.5) * dx;
        if (!straight || Math.abs(side) > 0.08 || Math.abs(motion.x * dz - motion.z * dx) > 0.01
                || !ordinarySwimmer(p) || !dryExit(exit) || strokeTicks >= 20
                || depth > 0 && (!p.isSwimming() || !p.isInWater()
                        || !WaterExit.atWall(pastLip, motion.x * dx + motion.z * dz, motion.y, strokeTicks))) {
            stroke = -1;
            return stroke;
        }
        if (!decided) {
            decided = true;
            if (StreamPolicy.MODEL != null) {
                stroke = new WaterExit().chooseStream(StreamPolicy.MODEL.new Session(), depth, motion.y);
            }
            if (TRACE) System.out.println("CADENCE waterfall stroke=" + stroke + " depth=" + depth + " vy=" + motion.y);
        }
        strokeTicks++;
        return stroke;
    }

    /** Where to point and what to hold for one tick of the climb. */
    record Stroke(double x, double z, boolean climb, boolean jump, boolean wet) {}

    // pressed against a wall we go straight up. with nothing to press on, holding
    // forward swims us out of the column, so chase the middle of it instead
    static Stroke steer(Route r, int i, double y, Predicate<BlockPos> wall, Predicate<BlockPos> water) {
        int end = r.cells.size()-1;
        i = Math.min(i,end-1);
        BetterBlockPos here = r.cells.get(i), next = r.cells.get(i+1);
        boolean wet = water.test(here);
        if (!r.up(i)) {
            // off the bed the current is at its strongest. floating over it is three times
            // faster than walking through it, but don't bounce out onto the bank
            return new Stroke(next.x+0.5,next.z+0.5,i > 0 && y < next.y && !water.test(next),
                    y < next.y || i+1 < end,wet);
        }
        int top = i;
        while (top < end && r.up(top)) top++;
        BetterBlockPos crest = r.cells.get(top), out = r.cells.get(top+1);
        int ox = out.x-crest.x, oz = out.z-crest.z;
        // the side we get off on first, then whatever else is there
        if (leansOn(wall,here,y,ox,oz)) return climb(here,ox,oz,wet);
        for (int[] d : SIDES) if (leansOn(wall,here,y,d[0],d[1])) return climb(here,d[0],d[1],wet);
        // the last block before the exit has nothing above it to lean on, that's the point of an exit
        BlockPos lip = new BlockPos(here.x+ox,(int)Math.floor(y),here.z+oz);
        boolean lean = wall.test(lip) && crest.y-y <= 1.2;
        return climb(here,lean ? ox : 0,lean ? oz : 0,wet);
    }

    private static boolean leansOn(Predicate<BlockPos> wall, BetterBlockPos here, double y, int dx, int dz) {
        BlockPos side = new BlockPos(here.x+dx,(int)Math.floor(y),here.z+dz);
        return wall.test(side) && wall.test(side.above());
    }

    private static Stroke climb(BetterBlockPos here, int dx, int dz, boolean wet) {
        return new Stroke(here.x+dx+0.5,here.z+dz+0.5,true,true,wet);
    }

    // does the path keep going the way we climb out, or does it turn on the lip
    private boolean keepsGoing(BetterBlockPos exit) {
        var executor = baritone.getPathingBehavior().getCurrent();
        int next = executor == null ? -1 : executor.getPosition()+1;
        return next >= 0 && next < executor.getPath().movements().size()
                && executor.getPath().movements().get(next).getDest().equals(exit);
    }

    @Override
    public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus() != MovementStatus.RUNNING) return state;
        LocalPlayer player = ctx.player();
        BetterBlockPos feet = ctx.playerFeet();
        CalculationContext context = new CalculationContext(baritone);
        Route now = find(context,src.x,src.y,src.z,fromX,fromZ);
        if (route != null && player.onGround()
                && (feet.equals(dest) || feet.equals(dest.offset(route.dx,0,route.dz)))) {
            return state.setStatus(MovementStatus.SUCCESS);
        }
        if (player.isInLava() || player.isUsingItem() || player.hasEffect(MobEffects.LEVITATION)
                || ((Baritone) baritone).getInputOverrideHandler().sprintLocked()
                || now == null || !now.dest().equals(dest)) {
            return state.setStatus(MovementStatus.UNREACHABLE);
        }
        route = now;
        int dx = route.dx, dz = route.dz;
        at = route.locate(player.getX(),player.getY(),player.getZ(),Math.min(at,route.cells.size()-1));

        double depth = dest.y - player.getY();
        // Don't commit a new submerged retry that can't reach the surface
        // with air to spare. Release it to the normal drowning response.
        if (!ascending && player.isUnderWater() && player.getAirSupply() < 30+3.5*depth)
            return state.setStatus(MovementStatus.UNREACHABLE);
        double pastLip = (player.getX()-dest.x-0.5)*dx + (player.getZ()-dest.z-0.5)*dz + 0.5;
        int foot = route.firstRise();
        // Stand up in the shallows to refill before entering. Once in
        // the column the fastest route back to air is straight up.
        boolean refill = !ascending && at < foot
                && player.getAirSupply() < Math.min(player.getMaxAirSupply(),60 + 3.5 * (dest.y-src.y))
                && !ctx.world().getBlockState(feet.above()).is(Blocks.WATER);
        if (player.isInWater() && at >= foot-1 && !refill) ascending = true;
        // A stream over the lip pushes us backwards. If the route keeps
        // going straight, aim through the first wet cell. Braking at its
        // center can wash us back into the column on the very next jump.
        BetterBlockPos exit = new BetterBlockPos(dest.x+dx,dest.y,dest.z+dz);
        boolean straight = keepsGoing(exit);
        boolean atLip = pastLip > -1.1 && pastLip < 1;
        int action = atLip ? streamStroke(player, depth, pastLip, straight && !refill, exit) : -1;
        boolean through = atLip && depth <= 0 && straight && (action >= 0 || ctx.world().getBlockState(dest).is(Blocks.WATER));
        boolean landed = at >= route.cells.size()-1;
        Stroke swim = steer(route,at,player.getY(),p -> solid(context,p.getX(),p.getY(),p.getZ()),
                p -> ctx.world().getBlockState(p).is(Blocks.WATER));
        boolean sprint = (depth > 0 || through && pastLip < .7 || !landed && swim.wet) && !refill;
        if (TRACE) System.out.println("CADENCE waterfall at=" + player.position() + " cell=" + at + "/" + (route.cells.size()-1)
                + " climbing=" + swim.climb + " sprint=" + sprint + " swimming=" + player.isSwimming() + " air=" + player.getAirSupply());
        if (player.isInWater()) player.setSprinting(sprint);
        Vec3 look = through ? VecUtils.getBlockPosCenter(exit) : landed ? VecUtils.getBlockPosCenter(dest)
                : new Vec3(swim.x,player.getEyeY(),swim.z);
        var aim = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), look, ctx.playerRotations());
        float pitch = action >= 0 ? WaterExit.pitch(action, depth) : swim.climb && !landed ? -80 : 0;
        state.setTarget(new MovementState.MovementTarget(aim.withPitch(pitch),false));
        state.setInput(Input.SPRINT,sprint);
        // standing up here without having succeeded means the current put us down next to the exit, so walk over
        state.setInput(Input.MOVE_FORWARD,!refill && (pastLip < (through ? 1.1 : .25) || !landed || player.onGround()));
        state.setInput(Input.JUMP,player.isInWater() && (action >= 0 ? WaterExit.jump(action, depth) : !landed && swim.jump));
        return state;
    }
}
