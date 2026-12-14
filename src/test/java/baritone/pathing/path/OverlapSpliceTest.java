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

package baritone.pathing.path;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.pathing.calc.IPath;
import baritone.api.utils.BetterBlockPos;
import baritone.behavior.PathingBehavior;
import baritone.utils.BlockStateInterface;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static baritone.pathing.path.SplicedPathTest.FakePath;
import static baritone.pathing.path.SplicedPathTest.LINE;
import static baritone.pathing.path.SplicedPathTest.at;
import static baritone.pathing.path.SplicedPathTest.line;
import static baritone.pathing.path.SplicedPathTest.of;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class OverlapSpliceTest {

    private static final IPath CURRENT = new FakePath(LINE);
    // back to 8, then off to the side
    private static final List<BetterBlockPos> BACK_TO_8 = of(at(10, 0), at(9, 0), at(8, 0), at(8, 1), at(8, 2));

    private static sun.misc.Unsafe unsafe;
    private static PathingBehavior behavior;

    @BeforeClass
    public static void boot() throws Exception {
        ItemFixture.boot();
        // the executor only needs the owner for its context here. don't start a client to supply one
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        unsafe = (sun.misc.Unsafe) field.get(null);
        behavior = (PathingBehavior) unsafe.allocateInstance(PathingBehavior.class);
    }

    private static Field field(String name) throws Exception {
        Field f = PathExecutor.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static PathExecutor atStep(int position) throws Exception {
        PathExecutor executor = new PathExecutor(behavior, CURRENT);
        field("pathPosition").setInt(executor, position);
        return executor;
    }

    private static PathExecutor nextPath() {
        return new PathExecutor(behavior, new FakePath(BACK_TO_8));
    }

    @Test
    public void settingOffIsThePlainSplice() throws Exception {
        PathExecutor current = atStep(3);
        assertSame(current, current.trySplice(nextPath()));
        IPath clean = new FakePath(of(at(10, 0), at(11, 0), at(12, 0)));
        assertSame(current, current.trySpliceAtOverlap(new PathExecutor(behavior, clean), at(3, 0)));
        assertEquals(SplicedPath.trySplice(CURRENT, clean, false).orElseThrow().positions(),
                current.trySplice(new PathExecutor(behavior, clean)).getPath().positions());
    }

    @Test
    public void overlapKeepsTheActiveStepAndRechecksItsNewNeighbors() throws Exception {
        PathExecutor current = atStep(3);
        field("sprintNextTick").setBoolean(current, true);
        field("costEstimateIndex").set(current, 3);
        field("currentMovementOriginalCostEstimate").set(current, 4.5);
        field("carefulAt").setInt(current, 3);
        for (String key : List.of("guardTicks", "hopWaits", "ticksOnCurrent", "ticksAway")) {
            field(key).setInt(current, 4);
        }
        field("boatRefusedUntil").setInt(current, 10);
        field("shortcutCooldownEnd").setInt(current, 9);
        HighWater water = (HighWater) field("highWater").get(current);
        water.tick(5, 4, 100);
        PathExecutor joined = current.trySpliceAtOverlap(nextPath(), at(3, 0));
        assertEquals(at(8, 1), joined.getPath().positions().get(9));
        assertEquals(3, joined.getPosition());
        assertSame(CURRENT.movements().get(3), joined.getPath().movements().get(3));
        assertTrue(joined.isSprinting());
        assertSame(field("timer").get(current), field("timer").get(joined));
        assertSame(water, field("highWater").get(joined));
        assertEquals(5, water.high());
        for (String key : List.of("guardTicks", "hopWaits", "ticksOnCurrent", "ticksAway", "costEstimateIndex", "currentMovementOriginalCostEstimate")) {
            assertEquals(key, field(key).get(current), field(key).get(joined));
        }
        assertEquals(-1, field("carefulAt").getInt(joined));
        assertTrue(field("recheckLookahead").getBoolean(joined));
        assertEquals(7, field("boatRefusedUntil").getInt(joined));
        assertEquals(8, field("shortcutCooldownEnd").getInt(joined));
    }

    @Test
    public void forgetsHighWaterOnADiscardedMovement() throws Exception {
        PathExecutor current = atStep(7);
        HighWater water = (HighWater) field("highWater").get(current);
        water.tick(8, 4, 100);
        PathExecutor joined = current.trySpliceAtOverlap(nextPath(), at(7, 0));
        assertEquals(-1, ((HighWater) field("highWater").get(joined)).high());
    }

    @Test
    public void leavesTheHandoffToTheExecutorWhenAlreadyOnNextOrOffCourse() throws Exception {
        PathExecutor current = atStep(8);
        assertSame(current, current.trySpliceAtOverlap(nextPath(), at(8, 0)));
        PathExecutor before = atStep(7);
        assertSame(before, before.trySpliceAtOverlap(nextPath(), at(7, 1)));
        assertEquals(at(8, 1), before.trySpliceAtOverlap(nextPath(), at(7, 0)).getPath().positions().get(9));
    }

    @Test
    public void activeFlightBoatOrShortcutKeepsControl() throws Exception {
        for (String owner : List.of("flight", "boat", "groundShortcut")) {
            PathExecutor current = atStep(3);
            Field f = field(owner);
            f.set(current, unsafe.allocateInstance(f.getType()));
            assertFalse(current.canSwitchPath());
            assertSame(current, current.trySpliceAtOverlap(nextPath(), at(3, 0)));
        }
    }

    private static class Chunks extends BlockStateInterface {
        boolean loaded;

        Chunks() {
            super(null, -64, 384);
        }

        @Override
        public boolean worldContainsLoadedChunk(int x, int z) {
            return loaded;
        }
    }

    @Test
    public void earlierSearchCanFindAForkBeforeWePassIt() throws Exception {
        // 210 ticks left, fork 100 ticks away, search takes 80. the normal window would miss the turn
        PathExecutor current = atStep(3);
        Chunks chunks = new Chunks();
        chunks.loaded = true;
        assertFalse(current.shouldPlanAhead(210, 150, false, 4000, chunks));
        assertFalse(current.shouldPlanAhead(230, 150, true, 4000, chunks));
        assertTrue(current.shouldPlanAhead(210, 150, true, 4000, chunks));
        assertFalse(current.shouldPlanAhead(180, 150, true, 4000, chunks));
        assertFalse(current.shouldPlanAhead(150, 150, true, 4000, chunks));
        assertTrue(current.shouldPlanAhead(149, 150, true, 4000, chunks));
        assertTrue(current.shouldPlanAhead(149, 150, false, 4000, chunks));
    }

    @Test
    public void earlierResultCanCutAtATurnTheNormalResultHasPassed() {
        IPath straight = new FakePath(line(0, 211)); // one tick per step, excluding the active movement
        List<BetterBlockPos> back = new ArrayList<>(line(100, 211));
        Collections.reverse(back);
        back.add(at(100, 1));
        IPath next = new FakePath(back);
        Chunks chunks = new Chunks();
        chunks.loaded = true;
        for (boolean early : new boolean[]{false, true}) {
            PathExecutor current = new PathExecutor(behavior, straight);
            int pos = 0;
            while (pos < 211 && !current.shouldPlanAhead(straight.ticksRemainingFrom(pos + 1), 150, early, 4000, chunks)) {
                pos++;
            }
            assertEquals(early ? 0 : 61, pos);
            int whenReady = pos + 80;
            assertEquals(early, SplicedPath.trySpliceAtOverlap(straight, next, whenReady + 1).isPresent());
        }
    }

    @Test
    public void earlyWindowRequiresLoadedEndAndNeverMoreThanDoublesLookahead() throws Exception {
        PathExecutor current = atStep(3);
        Chunks chunks = new Chunks();
        assertFalse(current.shouldPlanAhead(39, 20, true, 4000, chunks));
        assertTrue(current.shouldPlanAhead(19, 20, true, 4000, chunks));
        chunks.loaded = true;
        assertFalse(current.shouldPlanAhead(0, 0, true, 4000, chunks));
        assertFalse(current.shouldPlanAhead(40, 20, true, 4000, chunks));
        assertTrue(current.shouldPlanAhead(39, 20, true, 4000, chunks));
    }

    @Test
    public void changingTheEndpointOpensANewEarlyWindow() throws Exception {
        PathExecutor current = atStep(3);
        Chunks chunks = new Chunks();
        chunks.loaded = true;
        assertTrue(current.shouldPlanAhead(210, 150, true, 4000, chunks));
        PathExecutor empty = new PathExecutor(behavior, new FakePath(of(at(10, 0))));
        PathExecutor unchanged = current.trySplice(empty);
        assertFalse(unchanged.shouldPlanAhead(210, 150, true, 4000, chunks));
        PathExecutor joined = unchanged.trySpliceAtOverlap(nextPath(), at(3, 0));
        assertTrue(joined.shouldPlanAhead(210, 150, true, 4000, chunks));
    }

    @Test
    public void feetOnTheGuessPausesEitherWay() {
        // the old rule, untouched
        assertTrue(PathExecutor.backtrackPause(LINE, 8, at(9, 0), BACK_TO_8, false));
        assertTrue(PathExecutor.backtrackPause(LINE, 8, at(9, 0), BACK_TO_8, true));
        // the guess's first node is our own end, standing there is not a backtrack
        assertFalse(PathExecutor.backtrackPause(LINE, 9, at(10, 0), BACK_TO_8, true));
    }

    @Test
    public void shortGuessNeverPauses() {
        assertFalse(PathExecutor.backtrackPause(LINE, 9, at(9, 0), of(at(10, 0), at(9, 0)), true));
    }

    @Test
    public void guessThatComesBackPastUsPauses() {
        // it runs back to 2 and leaves from there. we're at 5, feet in a corner cell off the line (a diagonal cut, say)
        List<BetterBlockPos> back = of(at(10, 0), at(9, 0), at(8, 0), at(7, 0), at(6, 0), at(5, 0), at(4, 0), at(3, 0), at(2, 0), at(2, 1));
        BetterBlockPos corner = at(5, 1);
        assertFalse(PathExecutor.backtrackPause(LINE, 5, corner, back, false));
        assertTrue(PathExecutor.backtrackPause(LINE, 5, corner, back, true));
    }

    @Test
    public void guessThatSkipsOurNodePauses() {
        // cuts the corner around the node we're on, so feet aren't in it, but it still goes from ahead of us to behind us
        List<BetterBlockPos> back = of(at(10, 0), at(9, 0), at(8, 0), at(7, 0), at(6, 0), at(5, 1), at(4, 0), at(3, 0), at(3, 1));
        assertFalse(PathExecutor.backtrackPause(LINE, 5, at(5, 0), back, false));
        assertTrue(PathExecutor.backtrackPause(LINE, 5, at(5, 0), back, true));
    }

    @Test
    public void junctionAheadDoesNotPause() {
        // rejoins at 8 and leaves from there. we're at 3 and still have to walk to 8, the splice takes it from there
        assertFalse(PathExecutor.backtrackPause(LINE, 3, at(3, 0), BACK_TO_8, true));
    }

    @Test
    public void junctionAheadThatCrossesTheWalkedPartDoesNotPause() {
        // it leaves from 8 and later crosses at 2. we still have to walk to 8
        List<BetterBlockPos> crossing = of(at(10, 0), at(9, 0), at(8, 0), at(8, 1), at(5, 1), at(2, 0), at(2, -1));
        assertFalse(PathExecutor.backtrackPause(LINE, 5, at(5, 0), crossing, true));
        assertFalse(PathExecutor.backtrackPause(LINE, 5, at(5, 0), crossing, false));
    }

    @Test
    public void nextStepIsTheForkAndTheLongWayRoundIsNotABacktrack() {
        List<BetterBlockPos> crossing = of(at(10, 0), at(9, 0), at(8, 0), at(8, 1), at(7, 1), at(6, 1), at(6, 0));
        assertFalse(PathExecutor.backtrackPause(LINE, 7, at(7, 0), crossing, true));
    }

    @Test
    public void guessThatOnlyCrossesBehindDoesNotPause() {
        // never touches the part ahead of us
        List<BetterBlockPos> around = of(at(10, 0), at(10, 1), at(6, 1), at(2, 1), at(2, 0), at(2, -1));
        assertFalse(PathExecutor.backtrackPause(LINE, 5, at(5, 0), around, true));
    }

    @Test
    public void someoneElsesSearchOnlyGetsTheOldRule() {
        // a search that isn't planning ahead from our end, e.g. one about to be called stale
        List<BetterBlockPos> other = of(at(20, 0), at(9, 0), at(8, 0), at(7, 0), at(6, 0), at(5, 1), at(4, 0), at(3, 0));
        assertFalse(PathExecutor.backtrackPause(LINE, 5, at(5, 0), other, true));
        assertTrue(PathExecutor.backtrackPause(LINE, 6, at(6, 0), other, true));
    }
}
