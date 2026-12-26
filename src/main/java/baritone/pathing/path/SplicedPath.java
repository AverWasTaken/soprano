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
import baritone.api.utils.BetterBlockPos;
import baritone.utils.pathing.PathBase;

import java.util.*;

public class SplicedPath extends PathBase {

    private final List<BetterBlockPos> path;

    private final List<IMovement> movements;

    private final int numNodes;

    private final Goal goal;

    // positions through this index and movements strictly before it still belong to the first path
    final int joinIndex;

    private SplicedPath(List<BetterBlockPos> path, List<IMovement> movements, int numNodesConsidered, Goal goal, int joinIndex) {
        this.path = path;
        this.movements = movements;
        this.numNodes = numNodesConsidered;
        this.goal = goal;
        this.joinIndex = joinIndex;
        sanityCheck();
    }

    @Override
    public Goal getGoal() {
        return goal;
    }

    @Override
    public List<IMovement> movements() {
        return Collections.unmodifiableList(movements);
    }

    @Override
    public List<BetterBlockPos> positions() {
        return Collections.unmodifiableList(path);
    }

    @Override
    public int getNumNodesConsidered() {
        return numNodes;
    }

    @Override
    public int length() {
        return path.size();
    }

    public static Optional<SplicedPath> trySplice(IPath first, IPath second, boolean allowOverlapCutoff) {
        if (second == null || first == null) {
            return Optional.empty();
        }
        if (!first.getDest().equals(second.getSrc())) {
            return Optional.empty();
        }
        HashSet<BetterBlockPos> secondPos = new HashSet<>(second.positions());
        int firstPositionInSecond = -1;
        for (int i = 0; i < first.length() - 1; i++) { // overlap in the very last element is fine (and required) so only go up to first.length() - 1
            if (secondPos.contains(first.positions().get(i))) {
                firstPositionInSecond = i;
                break;
            }
        }
        if (firstPositionInSecond != -1) {
            if (!allowOverlapCutoff) {
                return Optional.empty();
            }
        } else {
            firstPositionInSecond = first.length() - 1;
        }
        int positionInSecond = second.positions().indexOf(first.positions().get(firstPositionInSecond));
        if (!allowOverlapCutoff && positionInSecond != 0) {
            throw new IllegalStateException("Paths to be spliced are overlapping incorrectly");
        }
        return Optional.of(join(first, second, firstPositionInSecond, positionInSecond));
    }

    static Optional<SplicedPath> trySpliceAtOverlap(IPath first, IPath second, int minIndex) {
        if (second == null || first == null || !first.getDest().equals(second.getSrc())) {
            return Optional.empty();
        }
        int cut = overlapCut(first.positions(), second.positions(), minIndex);
        if (cut == -1) {
            return Optional.empty();
        }
        return Optional.of(join(first, second, cut, second.positions().indexOf(first.positions().get(cut))));
    }

    /** A short way around some trouble, and then on with the path we already had. It's still on its way to the old goal. */
    public static Optional<SplicedPath> detour(IPath around, IPath rest) {
        return trySplice(around, rest, true).map(p -> new SplicedPath(p.path, p.movements, rest.getNumNodesConsidered(), rest.getGoal(), p.joinIndex));
    }

    private static SplicedPath join(IPath first, IPath second, int cut, int positionInSecond) {
        List<BetterBlockPos> positions = new ArrayList<>(first.positions().subList(0, cut + 1));
        List<IMovement> movements = new ArrayList<>(first.movements().subList(0, cut));
        positions.addAll(second.positions().subList(positionInSecond + 1, second.length()));
        movements.addAll(second.movements().subList(positionInSecond, second.length() - 1));
        return new SplicedPath(positions, movements, first.getNumNodesConsidered() + second.getNumNodesConsidered(), first.getGoal(), cut);
    }

    // the first index of first, at or after from, where second (which starts at first's end) comes back onto first and the
    // rest of second after it stays off first[..cut], so the splice can't loop. -1 if there's no such place. first's own
    // end doesn't count, that's the plain splice
    static int overlapCut(List<BetterBlockPos> first, List<BetterBlockPos> second, int from) {
        int end = first.size() - 1;
        if (from >= end || second.size() < 2) {
            return -1;
        }
        Map<BetterBlockPos, Integer> inSecond = new HashMap<>();
        for (int j = 1; j < second.size(); j++) {
            inSecond.put(second.get(j), j);
        }
        // join after the last visit to a node we're keeping. a rejected junction is already before that visit,
        // so keeping it too can't push the limit any further
        int lastVisit = 0;
        for (int i = 0; i < from; i++) {
            lastVisit = Math.max(lastVisit, inSecond.getOrDefault(first.get(i), 0));
        }
        for (int cut = Math.max(0, from); cut < end; cut++) {
            if (inSecond.getOrDefault(first.get(cut), 0) > lastVisit) {
                return cut;
            }
        }
        return -1;
    }
}
