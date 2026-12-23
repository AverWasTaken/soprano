package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.kit.Safe;
import baritone.Baritone;

// One short phrase at a time on the existing title instrument. A new event replaces any
// outstanding note, so rapid pause/resume and two simultaneous questions cannot pile up.
public final class TaskSounds {
    private static int next;
    private static int delay;

    private TaskSounds() {}

    public static void pause(boolean paused) {
        phrase(paused ? 1 : 4, -1);
    }

    public static void question() {
        phrase(4, 5);
    }

    static void result(boolean success) {
        phrase(success ? 2 : 3, success ? 5 : 0);
    }

    private static void phrase(int first, int second) {
        delay = 0;
        if (play(first) && second >= 0) {
            next = second;
            delay = 3;
        }
    }

    private static boolean play(int step) {
        return Safe.test("task chime", () -> {
            float volume = Baritone.settings().taskSoundVolume.value;
            if (!Float.isFinite(volume) || volume <= 0) {
                return false;
            }
            MenuSounds.chime(step, Math.min(1f, volume));
            return true;
        });
    }

    static void tick() {
        if (delay > 0 && --delay == 0) {
            play(next);
        }
    }

    static void clear() {
        delay = 0;
    }
}
