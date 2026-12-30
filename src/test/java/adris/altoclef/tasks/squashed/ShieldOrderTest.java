package adris.altoclef.tasks.squashed;

import adris.altoclef.util.ItemTarget;
import adris.altoclef.util.helpers.ItemFixture;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ShieldOrderTest {
    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    private final ItemTarget shields = new ItemTarget(Items.SHIELD, 4);
    private final ItemStack output = new ItemStack(Items.SHIELD);

    @Test
    public void keepTheWholeBatchInTheGridUntilItFits() {
        GatherBillTask order = GatherBillTask.forGet(shields);
        assertEquals(2, order.missingShieldSlots(output, 4, 4, 2));
        assertEquals(1, order.missingShieldSlots(output, 4, 4, 3));
        assertEquals(0, order.missingShieldSlots(output, 4, 4, 4));
        assertEquals(1, order.missingShieldSlots(output, 1, 1, 0));
    }

    @Test
    public void onlyReserveForTheReadyShieldsStillOwed() {
        GatherBillTask order = GatherBillTask.forGet(shields);
        assertEquals(0, order.missingShieldSlots(output, 4, 2, 2));
        assertEquals(0, order.missingShieldSlots(output, 3, 4, 3));
        assertEquals(0, order.missingShieldSlots(new ItemStack(Items.CRAFTING_TABLE), 1, 1, 0));
    }

    @Test
    public void otherGatherersAndMixedOrdersKeepTheirOwnPolicy() {
        ItemTarget iron = new ItemTarget(Items.IRON_INGOT);
        assertEquals(0, new GatherBillTask(shields).missingShieldSlots(output, 4, 4, 0));
        assertEquals(0, GatherBillTask.forGet(shields, iron).missingShieldSlots(output, 4, 4, 0));
        assertEquals(0, GatherBillTask.forGet(iron).missingShieldSlots(output, 4, 4, 0));
    }
}
