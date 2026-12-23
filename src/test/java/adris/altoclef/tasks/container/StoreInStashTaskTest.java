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

package adris.altoclef.tasks.container;

import adris.altoclef.util.helpers.ItemFixture;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.*;

// which stash containers are worth the walk. full only counts when we saw it full ourselves this run
public class StoreInStashTaskTest {

    // the task's container list names blocks, so the registries have to be up before the class loads
    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    @Test
    public void neverOpenedIsWorthALook() {
        assertTrue(StoreInStashTask.hasRoom(false, null));
        assertTrue(StoreInStashTask.hasRoom(true, null));
    }

    @Test
    public void rememberedFullFromAnEarlierVisitGetsAnotherLook() {
        // a hopper may have emptied it since
        assertTrue(StoreInStashTask.hasRoom(false, true));
    }

    @Test
    public void seenFullThisRunIsSkipped() {
        assertFalse(StoreInStashTask.hasRoom(true, true));
    }

    @Test
    public void roomLastTimeIsWorthIt() {
        assertTrue(StoreInStashTask.hasRoom(true, false));
        assertTrue(StoreInStashTask.hasRoom(false, false));
    }

    // a double chest: two tracked blocks, one inventory kept under the left half
    private static final BlockPos LEFT = new BlockPos(10, 64, 10);
    private static final BlockPos RIGHT = new BlockPos(11, 64, 10);

    @Test
    public void oneVisitToAFullDoubleChestRulesOutBothHalves() {
        // we clicked the left half, so only it has a cache
        Map<BlockPos, BlockPos> lookedInto = new HashMap<>(Map.of(LEFT, LEFT));
        Function<BlockPos, Boolean> full = pos -> pos.equals(LEFT) ? Boolean.TRUE : null;
        assertFalse(StoreInStashTask.worthAVisit(lookedInto, LEFT, LEFT, full));
        assertFalse(StoreInStashTask.worthAVisit(lookedInto, LEFT, RIGHT, full));
    }

    @Test
    public void clickingTheRightHalfCountsForTheLeftOneToo() {
        Map<BlockPos, BlockPos> lookedInto = new HashMap<>(Map.of(LEFT, RIGHT));
        Function<BlockPos, Boolean> full = pos -> pos.equals(RIGHT) ? Boolean.TRUE : null;
        assertFalse(StoreInStashTask.worthAVisit(lookedInto, LEFT, LEFT, full));
        assertFalse(StoreInStashTask.worthAVisit(lookedInto, LEFT, RIGHT, full));
    }

    @Test
    public void theHalfWeHadOpenBeatsAStaleCacheOnTheOther() {
        // the left half was remembered with room from an earlier run, the right half we had open just now was full
        Map<BlockPos, BlockPos> lookedInto = new HashMap<>(Map.of(LEFT, RIGHT));
        Function<BlockPos, Boolean> full = pos -> pos.equals(RIGHT);
        assertFalse(StoreInStashTask.worthAVisit(lookedInto, LEFT, LEFT, full));
    }

    @Test
    public void aDoubleChestWithRoomStaysWorthIt() {
        Map<BlockPos, BlockPos> lookedInto = new HashMap<>(Map.of(LEFT, LEFT));
        Function<BlockPos, Boolean> full = pos -> pos.equals(LEFT) ? Boolean.FALSE : null;
        assertTrue(StoreInStashTask.worthAVisit(lookedInto, LEFT, LEFT, full));
        assertTrue(StoreInStashTask.worthAVisit(lookedInto, LEFT, RIGHT, full));
    }

    @Test
    public void aChestWeNeverOpenedThisRunGetsALookEvenIfRememberedFull() {
        Map<BlockPos, BlockPos> lookedInto = new HashMap<>();
        assertTrue(StoreInStashTask.worthAVisit(lookedInto, LEFT, RIGHT, pos -> Boolean.TRUE));
    }
}
