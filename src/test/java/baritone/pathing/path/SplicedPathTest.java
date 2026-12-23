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

import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.movement.IMovement;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import net.minecraft.core.BlockPos;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class SplicedPathTest {

    // the current segment: a straight run along x from 0 to 10, which is its dead end
    static final List<BetterBlockPos> LINE = line(0, 10);

    static BetterBlockPos at(int x, int z) {
        return new BetterBlockPos(x, 64, z);
    }

    static List<BetterBlockPos> line(int from, int to) {
        List<BetterBlockPos> out = new ArrayList<>();
        for (int x = from; x <= to; x++) {
            out.add(at(x, 0));
        }
        return out;
    }

    static List<BetterBlockPos> of(BetterBlockPos... positions) {
        return Arrays.asList(positions);
    }

    @Test
    public void plainSpliceStillRefusesAnyOverlap() {
        // what the executor always did: the next path walks back to 8 and leaves from there, so no splice at all
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0), at(8, 1), at(8, 2)));
        assertFalse(SplicedPath.trySplice(current, next, false).isPresent());
    }

    @Test
    public void cutsWhereTheNextPathRejoinsAhead() {
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0), at(8, 1), at(8, 2), at(8, 3)));
        SplicedPath spliced = SplicedPath.trySpliceAtOverlap(current, next, 3).orElseThrow();
        List<BetterBlockPos> expected = new ArrayList<>(line(0, 8));
        expected.addAll(of(at(8, 1), at(8, 2), at(8, 3)));
        assertEquals(expected, spliced.positions());
        assertEquals(next.getDest(), spliced.getDest());
        // the movements up to the cut are the very same objects, the executor might be in the middle of one of them
        for (int i = 0; i < 8; i++) {
            assertSame(current.movements().get(i), spliced.movements().get(i));
        }
        assertSame(next.movements().get(2), spliced.movements().get(8));
        assertEquals(spliced.positions().size(), spliced.movements().size() + 1);
    }

    @Test
    public void cutCanBeRightAtMinIndexButNotBehindIt() {
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0), at(8, 1)));
        assertTrue(SplicedPath.trySpliceAtOverlap(current, next, 8).isPresent());
        // standing past 8 already, cutting there would rewind the executor. that's a turnaround, not a splice
        assertFalse(SplicedPath.trySpliceAtOverlap(current, next, 9).isPresent());
    }

    @Test
    public void routeBackPastTheMinIndexIsNotACut() {
        IPath current = new FakePath(LINE);
        // goes all the way back to 6 and leaves from there
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0), at(7, 0), at(6, 0), at(6, 1)));
        // with the cut held at 7 or later, every place it rejoins has more of the old path after it
        assertFalse(SplicedPath.trySpliceAtOverlap(current, next, 7).isPresent());
        assertEquals(-1, SplicedPath.overlapCut(current.positions(), next.positions(), 7));
        // from further back it's the junction at 6
        assertEquals(6, SplicedPath.overlapCut(current.positions(), next.positions(), 2));
    }

    @Test
    public void routeThatCrossesTheWalkedPartIsNotACut() {
        IPath current = new FakePath(LINE);
        // back to 8, off sideways, and then through the old path at 2 on its way somewhere else. spliced, 2 would be in
        // there twice
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0), at(8, 1), at(5, 1), at(2, 0), at(2, -1)));
        assertEquals(-1, SplicedPath.overlapCut(current.positions(), next.positions(), 5));
        assertFalse(SplicedPath.trySpliceAtOverlap(current, next, 5).isPresent());
    }

    @Test
    public void joinMustFollowTheLastVisitToKeptHistory() {
        // 5 would repeat 2, but 7 skips the whole detour including that second visit
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(5, 0), at(2, 0), at(7, 0), at(7, 1)));
        SplicedPath joined = SplicedPath.trySpliceAtOverlap(current, next, 4).orElseThrow();
        assertEquals(7, joined.joinIndex);
        assertEquals(line(0, 7), joined.positions().subList(0, 8));
        assertSame(next.movements().get(3), joined.movements().get(7));
    }

    @Test
    public void landingExactlyAtTheNewEndAddsNoExtraMovement() {
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0)));
        SplicedPath joined = SplicedPath.trySpliceAtOverlap(current, next, 8).orElseThrow();
        assertEquals(line(0, 8), joined.positions());
        assertEquals(current.movements().subList(0, 8), joined.movements());
    }

    @Test
    public void noOverlapIsNotACut() {
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(11, 0), at(12, 0)));
        assertEquals(-1, SplicedPath.overlapCut(current.positions(), next.positions(), 0));
        assertFalse(SplicedPath.trySpliceAtOverlap(current, next, 0).isPresent());
        assertTrue(SplicedPath.trySplice(current, next, false).isPresent());
    }

    @Test
    public void endsHaveToMeet() {
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(9, 0), at(8, 0), at(8, 1)));
        assertFalse(SplicedPath.trySpliceAtOverlap(current, next, 0).isPresent());
        assertFalse(SplicedPath.trySpliceAtOverlap(current, null, 0).isPresent());
    }

    @Test
    public void earliestRejoinWins() {
        IPath current = new FakePath(LINE);
        IPath next = new FakePath(of(at(10, 0), at(9, 0), at(8, 0), at(7, 0), at(7, 1)));
        // 9 and 8 are on the way back too, but 7 cuts the most out
        Optional<SplicedPath> spliced = SplicedPath.trySpliceAtOverlap(current, next, 1);
        assertEquals(at(7, 1), spliced.orElseThrow().positions().get(8));
        assertEquals(9, spliced.get().length());
    }

    static final class FakeMovement implements IMovement {
        final BetterBlockPos src;
        final BetterBlockPos dest;

        FakeMovement(BetterBlockPos src, BetterBlockPos dest) {
            this.src = src;
            this.dest = dest;
        }

        @Override
        public double getCost() {
            return 1;
        }

        @Override
        public MovementStatus update() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void reset() {
        }

        @Override
        public void resetBlockCache() {
        }

        @Override
        public boolean safeToCancel() {
            return true;
        }

        @Override
        public boolean calculatedWhileLoaded() {
            return true;
        }

        @Override
        public BetterBlockPos getSrc() {
            return src;
        }

        @Override
        public BetterBlockPos getDest() {
            return dest;
        }

        @Override
        public BlockPos getDirection() {
            return dest.subtract(src);
        }
    }

    static final class FakePath implements IPath {
        final List<BetterBlockPos> positions;
        final List<IMovement> movements = new ArrayList<>();

        FakePath(List<BetterBlockPos> positions) {
            this.positions = positions;
            for (int i = 0; i < positions.size() - 1; i++) {
                movements.add(new FakeMovement(positions.get(i), positions.get(i + 1)));
            }
        }

        @Override
        public List<IMovement> movements() {
            return movements;
        }

        @Override
        public List<BetterBlockPos> positions() {
            return positions;
        }

        @Override
        public Goal getGoal() {
            return null;
        }

        @Override
        public int getNumNodesConsidered() {
            return 0;
        }
    }
}
