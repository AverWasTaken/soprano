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

package adris.altoclef.trackers.storage;

import static org.junit.Assert.assertEquals;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.utils.Dimension;
import java.lang.reflect.Field;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.SmokerMenu;
import org.junit.BeforeClass;
import org.junit.Test;

public class ContainerCacheTest {
    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    // the furnace menus want a player with a world, so skip the constructor and hand them their slots
    private static int freeSlots(Class<? extends AbstractContainerMenu> type) throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        AbstractContainerMenu menu = (AbstractContainerMenu) ((sun.misc.Unsafe) f.get(null)).allocateInstance(type);
        NonNullList<Slot> slots = NonNullList.create();
        SimpleContainer empty = new SimpleContainer(3 + 4 * 9);
        for (int i = 0; i < empty.getContainerSize(); i++) {
            slots.add(new Slot(empty, i, 0, 0, Slot.Section.CONTAINER));
        }
        Field held = AbstractContainerMenu.class.getDeclaredField("slots");
        held.setAccessible(true);
        held.set(menu, slots);
        ContainerCache cache = new ContainerCache(Dimension.OVERWORLD, BlockPos.ZERO, ContainerType.FURNACE);
        cache.update(menu, stack -> {
        });
        return cache.getEmptySlotCount();
    }

    @Test
    public void theOutputSlotIsNotRoomInAnyFurnace() throws Exception {
        assertEquals(2, freeSlots(FurnaceMenu.class));
        assertEquals(2, freeSlots(SmokerMenu.class));
        assertEquals(2, freeSlots(BlastFurnaceMenu.class));
    }
}
