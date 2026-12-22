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

package baritone.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FlightClickTest {
    @Test
    public void onlyTheNormalIntervalSpeedsUpForFlightBlocks() {
        assertEquals(2, BlockPlaceHelper.flightInterval(4, true));
        assertEquals(4, BlockPlaceHelper.flightInterval(4, false));
        for (int custom : new int[]{1, 2, 3, 5, 10}) {
            assertEquals(custom, BlockPlaceHelper.flightInterval(custom, true));
            assertEquals(custom, BlockPlaceHelper.flightInterval(custom, false));
        }
    }
}
