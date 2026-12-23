package adris.altoclef.ui.gui.mc;

import adris.altoclef.Debug;
import adris.altoclef.commands.AltoClefCommands;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.model.KeyBind;
import baritone.Baritone;
import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.command.defaults.ExecutionControlCommands;
import baritone.effortless.BuildMode;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;

// the front door: the keyboard mixin asks onKey for every press, #gui calls open
public final class GuiHotkey {

    private GuiHotkey() {
    }

    // true means the press was ours and the game should not see it. the event is the game's (sdl scancode, repeat is -1),
    // the bind is the setting's (glfw number), McKeys is the bridge
    public static boolean onKey(KeyEvent event, int action) {
        // the corner toast's Y / N first: only while it's asking with nothing open, so it never fights the gui key.
        // under the inventory or the pause menu the screen gets the key first (MixinScreenTripKeys)
        if (TripToastHud.onKey(event, action)) {
            return true;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            // the game looks at ctrl+b (narrator) before it asks the screen, and a text field of ours is not an edit box
            // it knows about, so typing it in the search field would flip the narrator. hand it to the screen ourselves
            // same test vanilla runs: the layout's b (shortcutKey is the keycode, not the physical key) and the platform's
            // shortcut modifier, so it also holds on azerty and with cmd on a mac
            if (event.shortcutKey() == InputConstants.KEYCODE_B && (action == InputConstants.PRESS || action == InputConstants.REPEAT)
                    && event.hasControlDownWithQuirk() && mc.gui.screen() instanceof GuiScreen gui) {
                gui.keyPressed(event);
                return true;
            }
            // the pause key, only with nothing open: a screen means typing or clicking around, never a toggle
            if (action == InputConstants.PRESS && mc.gui.screen() == null && mc.player != null && SopranoKeys.isPause(event)) {
                togglePause();
                return true;
            }
            // same rule for the command keys. an unbound one matches nothing, so out of the box this never fires
            if (action == InputConstants.PRESS && mc.gui.screen() == null && mc.player != null) {
                int n = SopranoKeys.commandKey(event);
                if (n > 0) {
                    runCommandKey(n);
                    return true;
                }
            }
            // Effortless Soprano's keys, same rule again: the radial (held or tapped) and the build mode toggle
            if (action == InputConstants.PRESS && mc.gui.screen() == null) {
                if (SopranoKeys.isRadial(event) && EffortlessRadialScreen.open()) {
                    return true;
                }
                if (SopranoKeys.isToggle(event) && mc.player != null) {
                    BuildMode.toggle();
                    return true;
                }
            }
            int key = McKeys.toKit(event.key());
            if (action != InputConstants.PRESS || key < 0) {
                return false;
            }
            Settings s = Baritone.settings();
            KeyBind bind = new KeyBind(s.guiKey.value);
            bind.enabled = s.guiKeyEnabled.value;
            if (!bind.opens(key, mc.gui.screen() != null) || !canOpen(mc)) {
                return false;
            }
            show(mc);
            return true;
        } catch (Throwable t) {
            Safe.report("gui hotkey", t);
            return false;
        }
    }

    // the typed commands do the work, so the chat line and every check (a builder pause counts) come out the same
    private static void togglePause() {
        IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
        boolean paused = ExecutionControlCommands.isPaused() || b.getBuilderProcess().isPaused();
        b.getCommandManager().execute(paused ? "resume" : "pause");
    }

    // through the same door as a typed line: prefix optional, ; chains, alto commands and baritone ones alike. not
    // executeTrusted, somebody pressed a key so this is the player's own task and a whisperer who had the bot gets told
    static void runCommandKey(int n) {
        String line = commandFor(n);
        if (line == null) {
            Debug.logMessage("Run command " + n + " has nothing to run yet. Set it with " + AltoClefCommands.prefix() + "set keyCommand" + n + " <command>");
            return;
        }
        AltoClefCommands.execute(line, () -> {
        }, Debug::logMessage, false);
    }

    // null when the setting is blank, or only the prefix (which would run help, not what anybody bound a key for)
    static String commandFor(int n) {
        Settings s = Baritone.settings();
        String line = switch (n) {
            case 1 -> s.keyCommand1.value;
            case 2 -> s.keyCommand2.value;
            case 3 -> s.keyCommand3.value;
            case 4 -> s.keyCommand4.value;
            case 5 -> s.keyCommand5.value;
            default -> null;
        };
        if (line == null) {
            return null;
        }
        String text = line.trim();
        String bare = text.startsWith(s.prefix.value) ? text.substring(s.prefix.value.length()).trim() : text;
        return bare.isEmpty() ? null : text;
    }

    // for #gui: null when it is open or on its way, else what to tell the player. it runs from inside chat's enter key,
    // and the chat screen closes itself right after the command, which would take a screen opened now down with it. so
    // open on the next tick, when chat is gone
    public static String open() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof GuiScreen) {
            return null;
        }
        if (mc.player == null || mc.level == null) {
            return "Join a world first, the gui needs one behind it.";
        }
        if (mc.gui.overlay() != null) {
            return "The game is still loading. Try again in a second.";
        }
        mc.schedule(() -> {
            try {
                if (canOpen(mc)) {
                    show(mc);
                }
            } catch (Throwable t) {
                Safe.report("gui open", t);
            }
        });
        return null;
    }

    private static boolean canOpen(Minecraft mc) {
        return mc.gui.screen() == null && mc.player != null && mc.level != null && mc.gui.overlay() == null;
    }

    private static void show(Minecraft mc) {
        if (mc.gui.screen() instanceof GuiScreen) {
            return;
        }
        mc.gui.setScreen(new GuiScreen());
    }
}
