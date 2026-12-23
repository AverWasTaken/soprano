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
import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class FlightRouteTest {

    private static final FlightRoute.Open AIR = (x, y, z) -> true;

    private static BetterBlockPos at(int x, int y, int z) {
        return new BetterBlockPos(x, y, z);
    }

    @Test
    public void openAirIsOneStraightShot() {
        assertEquals(List.of(at(20, 64, 7)), FlightRoute.find(AIR, at(0, 64, 0), Set.of(at(20, 64, 7)), 6000));
        assertEquals(List.of(at(4, 69, 3)), FlightRoute.find(AIR, at(0, 64, 0), Set.of(at(4, 69, 3)), 6000));
    }

    @Test
    public void alreadyThereIsNoWayAtAll() {
        assertEquals(List.of(), FlightRoute.find(AIR, at(0, 64, 0), Set.of(at(0, 64, 0)), 100));
        assertNull(FlightRoute.find(AIR, at(0, 64, 0), Set.of(), 100));
    }

    @Test
    public void takesTheNearestSpot() {
        List<BetterBlockPos> route = FlightRoute.find(AIR, at(0, 64, 0), Set.of(at(30, 64, 0), at(0, 64, 5)), 6000);
        assertEquals(at(0, 64, 5), route.get(route.size() - 1));
    }

    @Test
    public void goesThroughTheOnlyHoleInAWall() {
        // a wall at x 5 with a hole for exactly one player
        FlightRoute.Open wall = (x, y, z) -> x != 5 || (y == 70 && z == 3);
        List<BetterBlockPos> route = FlightRoute.find(wall, at(0, 64, 0), Set.of(at(10, 64, 0)), 20000);
        assertNotNull(route);
        assertEquals(at(10, 64, 0), route.get(route.size() - 1));
        BetterBlockPos before = at(0, 64, 0);
        boolean through = false;
        for (BetterBlockPos pos : route) {
            assertTrue(before + " to " + pos + " clips the wall", FlightRoute.straight(wall, before, pos) || pos.distSqr(before) <= 2);
            through |= before.x < 5 && pos.x >= 5 && pos.y == 70 && pos.z == 3 || before.x == 5;
            before = pos;
        }
        assertTrue(through);
    }

    @Test
    public void doesNotCutACorner() {
        FlightRoute.Open post = (x, y, z) -> !(x == 1 && z == 0);
        assertTrue(!FlightRoute.straight(post, at(0, 64, 0), at(2, 64, 1)));
        List<BetterBlockPos> route = FlightRoute.find(post, at(0, 64, 0), Set.of(at(1, 64, 1)), 1000);
        assertEquals(at(1, 64, 1), route.get(route.size() - 1));
        assertTrue(route.size() > 1);
    }

    @Test
    public void givesUpOnASealedRoom() {
        FlightRoute.Open room = (x, y, z) -> Math.abs(x) < 4 && Math.abs(z) < 4 && y >= 64 && y < 67;
        assertNull(FlightRoute.find(room, at(0, 64, 0), Set.of(at(10, 64, 0)), 6000));
    }

    @Test
    public void givesUpOnTheBudgetToo() {
        FlightRoute.Open bowl = (x, y, z) -> x < 20 || y > 300;
        assertNull(FlightRoute.find(bowl, at(0, 64, 0), Set.of(at(30, 64, 0)), 2000));
    }

    // a house with the door shut, the sky starts at 70
    @Test
    public void knowsWhenItsShutIn() {
        FlightRoute.Open sky = (x, y, z) -> y >= 70;
        FlightRoute.Open house = (x, y, z) -> y >= 70 || Math.abs(x) < 4 && Math.abs(z) < 4 && y >= 64 && y < 67;
        LongSet pocket = FlightRoute.pocket(house, at(0, 64, 0), sky, 3000);
        assertEquals(7 * 7 * 3, pocket.size());
        assertTrue(pocket.contains(FlightRoute.key(at(3, 66, -3))));
        FlightRoute.Open chimney = (x, y, z) -> house.at(x, y, z) || x == 2 && z == 2 && y >= 64;
        assertNull(FlightRoute.pocket(chimney, at(0, 64, 0), sky, 3000));
        assertNull(FlightRoute.pocket(AIR, at(0, 0, 0), sky, 500));
    }
}
