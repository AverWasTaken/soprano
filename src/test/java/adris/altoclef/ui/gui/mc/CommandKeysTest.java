package adris.altoclef.ui.gui.mc;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.utils.SettingsUtil;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

// the command keys: the key lives in the controls screen, the command in keyCommand<n>. the press itself is played in game
public class CommandKeysTest {

    @BeforeClass
    public static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    public void blankOutOfTheBox() {
        Settings s = BaritoneAPI.getSettings();
        for (int n = 1; n <= SopranoKeys.COMMAND_KEYS; n++) {
            assertNull("key " + n, GuiHotkey.commandFor(n));
        }
        assertEquals("", s.keyCommand1.value);
        assertEquals("", s.keyCommand5.value);
    }

    @Test
    public void realSettableUserSettings() {
        Settings s = BaritoneAPI.getSettings();
        assertSame(s.keyCommand3, s.findByLowerName("keycommand3"));
        assertFalse(s.keyCommand3.isJavaOnly());
        try {
            SettingsUtil.parseAndApply(s, "keycommand3", "#stop");
            assertEquals("#stop", GuiHotkey.commandFor(3));
        } finally {
            s.keyCommand3.reset();
        }
    }

    @Test
    public void prefixIsOptionalButNotEnough() {
        Settings s = BaritoneAPI.getSettings();
        try {
            s.keyCommand1.value = "  goto 1 2 3 ";
            assertEquals("goto 1 2 3", GuiHotkey.commandFor(1));
            s.keyCommand1.value = s.prefix.value;
            assertNull(GuiHotkey.commandFor(1));
            s.keyCommand1.value = "   ";
            assertNull(GuiHotkey.commandFor(1));
        } finally {
            s.keyCommand1.reset();
        }
    }

    @Test
    public void outOfRangeIsNothing() {
        assertNull(GuiHotkey.commandFor(0));
        assertNull(GuiHotkey.commandFor(SopranoKeys.COMMAND_KEYS + 1));
    }

    @Test
    public void rowsNameTheirSetting() {
        for (int n = 1; n <= SopranoKeys.COMMAND_KEYS; n++) {
            String name = SopranoKeys.name("key.soprano.command_" + n);
            assertTrue(name, name != null && name.contains("keyCommand" + n));
        }
    }
}
