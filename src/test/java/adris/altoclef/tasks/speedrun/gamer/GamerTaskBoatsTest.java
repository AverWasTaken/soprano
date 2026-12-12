package adris.altoclef.tasks.speedrun.gamer;

import adris.altoclef.tasks.speedrun.gamer.config.OverworldConfig;
import adris.altoclef.util.helpers.ItemFixture;
import baritone.altoclef.SettingsOverrides;
import baritone.api.Settings;
import net.minecraft.world.item.Items;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Constructor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

// boats are on for the eye walks and the room search only, and leaving those hands the user's value back
public class GamerTaskBoatsTest {

    private Settings s;

    @BeforeClass
    public static void bootstrap() {
        ItemFixture.boot();
    }

    @Before
    public void fresh() throws Exception {
        Constructor<Settings> ctor = Settings.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        s = ctor.newInstance();
        SettingsOverrides.restoreAll();
    }

    @After
    public void clean() {
        SettingsOverrides.restoreAll();
    }

    @Test
    public void woolHuntDoesNotStopToCraftTheBoatItJustLaunched() {
        class Crossing extends FakeFacts {
            boolean launched;

            @Override
            public boolean boatInUse() {
                return launched;
            }
        }
        Crossing bag = new Crossing();
        bag.foodUnits = 40;
        bag.give(Items.OAK_BOAT, 1);
        OverworldConfig config = new OverworldConfig();
        var before = KitPlanner.plan(bag, config, 8);
        assertTrue(before.stream().anyMatch(need -> need.catalogueName().equals("wool")));
        bag.give(Items.OAK_BOAT, -1);
        bag.launched = true;
        assertEquals(0, KitPlanner.held(bag, "boat"));
        assertEquals(1, KitPlanner.have(bag, "boat"));
        assertEquals(before, KitPlanner.plan(bag, config, 8));
        bag.launched = false;
        assertTrue(KitPlanner.plan(bag, config, 8).contains(new KitNeed("boat", 1)));
        bag.give(Items.OAK_BOAT, 1);
        assertEquals(before, KitPlanner.plan(bag, config, 8));
    }

    @Test
    public void onlyTheEyeWalkAndTheRoomRow() {
        for (GamerPhase p : GamerPhase.values()) {
            assertEquals(p.name(), p == GamerPhase.LOCATE || p == GamerPhase.ROOM, GamerTask.rowsBoats(p));
        }
    }

    @Test
    public void heldThroughLocateAndRoomAndLetGoAfter() {
        s.allowBoats.value = false;
        Boolean put = GamerTask.updateBoats(s.allowBoats, GamerPhase.RETURN, null, false);
        assertFalse(s.allowBoats.value);
        assertFalse(SettingsOverrides.isHeld(s.allowBoats));
        put = GamerTask.updateBoats(s.allowBoats, GamerPhase.LOCATE, put, false);
        assertTrue(s.allowBoats.value);
        assertTrue(SettingsOverrides.isHeld(s.allowBoats));
        put = GamerTask.updateBoats(s.allowBoats, GamerPhase.ROOM, put, false);
        assertTrue(s.allowBoats.value);
        put = GamerTask.updateBoats(s.allowBoats, GamerPhase.OPEN, put, false);
        assertFalse(s.allowBoats.value);
        assertFalse(SettingsOverrides.isHeld(s.allowBoats));
        // a death in LOCATE regresses to GATHER: off again
        put = GamerTask.updateBoats(s.allowBoats, GamerPhase.LOCATE, put, false);
        GamerTask.updateBoats(s.allowBoats, GamerPhase.GATHER, put, false);
        assertFalse(s.allowBoats.value);
    }

    // the run stopping mid LOCATE (restoreAll) gives the user's off back, and a user who had it on keeps it on after ROOM
    @Test
    public void theUsersValueComesBack() {
        s.allowBoats.value = false;
        GamerTask.updateBoats(s.allowBoats, GamerPhase.LOCATE, null, false);
        SettingsOverrides.restoreAll();
        assertFalse(s.allowBoats.value);
        s.allowBoats.value = true;
        Boolean put = GamerTask.updateBoats(s.allowBoats, GamerPhase.ROOM, null, true);
        GamerTask.updateBoats(s.allowBoats, GamerPhase.END_PREP, put, true);
        assertTrue(s.allowBoats.value);
    }

    // a #set mid phase sticks: nothing is put again until the phase changes
    @Test
    public void aSetInsideThePhaseIsLeftAlone() {
        s.allowBoats.value = false;
        Boolean put = GamerTask.updateBoats(s.allowBoats, GamerPhase.LOCATE, null, false);
        s.allowBoats.value = false;
        SettingsOverrides.userChanged(s.allowBoats);
        put = GamerTask.updateBoats(s.allowBoats, GamerPhase.LOCATE, put, false);
        assertFalse(s.allowBoats.value);
    }
}
