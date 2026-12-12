package adris.altoclef.ui;

import adris.altoclef.tasks.resources.MineAndCollectTask;
import adris.altoclef.tasks.squashed.GatherBillTask;
import adris.altoclef.ui.gui.hud.StatusPanel.Role;
import adris.altoclef.ui.gui.hud.StatusPanel.Row;
import adris.altoclef.util.ItemTarget;
import adris.altoclef.util.MiningRequirement;
import adris.altoclef.util.helpers.ItemFixture;
import adris.altoclef.util.helpers.RecipeBill;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class GetProgressTest {
    @BeforeClass
    public static void boot() {
        ItemFixture.boot();
    }

    @Test
    public void checksRequireItemsAndSurviveTheirUse() {
        GetProgress progress = new GetProgress();
        GatherBillTask goal = new GatherBillTask(new ItemTarget(Items.IRON_PICKAXE, 1));
        MineAndCollectTask mine = new MineAndCollectTask(Items.RAW_IRON, 3, new Block[]{Blocks.IRON_ORE}, MiningRequirement.STONE);
        List<ItemStack> two = List.of(new ItemStack(Items.RAW_IRON, 2));
        List<Row> active = progress.rows(goal, List.of(goal, mine), two, false);
        assertEquals(2, active.size());
        assertTrue(active.get(0).name().contains("Iron Pickaxe"));
        assertEquals("0/1", active.get(0).state());
        assertEquals("2/3", active.get(1).state());
        assertEquals(Role.CURRENT, active.get(1).role());
        assertFalse(progress.rows(goal, List.of(), two, true).stream().anyMatch(r -> r.role() == Role.DONE));
        progress.rows(goal, List.of(goal, mine), two, false);
        progress.rows(goal, List.of(goal), List.of(new ItemStack(Items.RAW_IRON, 3)), false);
        List<Row> consumed = progress.rows(goal, List.of(goal), List.of(), false);
        assertEquals(Role.DONE, consumed.get(1).role());
        assertEquals("3 Raw Iron", consumed.get(1).name());
    }

    @Test
    public void plannedStepsComeOnlyFromTheLiveBill() {
        GatherBillTask goal = new GatherBillTask(new ItemTarget(Items.IRON_PICKAXE, 1)) {
            @Override
            public List<RecipeBill.Node> hudPlan() {
                return List.of(new RecipeBill.Node("iron_ingot", RecipeBill.Kind.SMELT, 3, 0, 3, 1, 0),
                        new RecipeBill.Node("iron_pickaxe", RecipeBill.Kind.CRAFT_TABLE, 1, 0, 1, 2, 0));
            }
        };
        List<Row> rows = new GetProgress().rows(goal, List.of(goal), List.of(), false);
        assertEquals("Smelt 3 Iron Ingots", rows.get(2).name());
        assertEquals(Role.PLANNED, rows.get(2).role());
        assertEquals("Craft an Iron Pickaxe", rows.get(3).name());
        List<Row> partial = new GetProgress().rows(goal, List.of(goal), List.of(new ItemStack(Items.IRON_INGOT, 2)), false);
        assertEquals("Smelt an Iron Ingot", partial.get(2).name());
        List<Row> held = new GetProgress().rows(goal, List.of(goal), List.of(new ItemStack(Items.IRON_INGOT, 3)), false);
        assertEquals(3, held.size());
        assertEquals("Craft an Iron Pickaxe", held.get(2).name());
    }

    @Test
    public void unboundedCountsAreHiddenAndMixedRequestsCountTargets() {
        ItemTarget logs = new ItemTarget(Items.OAK_LOG, 4);
        ItemTarget stone = new ItemTarget(Items.STONE, 1);
        assertEquals("1/2 targets", GetProgress.count(new ItemTarget[]{logs, stone}, List.of(new ItemStack(Items.STONE))));
        assertEquals("", GetProgress.count(new ItemTarget[]{logs.infinite()}, List.of()));
    }
}
