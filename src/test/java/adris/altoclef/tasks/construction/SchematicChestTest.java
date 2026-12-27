package adris.altoclef.tasks.construction;

import adris.altoclef.tasks.construction.schematic.CountStep;
import adris.altoclef.tasks.construction.schematic.GatherPlan;
import adris.altoclef.trackers.storage.ContainerCache;
import adris.altoclef.trackers.storage.ContainerType;
import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.utils.Dimension;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SchematicChestTest {
    private static final String WHITE = "minecraft:white_concrete";
    private static final String BLACK = "minecraft:black_stained_glass";
    private static final String GLASS = "minecraft:glass";

    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    private static Inventory bag() {
        return new Inventory(null, new EntityEquipment());
    }

    private static ContainerCache cache(int x, ChestMenu menu) {
        var chest = new ContainerCache(Dimension.OVERWORLD, new BlockPos(x, 0, 0), ContainerType.CHEST);
        chest.update(menu, ignored -> {});
        return chest;
    }

    @Test
    public void rangeDimensionAndContainerTypeLimitPickups() {
        var near = cache(3, ChestMenu.threeRows(0, bag()));
        assertTrue(SchematicChestTask.eligible(near, Dimension.OVERWORLD, Vec3.ZERO, 5));
        assertFalse(SchematicChestTask.eligible(near, Dimension.OVERWORLD, Vec3.ZERO, 0));
        assertFalse(SchematicChestTask.eligible(near, Dimension.OVERWORLD, Vec3.ZERO, 2));
        assertFalse(SchematicChestTask.eligible(near, Dimension.NETHER, Vec3.ZERO, 5));
        var furnace = new ContainerCache(Dimension.OVERWORLD, BlockPos.ZERO, ContainerType.FURNACE);
        assertFalse(SchematicChestTask.eligible(furnace, Dimension.OVERWORLD, Vec3.ZERO, 5));
    }

    @Test
    public void bothEmptyAndPartialBagsCanRequestBlocksWithNoRecipe() {
        var first = ChestMenu.threeRows(1, bag());
        first.getSlot(0).set(new ItemStack(Items.CONCRETE.white(), 3));
        var second = ChestMenu.sixRows(2, bag());
        second.getSlot(53).set(new ItemStack(Items.CONCRETE.white(), 4));
        second.getSlot(0).set(new ItemStack(Items.STAINED_GLASS.black(), 8));
        Map<String, Integer> need = Map.of(WHITE, 9, BLACK, 6);
        Map<String, Integer> have = Map.of(WHITE, 2);
        var stock = SchematicChestTask.stock(List.of(cache(1, first), cache(2, second)), need, have);
        assertEquals(Map.of(WHITE, 7, BLACK, 8), stock);
        var plan = GatherPlan.plan(need, have, id -> stock.containsKey(id) || SchematicBuildTask.gettable(id),
            List.of(new GatherPlan.Slot(WHITE, 2, 64), GatherPlan.Slot.empty()), id -> 64);
        assertEquals(Map.of(WHITE, 7, BLACK, 6), plan.batch());
        assertTrue(plan.ungettable().isEmpty());
    }

    @Test
    public void aFullBagOfBuildingBlocksCanMakeRoomForTheNextChestTrip() {
        var menu = ChestMenu.threeRows(1, bag());
        menu.getSlot(0).set(new ItemStack(Items.CONCRETE.white(), 64));
        var need = Map.of(WHITE, 5000);
        var have = Map.of(WHITE, 36 * 64);
        var stock = SchematicChestTask.stock(List.of(cache(1, menu)), need, have);
        var plan = GatherPlan.plan(need, have, stock::containsKey,
            java.util.Collections.nCopies(36, new GatherPlan.Slot(WHITE, 64, 64)), id -> 64);
        assertTrue(plan.bagFull());
        assertEquals(CountStep.Next.BUILD, CountStep.next(false, need, false, plan, false, have));
        assertEquals(CountStep.Next.BAG_FULL, CountStep.next(false, need, false, plan, true, have));
        assertEquals(CountStep.Next.BAG_FULL, CountStep.next(false, need, false, plan, false, Map.of(GLASS, 64)));
    }

    @Test
    public void onlyAnActualShortfallWithARecipeGoesToTheGatherer() {
        var targets = Map.of(GLASS, 8, WHITE, 5, BLACK, 2);
        assertNull(SchematicBuildTask.bill(targets, Map.of(GLASS, 8, WHITE, 5, BLACK, 2)));
        var remaining = SchematicBuildTask.bill(targets, Map.of(GLASS, 3, WHITE, 1)).hudTargets();
        assertEquals(1, remaining.length);
        assertTrue(remaining[0].matches(Items.GLASS));
        assertEquals(8, remaining[0].getTargetCount());
    }

    @Test
    public void useLiveContentsAndTakeOnlyTheMissingAmount() {
        var menu = ChestMenu.sixRows(1, bag());
        menu.getSlot(0).set(new ItemStack(Items.DIAMOND, 3));
        menu.getSlot(53).set(new ItemStack(Items.GLASS, 64));
        menu.getSlot(57).set(new ItemStack(Items.GLASS, 62));
        var targets = Map.of(GLASS, 63);
        assertEquals(new SchematicChestTask.Move(53, 57, 1), SchematicChestTask.nextMove(menu, targets, Map.of(GLASS, 62)));
        assertNull(SchematicChestTask.nextMove(menu, targets, targets));
        menu.getSlot(53).set(ItemStack.EMPTY);
        assertNull(SchematicChestTask.nextMove(menu, targets, Map.of(GLASS, 62)));
    }

    @Test
    public void fullBagOnlyTopsUpMatchingStacks() {
        var menu = ChestMenu.threeRows(1, bag());
        menu.getSlot(2).set(new ItemStack(Items.GLASS, 32));
        for (int i = 27; i < menu.slots.size(); i++) menu.getSlot(i).set(new ItemStack(Items.DIRT, 64));
        assertNull(SchematicChestTask.nextMove(menu, Map.of(GLASS, 90), Map.of()));
        menu.getSlot(62).set(new ItemStack(Items.GLASS, 60));
        assertEquals(new SchematicChestTask.Move(2, 62, 4),
            SchematicChestTask.nextMove(menu, Map.of(GLASS, 90), Map.of(GLASS, 60)));
    }
}
