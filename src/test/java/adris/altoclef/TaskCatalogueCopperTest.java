package adris.altoclef;

import adris.altoclef.util.helpers.ItemFixture;
import net.minecraft.world.item.Items;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

// copper tools and armor for #get and builds. the shapes themselves are TaskCatalogueRecipeTest's job (it reads the
// game's own recipe json), this is only "is it in there at all"
public class TaskCatalogueCopperTest {

    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    @Test
    public void copperToolsAndArmorAreGettable() {
        for (String name : new String[]{"copper_pickaxe", "copper_axe", "copper_shovel", "copper_sword", "copper_hoe",
                "copper_helmet", "copper_chestplate", "copper_leggings", "copper_boots"}) {
            assertTrue(name, TaskCatalogue.taskExists(name));
        }
        assertTrue(TaskCatalogue.isObtainable(Items.COPPER_PICKAXE));
        assertTrue(TaskCatalogue.isObtainable(Items.COPPER_CHESTPLATE));
    }

    @Test
    public void copperPickAliasPointsAtThePickaxe() {
        assertTrue(TaskCatalogue.taskExists("copper_pick"));
        assertEquals(TaskCatalogue.getItemMatches("copper_pickaxe")[0], TaskCatalogue.getItemMatches("copper_pick")[0]);
    }
}
