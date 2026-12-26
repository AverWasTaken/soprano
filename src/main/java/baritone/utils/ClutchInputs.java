/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

import baritone.pathing.movement.movements.AutoClutch;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;

import java.util.HashSet;
import java.util.Set;

// the player's hands are off the game while a clutch is saving them. only the real keyboard and mouse come through here,
// the clutch talks to the game mode directly and never notices
public final class ClutchInputs {

    // what's physically held, whoever ended up getting the press
    private static final Set<InputConstants.Key> held = new HashSet<>();
    // still held from before the landing. the os repeats a held key as if it was pressed again, so letting go of W for the
    // player lasts about 30ms and then they stroll off the block we just put under them. these wait for a real press
    private static final Set<InputConstants.Key> stale = new HashSet<>();
    // a release nobody locked for must not eat the player's keys
    private static boolean engaged;

    private ClutchInputs() {
    }

    // a screen gets its input no matter what, opening one is how you bail out
    public static boolean locked() {
        if (!AutoClutch.active()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.gui.screen() == null;
    }

    // every raw key and button event, before anything can swallow it
    public static void track(InputConstants.Key key, int action) {
        if (action == InputConstants.RELEASE) {
            held.remove(key);
            stale.remove(key);
        } else if (action == InputConstants.PRESS) {
            held.add(key);
            stale.remove(key);
        }
    }

    // may this press reach the key mappings. letting go always may, or the key sticks
    public static boolean allows(InputConstants.Key key) {
        return !stale.contains(key) && !(locked() && locks(key));
    }

    // head of handleKeybinds: whatever was clicked or held going in is gone, not queued up for after the landing. vanilla
    // then sees no keys and stops the eating and the mining by itself
    public static void drain(Minecraft mc) {
        if (locked()) {
            engaged = true;
            lift(mc.options);
        }
    }

    // the clutch is over, landed or not. does nothing unless there was one
    public static void release(Minecraft mc) {
        if (!engaged) {
            return;
        }
        engaged = false;
        lift(mc.options);
        for (InputConstants.Key key : held) {
            if (locks(key)) {
                stale.add(key);
            }
        }
    }

    private static void lift(Options options) {
        for (KeyMapping mapping : options.keyMappings) {
            if (free(options, mapping)) {
                continue;
            }
            while (mapping.consumeClick()) {
                // nope
            }
            if (mapping.isDown()) {
                mapping.setDown(false);
            }
            if (mapping.isDown()) {
                // attack and use can be set to toggle, those ignore false and flip on true
                mapping.setDown(true);
            }
        }
    }

    private static boolean locks(InputConstants.Key key) {
        Options options = Minecraft.getInstance().options;
        for (KeyMapping mapping : options.keyMappings) {
            if (mapping.matches(key) && !free(options, mapping)) {
                return true;
            }
        }
        return false;
    }

    // sneak and sprint only do something through the movement input, which isn't the player's during a clutch. leaving them
    // alone keeps a held sneak held on the landing, and a toggled one toggled. the rest just looks at things
    private static boolean free(Options options, KeyMapping mapping) {
        return mapping == options.keyShift || mapping == options.keySprint
                || mapping == options.keyTogglePerspective || mapping == options.keySmoothCamera
                || mapping == options.keyPlayerList || mapping == options.keyToggleGui
                || mapping == options.keyScreenshot || mapping == options.keyFullscreen
                || mapping.getCategory() == KeyMapping.Category.DEBUG;
    }
}
