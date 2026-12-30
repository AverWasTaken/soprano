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

package baritone.command.defaults;

import static org.junit.Assert.assertEquals;

import java.util.List;
import org.junit.Test;

public class WaypointsRestoreTest {
    private static final List<String> DELETED = List.of("old", "newer", "newest");

    @Test
    public void restoreTakesTheLastOnes() {
        assertEquals(List.of("newer", "newest"), WaypointsCommand.newest(DELETED, 2));
        assertEquals(DELETED, WaypointsCommand.newest(DELETED, 99));
    }

    @Test
    public void aNegativeCountRestoresNothing() {
        // used to be an unhandled IllegalArgumentException out of subList
        assertEquals(List.of(), WaypointsCommand.newest(DELETED, -1));
    }
}
