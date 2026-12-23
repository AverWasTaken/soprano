package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.model.MovementProfiles;
import adris.altoclef.ui.gui.model.MovementProfiles.Profile;
import adris.altoclef.ui.gui.model.SettingCategories;
import adris.altoclef.util.helpers.ItemFixture;
import baritone.altoclef.SettingsOverrides;
import baritone.api.Settings;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class MovementProfilesTest {

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    @BeforeClass
    public static void bootstrap() {
        ItemFixture.boot();
    }

    private static Settings fresh() throws Exception {
        var constructor = Settings.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    @Test
    public void realSettingsChangeTogetherWithoutGrantingBlockPermissions() throws Exception {
        Settings s = fresh();
        s.allowBreak.value = false;
        s.allowPlace.value = false;
        s.cinematicCamera.value = true;
        AtomicInteger saves = new AtomicInteger();
        List<Profile> presets = MovementProfiles.PRESETS;
        assertEquals(List.of("Safe", "Balanced", "Speedrunner", "Builder"), presets.stream().map(Profile::name).toList());
        assertTrue(McSettings.applyProfile(s, presets.get(2), saves::incrementAndGet, false, false).ok());
        assertTrue(s.fastMode.value);
        assertTrue(s.allowSprint.value);
        assertTrue(McSettings.applyProfile(s, presets.get(0), saves::incrementAndGet, false, false).ok());
        assertFalse(s.fastMode.value);
        assertFalse(s.allowParkour.value);
        assertFalse(s.allowWaterBucketFall.value);
        assertEquals(2, (int) s.maxFallHeightNoWater.value);
        assertTrue(McSettings.applyProfile(s, presets.get(1), saves::incrementAndGet, false, false).ok());
        assertTrue(s.allowSprint.value);
        assertTrue(s.allowWaterBucketFall.value);
        assertEquals(3, (int) s.maxFallHeightNoWater.value);
        SettingsOverrides.put(s.blockPlacementPenalty, 1D);
        SettingsOverrides.put(s.maxFallHeightBucket, 3);
        try {
            assertTrue(McSettings.applyProfile(s, presets.get(3), saves::incrementAndGet, false, false).ok());
            assertTrue(SettingsOverrides.isHeld(s.blockPlacementPenalty));
            assertEquals(1D, s.blockPlacementPenalty.value, 0D);
            assertEquals(3, (int) s.maxFallHeightBucket.value);
            SettingsOverrides.saveWithoutOverrides(() -> {
                assertTrue(s.blockPlacementPenalty.value > s.blockPlacementPenalty.defaultValue);
                assertEquals(20, (int) s.maxFallHeightBucket.value);
            });
            assertEquals(1D, s.blockPlacementPenalty.value, 0D);
            assertEquals(3, (int) s.maxFallHeightBucket.value);
            assertTrue(s.blockBreakAdditionalPenalty.value > s.blockBreakAdditionalPenalty.defaultValue);
            assertFalse(s.fastMode.value);
            assertFalse(s.allowDownward.value);
            assertFalse(s.allowBreak.value);
            assertFalse(s.allowPlace.value);
            assertTrue(s.cinematicCamera.value);
            assertEquals(4, saves.get());
        } finally {
            SettingsOverrides.userChanged(s.blockPlacementPenalty);
            SettingsOverrides.userChanged(s.maxFallHeightBucket);
        }
    }

    @Test
    public void activeTaskKeepsRequirementsThatOriginallyMatchedDefaultsAcrossProfileChanges() throws Exception {
        Settings s = fresh();
        SettingsOverrides.put(s.allowDownward, true);
        assertFalse(SettingsOverrides.isHeld(s.allowDownward));
        try {
            for (int index : List.of(3, 1, 2, 3)) {
                Profile preset = MovementProfiles.PRESETS.get(index);
                assertTrue(McSettings.applyProfile(s, preset, () -> {}, true, true).ok());
                assertTrue(s.allowDownward.value);
                assertFalse(s.fastMode.value);
                SettingsOverrides.saveWithoutOverrides(() -> {
                    assertEquals(preset.values().get("allowDownward"), s.allowDownward.value.toString());
                    assertEquals(preset.values().get("fastMode"), s.fastMode.value.toString());
                });
            }
            SettingsOverrides.restoreAll();
            assertFalse(s.allowDownward.value);
            assertEquals(200D, s.blockBreakAdditionalPenalty.value, 0D);
        } finally {
            SettingsOverrides.restoreAll();
        }
    }

    @Test
    public void badValueDoesNotApplyHalfAProfile() throws Exception {
        Settings s = fresh();
        var values = new HashMap<>(MovementProfiles.PRESETS.get(3).values());
        values.put("allowSprint", "maybe");
        assertFalse(McSettings.applyProfile(s, new Profile("Broken", "", values), () -> fail("saved"), false, false).ok());
        assertEquals(s.blockPlacementPenalty.defaultValue, s.blockPlacementPenalty.value);
        assertTrue(s.allowSprint.value);
        values.put("allowSprint", "true");
        values.put("allowBreak", "false");
        assertFalse(McSettings.applyProfile(s, new Profile("Broken", "", values), () -> fail("saved"), false, false).ok());
        assertTrue(s.allowBreak.value);
    }

    @Test
    public void savedNamesAndValuesSurviveReopeningAndAnExplicitReplacement() throws Exception {
        var path = dir.getRoot().toPath().resolve("profiles.json");
        var store = new MovementProfileStore(path);
        var first = MovementProfiles.PRESETS.get(0).values();
        var second = MovementProfiles.PRESETS.get(1).values();
        assertFalse(store.save("sAfE", first, false).ok());
        assertTrue(store.save("Hill paths", first, false).ok());
        assertTrue(store.save("Base", second, false).ok());
        assertFalse(store.save("hill paths", second, false).ok());
        var reopened = new MovementProfileStore(path);
        assertEquals(2, reopened.read().size());
        assertEquals(first, reopened.read().get(0).values());
        assertTrue(reopened.save("Hill paths", second, true).ok());
        assertTrue(reopened.delete("Base").ok());
        assertEquals("Hill paths", store.read().get(0).name());
        assertEquals(second, store.read().get(0).values());
        Files.writeString(path, "{broken");
        try {
            store.save("Other", first, false);
            fail("replaced a damaged file");
        } catch (java.io.IOException expected) {
            assertEquals("{broken", Files.readString(path));
        }
    }

    @Test
    public void newSettingsAreVisibleAndVolumeIsBounded() {
        McSettings access = new McSettings();
        assertNull(access.check("taskSoundVolume", "0"));
        assertNull(access.check("taskSoundVolume", "1"));
        assertNotNull(access.check("taskSoundVolume", "-0.1"));
        assertNotNull(access.check("taskSoundVolume", "1.1"));
        assertNotNull(access.check("taskSoundVolume", "NaN"));
        for (String key : List.of("taskSoundVolume", "showWelcome", "taskNotifications")) {
            assertEquals(SettingCategories.INTERFACE, SettingCategories.categoryOf(key));
            assertFalse(SettingCategories.isAdvanced(key));
        }
        for (String key : List.of("pathCues", "cinematicCamera")) {
            assertEquals(SettingCategories.RENDERING, SettingCategories.categoryOf(key));
            assertFalse(SettingCategories.isAdvanced(key));
        }
    }
}
