package adris.altoclef.trackers.storage;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import adris.altoclef.util.helpers.ItemFixture;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

public class ContainerTypeTest {
    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    @Test
    public void aFurnaceIsASmeltInProgressAndNotLoot() {
        assertFalse(ContainerType.FURNACE.lootable());
    }

    @Test
    public void everyOtherContainerIsStillFairGame() {
        for (ContainerType type : ContainerType.values()) {
            if (type != ContainerType.FURNACE) {
                assertTrue(type.name(), type.lootable());
            }
        }
    }

    @Test
    public void aHopperMatchesItsOwnScreen() {
        HopperMenu menu = new HopperMenu(0, new Inventory(null, new EntityEquipment()));
        assertTrue(ContainerType.screenHandlerMatches(ContainerType.getFromBlock(Blocks.HOPPER), menu));
        assertFalse(ContainerType.screenHandlerMatches(ContainerType.CHEST, menu));
    }
}
