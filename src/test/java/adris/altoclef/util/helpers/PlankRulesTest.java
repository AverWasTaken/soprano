package adris.altoclef.util.helpers;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlankRulesTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void housesAreNotLoot() {
        for (var b : new net.minecraft.world.level.block.Block[]{Blocks.OAK_DOOR, Blocks.SPRUCE_TRAPDOOR, Blocks.BED.asList().get(0), Blocks.STRAW_BED, Blocks.CHEST,
                Blocks.BARREL, Blocks.CRAFTING_TABLE, Blocks.FURNACE, Blocks.GLASS, Blocks.STAINED_GLASS.asList().get(0), Blocks.STAINED_GLASS_PANE.asList().get(0), Blocks.GLASS_PANE,
                Blocks.TORCH, Blocks.WALL_TORCH, Blocks.LANTERN, Blocks.OAK_SIGN, Blocks.OAK_WALL_SIGN, Blocks.BELL, Blocks.BOOKSHELF}) {
            assertTrue(b.toString(), PlankRules.buildMarker(b));
        }
        // what a badlands mineshaft is made of
        for (var b : new net.minecraft.world.level.block.Block[]{Blocks.OAK_PLANKS, Blocks.DARK_OAK_PLANKS, Blocks.OAK_FENCE, Blocks.RAIL,
                Blocks.COBWEB, Blocks.SPAWNER, Blocks.TERRACOTTA, Blocks.RED_SAND, Blocks.AIR, Blocks.OAK_LOG}) {
            assertFalse(b.toString(), PlankRules.buildMarker(b));
        }
    }

    @Test
    public void baseMarkersAreBroaderButLeaveThePlankGatherAlone() {
        for (var b : new net.minecraft.world.level.block.Block[]{Blocks.WOOL.white(), Blocks.CARPET.asList().get(0),
                Blocks.TORCH, Blocks.LANTERN, Blocks.CHEST, Blocks.OAK_DOOR, Blocks.OAK_TRAPDOOR, Blocks.GLASS,
                Blocks.GLASS_PANE, Blocks.LADDER, Blocks.OAK_PLANKS, Blocks.OAK_STAIRS, Blocks.OAK_SLAB, Blocks.OAK_FENCE,
                Blocks.OAK_FENCE_GATE, Blocks.SHULKER_BOX, Blocks.SMITHING_TABLE, Blocks.COMPOSTER}) {
            assertTrue(b + " should mark a base around a log", PlankRules.baseMarker(b));
        }
        // the plank gather keeps its old, narrower list so turning the log filter off changes nothing there
        assertFalse(PlankRules.buildMarker(Blocks.WOOL.white()));
        assertFalse(PlankRules.buildMarker(Blocks.CARPET.asList().get(0)));
        assertFalse(PlankRules.buildMarker(Blocks.OAK_PLANKS));
        assertFalse(PlankRules.buildMarker(Blocks.OAK_STAIRS));
        assertFalse(PlankRules.buildMarker(Blocks.OAK_SLAB));
        assertFalse(PlankRules.buildMarker(Blocks.OAK_FENCE));
        assertFalse(PlankRules.buildMarker(Blocks.LADDER));
        // natural moss carpet is not a coloured wool carpet marker
        assertFalse(PlankRules.baseMarker(Blocks.MOSS_CARPET));
        assertFalse(PlankRules.baseMarker(Blocks.OAK_LOG));
    }

    private static final double NONE = Double.MAX_VALUE;

    @Test
    public void onlyWithNoTreeToChop() {
        assertTrue(PlankRules.plankMode(true, false, false, true, NONE, false));
        // a tree anywhere near wins, that is the cheap and safe wood
        assertFalse(PlankRules.plankMode(true, false, false, true, 40, false));
        assertFalse(PlankRules.plankMode(true, false, false, true, 127, false));
        assertFalse(PlankRules.plankMode(false, false, false, true, NONE, false));
        assertFalse(PlankRules.plankMode(true, true, false, true, NONE, false));
        // nether wood: no planks lying around down there worth the trip
        assertFalse(PlankRules.plankMode(true, false, true, true, NONE, false));
    }

    @Test
    public void normalJobStaysOnLogs() {
        // the tracker hasn't looked yet, so "no log" means nothing. this is the first tick of every planks job and it
        // has to build the plain logs miner, or the tree logic is off for everyone
        assertFalse(PlankRules.plankMode(true, false, false, false, NONE, false));
        assertFalse(PlankRules.plankMode(true, false, false, false, NONE, true));
    }

    @Test
    public void noFlappingOnTheLine() {
        // on planks, a log at 110 isn't close enough to switch back
        assertTrue(PlankRules.plankMode(true, false, false, true, 110, true));
        // but it is too close to start plank hunting
        assertFalse(PlankRules.plankMode(true, false, false, true, 110, false));
        assertFalse(PlankRules.plankMode(true, false, false, true, 90, true));
    }

    @Test
    public void topOfTheGroundOnly() {
        // the top block of its column, and the one under it
        assertTrue(PlankRules.safePlank(70, 70, true));
        assertTrue(PlankRules.safePlank(69, 70, true));
        // a corridor roof under a couple of blocks of dirt
        assertFalse(PlankRules.safePlank(68, 70, true));
        assertFalse(PlankRules.safePlank(30, 70, true));
    }

    @Test
    public void nothingThatOpensIntoAHole() {
        // a roof plank with the corridor under it: the drop falls in and we'd go after it
        assertFalse(PlankRules.safePlank(70, 70, false));
    }

    @Test
    public void columnRemembersItsFirstTop() {
        // the roof came out, the heightmap now says 69, but the column still remembers 70, so the floor at 67 stays out
        assertFalse(PlankRules.safePlank(67, 70, true));
    }
}
