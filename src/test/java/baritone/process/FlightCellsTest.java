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

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.utils.BetterBlockPos;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FlightCellsTest {

    private static final BetterBlockPos FEET = new BetterBlockPos(20, 12, 20);

    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    @Test
    public void aSingleHoverCanCoverTheDeck() {
        List<BetterBlockPos> deck = new ArrayList<>();
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 3; z++) deck.add(new BetterBlockPos(x, 12, z));
        }
        assertEquals(12, CreativeFlight.coverage(new BetterBlockPos(2, 13, 1), 1.82, 5, deck));
        // Three blocks out we still reach all four centres in the first row.
        assertEquals(4, CreativeFlight.coverage(new BetterBlockPos(2, 13, -3), 1.82, 5, deck));
        assertEquals(0, CreativeFlight.coverage(new BetterBlockPos(2, 13, -4), 1.82, 5, deck));
        assertEquals(0, CreativeFlight.coverage(new BetterBlockPos(2, 7, 1), 1.82, 5, deck));
    }

    @Test
    public void aBusyLayerCannotHideTheOnlyCorrectStairFacing() {
        List<CreativeFlight.Spot> spots = new ArrayList<>();
        spots.add(new CreativeFlight.Spot(FEET, 1, 0));
        for (int i = 0; i < 48; i++) {
            BetterBlockPos wrongSide = new BetterBlockPos(21 + i % 3, 12 + i / 18, 17 + i / 3 % 6);
            spots.add(new CreativeFlight.Spot(wrongSide, 2, 4));
        }
        assertEquals(List.of(FEET), CreativeFlight.views(spots, eye -> eye.x < 21));
    }

    // 40x40, ten high
    private static List<BetterBlockPos> solid() {
        List<BetterBlockPos> all = new ArrayList<>();
        for (int y = 0; y < 10; y++) {
            for (int x = 0; x < 40; x++) {
                for (int z = 0; z < 40; z++) {
                    all.add(new BetterBlockPos(x, y, z));
                }
            }
        }
        return all;
    }

    @Test
    public void aSolidBuildIsWorkedOnFromTheBottomAndNotAllAtOnce() {
        List<BetterBlockPos> picked = BuilderProcess.pickFlightCells(solid(), FEET, p -> false, p -> false);
        assertEquals(600, picked.size());
        assertTrue(picked.stream().allMatch(p -> p.y == 0));
        assertTrue(picked.contains(new BetterBlockPos(20, 0, 20)));
    }

    @Test
    public void whatIsInTheWayGetsPickedHoweverHighItIs() {
        List<BetterBlockPos> picked = BuilderProcess.pickFlightCells(solid(), FEET, p -> p.y == 9, p -> false);
        assertEquals(64, picked.stream().filter(p -> p.y == 9).count());
        assertTrue(picked.contains(new BetterBlockPos(20, 9, 20)));
        assertEquals(600, picked.stream().filter(p -> p.y == 0).count());
    }

    // a floor of double slabs used to be all it ever looked at
    @Test
    public void cellsWithNoLuckDontCrowdOutTheRest() {
        List<BetterBlockPos> picked = BuilderProcess.pickFlightCells(solid(), FEET, p -> false, p -> p.y == 0);
        assertFalse(picked.isEmpty());
        assertTrue(picked.stream().allMatch(p -> p.y == 1));
    }

    @Test
    public void aSmallBuildIsAllOfIt() {
        List<BetterBlockPos> all = solid().subList(0, 50);
        assertEquals(all, BuilderProcess.pickFlightCells(all, FEET, p -> false, p -> true));
    }
}
