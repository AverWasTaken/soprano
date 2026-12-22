/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.process;

import baritone.Baritone;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.IPlayerContext;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.input.Input;
import baritone.utils.BlockStateInterface;
import baritone.utils.InputOverrideHandler;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.AirBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

// the flying half of a creative build (flyInCreative): where to hover for a cell, the way there and the keys. what to
// build next and the click itself stay with BuilderProcess
final class CreativeFlight {

    // where in a cell the feet hover. on the floor vanilla lands us and flying stops, and two blocks of air leave 0.2
    static final double HOVER = 0.2;
    // jump and sneak move us 0.375 a press, so this is as near as it gets
    static final double HOVER_SLOP = 0.19;
    private static final double ARRIVED = 0.12;
    private static final double PASSED = 0.3;
    private static final double SLOW = 0.06;
    // spots per pass (a few raytraces each), and how many good ones the route may pick from
    private static final int MAX_LOOKED = 48;
    private static final int MAX_SPOTS = 5;
    private static final int MAX_NODES = 6000;
    // further than this and it goes there in legs, no point in planning the last bit through chunks that aren't loaded
    private static final double LEG = 40;
    private static final int LEG_STEP = 32;
    // ticks without getting any nearer to the next waypoint. a boat in the way, a block that wasn't there before
    private static final int STUCK_TICKS = 20;
    // how long a cell with nowhere to click it from sits out. a change next to it ends that early
    private static final int NOWHERE_TICKS = 200;

    private final Baritone baritone;
    private final IPlayerContext ctx;

    private BetterBlockPos target;
    // false for a leg, getting to the end of one isn't getting to the cell
    private boolean atTarget;
    private List<BetterBlockPos> route = List.of();
    private int next;
    private int stuckTicks;
    private double nearest;
    // at the end of the route for this many ticks and the target still isn't right
    private int waited;
    // cell -> the tick it's worth another look, never after the second time (till something next to it changes). clicks
    // on a neighbour and clicks on thin air each have their own
    private final Long2LongOpenHashMap nowhere = new Long2LongOpenHashMap();
    private final Long2LongOpenHashMap nowhereAir = new Long2LongOpenHashMap();
    // same, for the ones we couldn't get to. says something about where we are and nothing about the cell. later is
    // no way over there at all, the other two are only that kind of click having no view in here
    private final Long2LongOpenHashMap later = new Long2LongOpenHashMap();
    private final Long2LongOpenHashMap laterAir = new Long2LongOpenHashMap();
    private final Long2LongOpenHashMap laterFace = new Long2LongOpenHashMap();
    // no luck with these in any way there is, so they wait for everything else
    private final LongSet doubtful = new LongOpenHashSet();
    // blocks we got a good look at the cell for and still no click made, by how many cells said so. a double slab takes
    // two clicks, so a floor of them is hundreds of looks for nothing
    private final Map<BlockState, Integer> duds = new HashMap<>();
    private final Map<BlockState, Long> dudTill = new HashMap<>();
    private static final int DUD_CELLS = 8;
    private static final int DUD_TICKS = 1200;
    // looks in a row that went nowhere. enough of those and walking gets a go, whatever the reason was
    private int misses;
    private long restTill;
    private static final int MAX_MISSES = 200;
    private static final int MISS_NO_WAY = 10;
    // the air we're shut in with (a house with the door closed), null outside. worked out once a tick
    private LongSet pocket;
    private long pocketAt = Long.MIN_VALUE;
    private static final int POCKET_CELLS = 3000;
    // letting go of flight to walk, hold leaves us alone till there's something to fly to again
    private boolean comingDown;

    CreativeFlight(Baritone baritone) {
        this.baritone = baritone;
        this.ctx = baritone.getPlayerContext();
    }

    // game thread, every tick: a gamemode change or a server taking flight away puts the build back on its feet
    boolean able() {
        LocalPlayer player = ctx.player();
        return Baritone.settings().flyInCreative.value && player != null && player.hasInfiniteMaterials() && player.getAbilities().mayfly
                && !player.isPassenger() && !player.isSleeping() && !player.isFallFlying();
    }

    boolean airborne() {
        return !ctx.player().onGround();
    }

    // hovering, as good as standing for a click
    boolean steady() {
        return able() && ctx.player().getAbilities().flying && slow();
    }

    private boolean slow() {
        Vec3 v = ctx.player().getDeltaMovement();
        return Math.abs(v.x) < SLOW && Math.abs(v.y) < SLOW && Math.abs(v.z) < SLOW;
    }

    void reset() {
        drop();
        nowhere.clear();
        nowhereAir.clear();
        later.clear();
        laterAir.clear();
        laterFace.clear();
        doubtful.clear();
        duds.clear();
        dudTill.clear();
        misses = 0;
        restTill = 0;
        comingDown = false;
    }

    void drop() {
        target = null;
        route = List.of();
        next = 0;
        stuckTicks = 0;
        waited = 0;
    }

    BetterBlockPos target() {
        return target;
    }

    BetterBlockPos destination() {
        return route.isEmpty() ? null : route.get(route.size() - 1);
    }

    boolean underway() {
        return next < route.size();
    }

    boolean atTarget() {
        return target != null && atTarget && !underway();
    }

    int waited() {
        return ++waited;
    }

    boolean nowhere(BetterBlockPos cell, boolean air, long tick) {
        long key = FlightRoute.key(cell);
        return tick < (air ? nowhereAir : nowhere).get(key) || tick < (air ? laterAir : laterFace).get(key) || tick < later.get(key);
    }

    // had no luck before. another look is fine, but not while there's work we know we can do
    boolean doubtful(BetterBlockPos cell) {
        return doubtful.contains(FlightRoute.key(cell));
    }

    // how the last goTo went wrong. lastWay is whether there's no other kind of click left to try for this cell, sawIt
    // whether the cell itself was in plain sight. true when that's enough misses for now
    boolean missed(Way way, BetterBlockPos cell, BlockState state, boolean air, boolean lastWay, boolean sawIt, long tick) {
        long key = FlightRoute.key(cell);
        if (way == Way.NO_WAY || pocket != null) {
            (way == Way.NO_WAY ? later : air ? laterAir : laterFace).put(key, tick + NOWHERE_TICKS);
            if (pocket == null) {
                doubtful.add(key);
            }
            misses += MISS_NO_WAY;
        } else {
            Long2LongOpenHashMap map = air ? nowhereAir : nowhere;
            if (air && sawIt && !map.containsKey(key) && duds.merge(state, 1, Integer::sum) >= DUD_CELLS) {
                dudTill.put(state, tick + DUD_TICKS);
                duds.remove(state);
            }
            map.put(key, map.containsKey(key) ? Long.MAX_VALUE : tick + NOWHERE_TICKS);
            if (lastWay) {
                doubtful.add(key);
            }
            misses++;
        }
        if (misses < MAX_MISSES) {
            return false;
        }
        misses = 0;
        restTill = tick + NOWHERE_TICKS;
        return true;
    }

    boolean resting(long tick) {
        return tick < restTill;
    }

    boolean dud(BlockState state, long tick) {
        return tick < dudTill.getOrDefault(state, 0L);
    }

    private void worksFor(BetterBlockPos cell, BlockState state) {
        duds.remove(state);
        dudTill.remove(state);
        doubtful.remove(FlightRoute.key(cell));
    }

    boolean comingDown() {
        return comingDown;
    }

    // a block changed: whatever had nowhere because of it gets looked at again
    void changed(int x, int y, int z, int radius) {
        LongPredicate near = key -> {
            BetterBlockPos pos = BetterBlockPos.deserializeFromLong(key);
            return Math.abs(pos.x - x) <= radius && Math.abs(pos.y - y) <= radius && Math.abs(pos.z - z) <= radius;
        };
        for (LongSet cells : List.of(nowhere.keySet(), nowhereAir.keySet(), later.keySet(), laterAir.keySet(), laterFace.keySet(), doubtful)) {
            if (!cells.isEmpty()) {
                cells.removeIf(near);
            }
        }
    }

    // stay up. vanilla does the hovering, it only has to know we're flying
    void hold() {
        if (airborne() && !comingDown) {
            setFlying(true);
        }
    }

    void letGo() {
        comingDown = true;
        setFlying(false);
    }

    void setFlying(boolean flying) {
        LocalPlayer player = ctx.player();
        if (player.getAbilities().flying != flying) {
            player.getAbilities().flying = flying;
            player.onUpdateAbilities();
        }
    }

    // somewhere to come down on. letting go over the void is not a landing, and there's no walking out of a lava sea
    boolean groundBelow(BlockStateInterface bsi) {
        BetterBlockPos feet = ctx.playerFeet();
        for (int y = feet.y - 1; y >= ctx.world().dimensionType().minY(); y--) {
            BlockState state = bsi.get0(feet.x, y, feet.z);
            if (!(state.getBlock() instanceof AirBlock) && (!state.getFluidState().isEmpty() || !state.getCollisionShape(ctx.world(), new BlockPos(feet.x, y, feet.z)).isEmpty())) {
                return !state.getFluidState().is(FluidTags.LAVA);
            }
        }
        return false;
    }

    enum Way {
        GOING,
        // been through the good spots round it and none of them does
        NO_VIEW,
        // there's a spot, or there may be, and no way over there
        NO_WAY
    }

    // plans the way to somewhere a click on cell works from. works gets the feet of a player hovering there
    Way goTo(BlockStateInterface bsi, BetterBlockPos cell, BlockState state, long tick, List<BetterBlockPos> nearby, Predicate<Vec3> works) {
        BetterBlockPos from = ctx.playerFeet();
        FlightRoute.Open open = (x, y, z) -> open(bsi, x, y, z);
        if (pocketAt != tick) {
            pocketAt = tick;
            pocket = FlightRoute.pocket(open, from, (x, y, z) -> y >= ctx.world().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), POCKET_CELLS);
        }
        boolean leg = !bsi.worldContainsLoadedChunk(cell.x, cell.z) || Math.hypot(cell.x - from.x, cell.z - from.z) > LEG;
        Set<BetterBlockPos> goals = new HashSet<>(leg ? leg(bsi, from, cell) : spots(open, from, cell, nearby, works));
        if (goals.isEmpty()) {
            return leg ? Way.NO_WAY : Way.NO_VIEW;
        }
        List<BetterBlockPos> found = FlightRoute.find(open, from, goals, MAX_NODES);
        if (found == null) {
            return Way.NO_WAY;
        }
        drop();
        comingDown = false;
        misses = 0;
        target = cell;
        atTarget = !leg;
        if (!leg) {
            worksFor(cell, state);
        }
        // already in the right cell just means getting to the middle of it
        route = found.isEmpty() ? List.of(from) : found;
        nearest = Double.MAX_VALUE;
        return Way.GOING;
    }

    // near us and with a good view, but not so near that we're in the way of the next cell over
    private List<BetterBlockPos> spots(FlightRoute.Open open, BetterBlockPos from, BetterBlockPos cell,
                                      List<BetterBlockPos> nearby, Predicate<Vec3> works) {
        double reach = ctx.playerController().getBlockReachDistance();
        double eyeHeight = HOVER + ctx.player().getEyeHeight(Pose.STANDING);
        int radius = Math.min((int) Math.ceil(reach), Baritone.settings().builderTickScanRadius.value);
        List<Spot> candidates = new ArrayList<>();
        for (int x = cell.x - radius; x <= cell.x + radius; x++) {
            for (int y = cell.y - radius; y <= cell.y + radius; y++) {
                for (int z = cell.z - radius; z <= cell.z + radius; z++) {
                    if (x == cell.x && z == cell.z && y <= cell.y && y + 2 >= cell.y) {
                        continue; // our body would be in it
                    }
                    double eye = Math.sqrt(square(x - cell.x) + square(y + eyeHeight - cell.y - 0.5) + square(z - cell.z));
                    if (eye > reach + 0.5 || !open.at(x, y, z) || pocket != null && !pocket.contains(FlightRoute.key(new BetterBlockPos(x, y, z)))) {
                        continue;
                    }
                    BetterBlockPos feet = new BetterBlockPos(x, y, z);
                    double score = FlightRoute.distance(from, feet) / 2 + Math.abs(eye - 3) + (y <= cell.y && y + 1 >= cell.y ? 3 : 0);
                    candidates.add(new Spot(feet, score, coverage(feet, eyeHeight, reach, nearby)));
                }
            }
        }
        return views(candidates, works);
    }

    static List<BetterBlockPos> views(List<Spot> candidates, Predicate<Vec3> works) {
        // A row of inward-facing stairs may require clicking from the side with
        // fewer neighbours. Keep the original approach order for that case.
        List<Spot> ranked = new ArrayList<>(candidates);
        ranked.sort(Comparator.comparingDouble(s -> s.score - s.bonus));
        List<BetterBlockPos> views = checkViews(ranked, works);
        if (!views.isEmpty() || ranked.size() <= MAX_LOOKED || ranked.stream().noneMatch(s -> s.bonus > 0)) {
            return views;
        }
        Set<Spot> tried = new HashSet<>(ranked.subList(0, MAX_LOOKED));
        ranked = new ArrayList<>(candidates);
        ranked.sort(Comparator.comparingDouble(Spot::score));
        ranked = ranked.subList(0, MAX_LOOKED);
        ranked.removeIf(tried::contains);
        return checkViews(ranked, works);
    }

    private static List<BetterBlockPos> checkViews(List<Spot> candidates, Predicate<Vec3> works) {
        List<BetterBlockPos> out = new ArrayList<>();
        for (int i = 0; i < candidates.size() && i < MAX_LOOKED && out.size() < MAX_SPOTS; i++) {
            BetterBlockPos feet = candidates.get(i).feet;
            if (works.test(hover(feet))) {
                out.add(feet);
            }
        }
        return out;
    }

    // Save a move and a full stop by keeping the next few blocks within easy reach.
    // Count centres with room for vertical drift. Occlusion and placement state are
    // checked by the actual click planner, never inferred from this estimate.
    static int coverage(BetterBlockPos feet, double eyeHeight, double reach, List<BetterBlockPos> nearby) {
        double rangeSq = square(reach - PlacementPlanner.REACH_MARGIN - HOVER_SLOP);
        int count = 0;
        for (BetterBlockPos pos : nearby) {
            // Never reward finishing a roof from inside the room.
            if (feet.y <= pos.y) continue;
            if (square(feet.x - pos.x) + square(feet.z - pos.z) + square(feet.y + eyeHeight - pos.y - 0.5) <= rangeSq) {
                count++;
            }
        }
        return count;
    }

    record Spot(BetterBlockPos feet, double score, int bonus) {
    }

    // part of the way to something far off, over whatever is in between
    private List<BetterBlockPos> leg(BlockStateInterface bsi, BetterBlockPos from, BetterBlockPos cell) {
        double dx = cell.x - from.x;
        double dz = cell.z - from.z;
        double away = Math.sqrt(dx * dx + dz * dz);
        List<BetterBlockPos> out = new ArrayList<>();
        for (double step = Math.min(away, LEG_STEP); out.isEmpty() && step >= 1; step -= 8) {
            int over = Integer.MIN_VALUE;
            boolean loaded = true;
            for (double d = 0; d <= step; d++) {
                double part = d / away;
                int x = (int) Math.floor(from.x + dx * part);
                int z = (int) Math.floor(from.z + dz * part);
                loaded &= bsi.worldContainsLoadedChunk(x, z);
                over = Math.max(over, ctx.world().getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) + 2);
            }
            if (!loaded) {
                continue;
            }
            double part = step / away;
            int x = (int) Math.floor(from.x + dx * part);
            int z = (int) Math.floor(from.z + dz * part);
            // the top of the world isn't the way under a nether roof, so level with us and level with the cell do too
            for (int y : new int[]{Math.max(over, cell.y), from.y, cell.y}) {
                BetterBlockPos pos = new BetterBlockPos(x, y, z);
                if (open(bsi, x, y, z)) {
                    out.add(pos);
                }
            }
        }
        return out;
    }

    static Vec3 hover(BetterBlockPos feet) {
        return new Vec3(feet.x + 0.5, feet.y + HOVER, feet.z + 0.5);
    }

    private boolean open(BlockStateInterface bsi, int x, int y, int z) {
        int bottom = ctx.world().dimensionType().minY();
        return y > bottom && y < bottom + ctx.world().dimensionType().height() + 16 && bsi.worldContainsLoadedChunk(x, z)
                && ctx.world().getWorldBorder().isWithinBounds(x + 0.5, z + 0.5) && fits(bsi, x, y, z) && fits(bsi, x, y + 1, z);
    }

    private boolean fits(BlockStateInterface bsi, int x, int y, int z) {
        BlockState state = bsi.get0(x, y, z);
        Block block = state.getBlock();
        if (block instanceof AirBlock) {
            return true;
        }
        if (block == Blocks.LAVA || block == Blocks.COBWEB || block == Blocks.POWDER_SNOW || block == Blocks.SWEET_BERRY_BUSH || block == Blocks.NETHER_PORTAL
                || block == Blocks.END_PORTAL || block == Blocks.END_GATEWAY || block instanceof BaseFireBlock) {
            return false; // sticky, hot, or a trip to somewhere else
        }
        return state.getCollisionShape(ctx.world(), new BlockPos(x, y, z)).isEmpty();
    }

    // one tick of the way there. false when it's stuck
    boolean fly() {
        LocalPlayer player = ctx.player();
        Vec3 pos = player.position();
        Vec3 to = hover(route.get(next));
        double away = Math.hypot(to.x - pos.x, to.z - pos.z);
        double up = Math.abs(to.y - pos.y);
        boolean last = next == route.size() - 1;
        // 0.01 because standing on the floor of the cell is fine too, that's exactly HOVER below
        if (last ? away <= ARRIVED && up <= HOVER + 0.01 && slow() : away <= PASSED && up <= PASSED) {
            next++;
            stuckTicks = 0;
            nearest = Double.MAX_VALUE;
            if (last) {
                return true;
            }
            to = hover(route.get(next));
            away = Math.hypot(to.x - pos.x, to.z - pos.z);
            up = Math.abs(to.y - pos.y);
        }
        if (away + up < nearest - 0.02) {
            nearest = away + up;
            stuckTicks = 0;
        } else if (++stuckTicks > STUCK_TICKS) {
            return false;
        }
        setFlying(true);
        // eyes on the cell the whole way, so the aim is in by the time we are
        baritone.getLookBehavior().updateTarget(RotationUtils.calcRotationFromVec3d(ctx.playerHead(), Vec3.atCenterOf(target), ctx.playerRotations()), false);
        Vec3 v = player.getDeltaMovement();
        float speed = player.getAbilities().getFlyingSpeed();
        FlightKeys keys = FlightKeys.toward(to.x - pos.x, to.y - pos.y, to.z - pos.z, v.x, v.y, v.z, baritone.getLookBehavior().pendingMoveYaw(),
                player.isSprinting() ? speed * 2 : speed, speed * FlightKeys.VERTICAL);
        InputOverrideHandler input = baritone.getInputOverrideHandler();
        input.steer(keys.left(), keys.forward());
        // Ask vanilla for sprint flight on the approach. Leave the last few
        // blocks to the braking controller, including turns through doorways.
        input.setInputForceState(Input.SPRINT, away > 3 && keys.forward() > 0.8F && Baritone.settings().allowSprint.value
                && !input.sprintLocked() && !input.settleActive());
        // up off the floor first, a tick of flying with both feet on it and vanilla calls it a landing
        input.setInputForceState(Input.JUMP, keys.up() || player.onGround());
        input.setInputForceState(Input.SNEAK, keys.down() && !player.onGround());
        return true;
    }

    private static double square(double d) {
        return d * d;
    }
}
