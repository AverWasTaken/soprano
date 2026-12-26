package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.kit.Safe;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

// our rows in vanilla's controls screen, so Y and N can be rebound like any other key. they go into Options.keyMappings
// before load() (MixinSopranoOptions), so options.txt remembers a rebind. vanilla never gets to act on them: the
// keyboard mixin catches the press first (TripToastHud.onKey) and only while a question is up, the rest of the time
// the key is just a key. no fabric api, so no lang file either: the names come from NAMES through MixinSopranoLanguage
public final class SopranoKeys {

    static final String YES = "key.soprano.trip_yes";
    static final String NO = "key.soprano.trip_no";
    static final String PAUSE = "key.soprano.pause";
    // the command keys, each runs whatever keyCommand<n> says. the index here is n - 1
    static final int COMMAND_KEYS = 5;
    private static final String COMMAND = "key.soprano.command_";
    static final String RADIAL = "key.soprano.effortless_radial";
    static final String TOGGLE = "key.soprano.effortless_toggle";
    private static final String CATEGORY = "key.category.soprano.soprano";

    // forge and neoforge would read a lang file, fabric without api never does. one place for both
    private static final Map<String, String> NAMES = new HashMap<>(Map.of(
            CATEGORY, "Soprano",
            // the category header already says Soprano, so the rows just say what the key does
            YES, "Answer Yes",
            NO, "Answer No, or stop collecting",
            PAUSE, "Pause/Resume Soprano",
            RADIAL, "Effortless menu (hold)",
            TOGGLE, "Effortless build mode on/off"
    ));

    static {
        // the setting's name right in the row, the controls screen is where people go looking and that is the only
        // hint they get of where the command itself lives
        for (int i = 1; i <= COMMAND_KEYS; i++) {
            NAMES.put(COMMAND + i, "Run command " + i + " (keyCommand" + i + ")");
        }
    }

    private static KeyMapping yes;
    private static KeyMapping no;
    private static KeyMapping pause;
    private static KeyMapping[] commands;
    private static KeyMapping radial;
    private static KeyMapping toggle;

    private SopranoKeys() {
    }

    // once per game. Category.register throws on a second call with the same id, and Options is only built once, but
    // a second Options would still get the same mappings instead of an exception
    public static synchronized KeyMapping[] all() {
        if (yes == null) {
            try {
                KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("soprano", "soprano"));
                yes = new KeyMapping(YES, InputConstants.KEY_Y, cat);
                no = new KeyMapping(NO, InputConstants.KEY_N, cat);
                // unbound out of the box, same as vanilla's spectator outlines key: any key we picked is already
                // somebody's something. last in the list so the trip keys keep their spots
                pause = new KeyMapping(PAUSE, InputConstants.UNKNOWN.getValue(), cat);
                // unbound too, for the same reason. after pause so a rebind saved before these existed keeps its row
                KeyMapping[] cmds = new KeyMapping[COMMAND_KEYS];
                for (int i = 0; i < COMMAND_KEYS; i++) {
                    cmds[i] = new KeyMapping(COMMAND + (i + 1), InputConstants.UNKNOWN.getValue(), cat);
                }
                commands = cmds;
                // unbound as well. left alt is what the build mods use, but it's also half of alt-tab: the press
                // opened the radial, the release went to another window, and the menu sat there until esc
                radial = new KeyMapping(RADIAL, InputConstants.UNKNOWN.getValue(), cat);
                toggle = new KeyMapping(TOGGLE, InputConstants.UNKNOWN.getValue(), cat);
            } catch (Throwable t) {
                Safe.report("soprano keys", t);
                return new KeyMapping[0];
            }
        }
        KeyMapping[] out = new KeyMapping[5 + COMMAND_KEYS];
        out[0] = yes;
        out[1] = no;
        out[2] = pause;
        System.arraycopy(commands, 0, out, 3, COMMAND_KEYS);
        out[3 + COMMAND_KEYS] = radial;
        out[4 + COMMAND_KEYS] = toggle;
        return out;
    }

    public static String name(String key) {
        return NAMES.get(key);
    }

    static boolean isYes(KeyEvent event) {
        return yes != null && yes.matches(event);
    }

    static boolean isNo(KeyEvent event) {
        return no != null && no.matches(event);
    }

    static boolean isPause(KeyEvent event) {
        return pause != null && pause.matches(event);
    }

    // which command key this press is, 1 to COMMAND_KEYS, or 0 for none. an unbound one never matches anything
    static int commandKey(KeyEvent event) {
        KeyMapping[] cmds = commands;
        if (cmds == null) {
            return 0;
        }
        for (int i = 0; i < cmds.length; i++) {
            if (cmds[i].matches(event)) {
                return i + 1;
            }
        }
        return 0;
    }

    public static boolean isRadial(KeyEvent event) {
        return radial != null && !radial.isUnbound() && radial.matches(event);
    }

    public static boolean isToggle(KeyEvent event) {
        return toggle != null && !toggle.isUnbound() && toggle.matches(event);
    }

    // what the chip on the button says. "Y" until someone rebinds it, then whatever the controls screen calls the new
    // key. unbound is null, the button loses its chip
    static String label(boolean yesKey) {
        KeyMapping k = yesKey ? yes : no;
        if (k == null) {
            return yesKey ? "Y" : "N";
        }
        if (k.isUnbound()) {
            return null;
        }
        return k.getTranslatedKeyMessage().getString();
    }
}
