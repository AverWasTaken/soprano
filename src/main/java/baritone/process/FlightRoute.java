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

import baritone.api.utils.BetterBlockPos;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

// the way through the air for CreativeFlight. A* over the cells our feet could be in, no movements and no costs of
// anything but distance: nothing gets broken and nothing gets placed, that's the whole point of flying
final class FlightRoute {

    // does a player fit with their feet in this cell. two blocks of air, and nothing in them we'd rather not touch
    @FunctionalInterface
    interface Open {
        boolean at(int x, int y, int z);
    }

    // going up is 0.375 a tick, sideways 0.544
    static final double UP_COST = 1.45;
    private static final double DIAGONAL = Math.sqrt(2);
    // a bit greedy. open air has a million equally short ways through it and plain A* looks at every one of them
    private static final double GREED = 1.2;
    // the biggest box of air worth checking cell by cell for a straight shot
    private static final int BOX_CELLS = 600;
    // half a player plus a bit for the steering
    private static final double HALF_WIDTH = 0.4;

    // dx, dy, dz. diagonals only sideways, both corners have to be open for those
    private static final int[][] STEPS = {
            {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {1, 0, 1}, {1, 0, -1}, {-1, 0, 1}, {-1, 0, -1}
    };

    private FlightRoute() {
    }

    private record Node(BetterBlockPos pos, double cost, double estimate) {
    }

    // waypoints from from (not included) to the cheapest goal. empty = already there, null = no way through within
    // maxNodes. from itself never has to be open, we're in it
    static List<BetterBlockPos> find(Open open, BetterBlockPos from, Collection<BetterBlockPos> goals, int maxNodes) {
        if (goals.isEmpty()) {
            return null;
        }
        if (goals.contains(from)) {
            return List.of();
        }
        Open cached = cached(open);
        Long2DoubleOpenHashMap best = new Long2DoubleOpenHashMap();
        best.defaultReturnValue(Double.MAX_VALUE);
        Long2LongOpenHashMap cameFrom = new Long2LongOpenHashMap();
        PriorityQueue<Node> todo = new PriorityQueue<>((a, b) -> Double.compare(a.estimate, b.estimate));
        best.put(key(from), 0);
        todo.add(new Node(from, 0, 0));
        int looked = 0;
        while (!todo.isEmpty()) {
            Node node = todo.poll();
            if (node.cost > best.get(key(node.pos))) {
                continue; // a cheaper way here turned up since
            }
            if (goals.contains(node.pos)) {
                return smooth(cached, from, walkBack(cameFrom, from, node.pos));
            }
            if (++looked > maxNodes) {
                return null;
            }
            for (int[] step : STEPS) {
                BetterBlockPos next = new BetterBlockPos(node.pos.x + step[0], node.pos.y + step[1], node.pos.z + step[2]);
                if (!cached.at(next.x, next.y, next.z)) {
                    continue;
                }
                boolean diagonal = step[0] != 0 && step[2] != 0;
                if (diagonal && !(cached.at(next.x, next.y, node.pos.z) && cached.at(node.pos.x, next.y, next.z))) {
                    continue;
                }
                double cost = node.cost + (step[1] != 0 ? UP_COST : diagonal ? DIAGONAL : 1);
                if (cost < best.get(key(next))) {
                    best.put(key(next), cost);
                    cameFrom.put(key(next), key(node.pos));
                    todo.add(new Node(next, cost, cost + GREED * nearest(next, goals)));
                }
            }
        }
        return null;
    }

    // the air we're shut in with, null if we aren't: it goes on past maxCells, or somewhere in it there's a way out
    static LongSet pocket(Open open, BetterBlockPos from, Open wayOut, int maxCells) {
        LongSet cells = new LongOpenHashSet();
        ArrayDeque<BetterBlockPos> todo = new ArrayDeque<>();
        cells.add(key(from));
        todo.add(from);
        while (!todo.isEmpty()) {
            BetterBlockPos at = todo.poll();
            if (cells.size() > maxCells || wayOut.at(at.x, at.y, at.z)) {
                return null;
            }
            for (int[] step : STEPS) {
                if (step[0] != 0 && step[2] != 0) {
                    continue;
                }
                BetterBlockPos next = new BetterBlockPos(at.x + step[0], at.y + step[1], at.z + step[2]);
                if (open.at(next.x, next.y, next.z) && cells.add(key(next))) {
                    todo.add(next);
                }
            }
        }
        return cells;
    }

    static double distance(BetterBlockPos a, BetterBlockPos b) {
        int dx = Math.abs(a.x - b.x);
        int dz = Math.abs(a.z - b.z);
        return Math.max(dx, dz) + (DIAGONAL - 1) * Math.min(dx, dz) + UP_COST * Math.abs(a.y - b.y);
    }

    private static double nearest(BetterBlockPos pos, Collection<BetterBlockPos> goals) {
        double min = Double.MAX_VALUE;
        for (BetterBlockPos goal : goals) {
            min = Math.min(min, distance(pos, goal));
        }
        return min;
    }

    private static List<BetterBlockPos> walkBack(Long2LongOpenHashMap cameFrom, BetterBlockPos from, BetterBlockPos end) {
        List<BetterBlockPos> out = new ArrayList<>();
        BetterBlockPos at = end;
        while (!at.equals(from)) {
            out.add(at);
            at = BetterBlockPos.deserializeFromLong(cameFrom.get(key(at)));
        }
        Collections.reverse(out);
        return out;
    }

    // every corner is a stop, so only the ones that matter stay
    static List<BetterBlockPos> smooth(Open open, BetterBlockPos from, List<BetterBlockPos> cells) {
        List<BetterBlockPos> out = new ArrayList<>();
        BetterBlockPos at = from;
        int i = 0;
        while (i < cells.size()) {
            int far = i;
            for (int j = cells.size() - 1; j > i; j--) {
                if (straight(open, at, cells.get(j))) {
                    far = j;
                    break;
                }
            }
            at = cells.get(far);
            out.add(at);
            i = far + 1;
        }
        return out;
    }

    // can we just hold the keys till we're there. up and sideways don't take the same time, so off the flat it isn't a
    // straight line we fly, and only a whole box of air is safe
    static boolean straight(Open open, BetterBlockPos a, BetterBlockPos b) {
        return a.y == b.y ? flatLine(open, a, b) : boxOpen(open, a, b);
    }

    private static boolean boxOpen(Open open, BetterBlockPos a, BetterBlockPos b) {
        long cells = (Math.abs(a.x - b.x) + 1L) * (Math.abs(a.y - b.y) + 1L) * (Math.abs(a.z - b.z) + 1L);
        if (cells > BOX_CELLS) {
            return false;
        }
        for (int x = Math.min(a.x, b.x); x <= Math.max(a.x, b.x); x++) {
            for (int y = Math.min(a.y, b.y); y <= Math.max(a.y, b.y); y++) {
                for (int z = Math.min(a.z, b.z); z <= Math.max(a.z, b.z); z++) {
                    if (!(x == a.x && y == a.y && z == a.z) && !open.at(x, y, z)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean flatLine(Open open, BetterBlockPos a, BetterBlockPos b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        int samples = (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dz)) * 5);
        for (int i = 1; i <= samples; i++) {
            double x = a.x + 0.5 + dx * i / samples;
            double z = a.z + 0.5 + dz * i / samples;
            for (int c = 0; c < 4; c++) {
                int cx = (int) Math.floor(x + ((c & 1) == 0 ? -HALF_WIDTH : HALF_WIDTH));
                int cz = (int) Math.floor(z + ((c & 2) == 0 ? -HALF_WIDTH : HALF_WIDTH));
                if (!(cx == a.x && cz == a.z) && !open.at(cx, a.y, cz)) {
                    return false;
                }
            }
        }
        return true;
    }

    // the search asks about every cell from up to ten sides
    private static Open cached(Open open) {
        Long2ByteOpenHashMap known = new Long2ByteOpenHashMap();
        return (x, y, z) -> {
            long key = BetterBlockPos.serializeToLong(x, y, z);
            byte was = known.get(key);
            if (was == 0) {
                was = (byte) (open.at(x, y, z) ? 1 : 2);
                known.put(key, was);
            }
            return was == 1;
        };
    }

    static long key(BetterBlockPos pos) {
        return BetterBlockPos.serializeToLong(pos.x, pos.y, pos.z);
    }
}
