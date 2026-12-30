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

package adris.altoclef.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import adris.altoclef.util.helpers.ItemFixture;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import org.junit.BeforeClass;
import org.junit.Test;

public class ItemTargetTest {
    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    @Test
    public void infiniteIsNotEqualToACount() {
        ItemTarget one = new ItemTarget(Items.DIAMOND, 1);
        ItemTarget endless = new ItemTarget(Items.DIAMOND, 1).infinite();
        assertNotEquals(endless, one);
        assertNotEquals(one, endless);
        // the count underneath doesn't matter once it's infinite
        assertEquals(endless, new ItemTarget(Items.DIAMOND, 64).infinite());
    }

    @Test
    public void equalTargetsAndRecipesHashTheSame() {
        assertEquals(new ItemTarget(Items.DIAMOND, 3).hashCode(), new ItemTarget(Items.DIAMOND, 3).hashCode());
        assertEquals(new ItemTarget(Items.DIAMOND, 3).infinite().hashCode(), new ItemTarget(Items.DIAMOND, 5).infinite().hashCode());
        RecipeTarget a = sticks();
        RecipeTarget b = sticks();
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    private static RecipeTarget sticks() {
        Item[] plank = {Items.OAK_PLANKS};
        return new RecipeTarget(Items.STICK, 4, CraftingRecipe.newShapedRecipe(new Item[][]{plank, null, plank, null}, 4));
    }
}
