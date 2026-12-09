package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.kit.Safe;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;

import java.util.Map;

// our rows in vanilla's controls screen, so Y and N can be rebound like any other key. they go into Options.keyMappings
// before load() (MixinSopranoOptions), so options.txt remembers a rebind. vanilla never gets to act on them: the
// keyboard mixin catches the press first (TripToastHud.onKey) and only while a question is up, the rest of the time
// the key is just a key. no fabric api, so no lang file either: the names come from NAMES through MixinSopranoLanguage
public final class SopranoKeys {

    static final String YES = "key.soprano.trip_yes";
    static final String NO = "key.soprano.trip_no";
    static final String PAUSE = "key.soprano.pause";
    static final String RADIAL_WHEEL = "key.soprano.radial_wheel";
    private static final String CATEGORY = "key.category.soprano.soprano";

    // forge and neoforge would read a lang file, fabric without api never does. one place for both
    private static final Map<String, String> NAMES = Map.of(
            CATEGORY, "Soprano",
            // the category header already says Soprano, so the rows just say what the key does
            YES, "Answer Yes",
            NO, "Answer No, or stop collecting",
            PAUSE, "Pause/Resume Soprano",
            RADIAL_WHEEL, "Radial Wheel"
    );

    private static KeyMapping yes;
    private static KeyMapping no;
    private static KeyMapping pause;
    private static WheelKey radialWheel;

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
                // hold to open, let go to pick. V is free in vanilla. the constant is sdl's scancode in 26.3, same
                // numbering the event's key() carries, so matches() and isKeyDown both line up with it
                radialWheel = new WheelKey(RADIAL_WHEEL, InputConstants.KEY_V, cat);
            } catch (Throwable t) {
                Safe.report("soprano keys", t);
                return new KeyMapping[0];
            }
        }
        return new KeyMapping[]{yes, no, pause, radialWheel};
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

    static boolean isRadialWheel(KeyEvent event) {
        return radialWheel != null && radialWheel.matches(event);
    }

    // the scancode the wheel key is bound to right now, or -1 when it is unbound or on a mouse button. the wheel's tick
    // asks the keyboard about it so a release it never heard (alt tab, a focus steal) still lets go of the wheel
    static int radialWheelScancode() {
        WheelKey k = radialWheel;
        if (k == null || k.isUnbound()) {
            return -1;
        }
        InputConstants.Key bound = k.bound();
        if (bound == null || bound.getType() != InputConstants.Type.KEYBOARD) {
            return -1;
        }
        return bound.getValue();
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

    // the bound key is protected in KeyMapping and nothing public hands it out, so the wheel's row reads it from inside
    private static final class WheelKey extends KeyMapping {

        WheelKey(String name, int key, Category category) {
            super(name, key, category);
        }

        InputConstants.Key bound() {
            return key;
        }
    }
}
