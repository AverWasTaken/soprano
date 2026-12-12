package adris.altoclef.ui.gui.mc;

import adris.altoclef.RoutineRunner;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.mc.move.MoveSession;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.api.BaritoneAPI;
import baritone.command.defaults.ExecutionControlCommands;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

// Client thread only. While a shot is live the renderer sees a rear view. No saved perspective,
// HUD option, camera entity or player rotation needs writing back when it ends.
public final class CinematicCamera {
    private static CinematicFollow shot;
    private static boolean dismissed;

    private CinematicCamera() {
    }

    public static boolean active() {
        return shot != null;
    }

    public static void reset() {
        shot = null;
        dismissed = false;
    }

    // Portal travel starts a fresh orbit in the next dimension, but it's still the same job.
    public static void suspend() {
        shot = null;
    }

    public static void dismiss() {
        shot = null;
        dismissed = true;
    }

    public static CinematicFollow frame(Camera camera) {
        try {
            if (!Baritone.settings().cinematicCamera.value) {
                reset();
                return null;
            }
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            Baritone bot = (Baritone) BaritoneAPI.getProvider().getPrimaryBaritone();
            if (player == null || mc.level == null || !working(bot)) {
                reset();
                return null;
            }
            if (dismissed || camera.entity() != player || camera.isPanoramicMode() || MoveSession.cameraOn()
                    || player.isDeadOrDying() || player.isSleeping() || player.isSpectator()
                    || ExecutionControlCommands.isPaused() || bot.getBuilderProcess().isPaused()) {
                suspend();
                return null;
            }
            long now = System.nanoTime();
            if (shot == null) {
                shot = new CinematicFollow(camera.yRot(), camera.xRot(), now);
            }
            shot.update(player.getX() - player.xo, player.getZ() - player.zo, player.yBodyRot, camera.xRot(), now);
            return shot;
        } catch (Throwable t) {
            dismiss();
            Safe.report("cinematic camera", t);
            return null;
        }
    }

    private static boolean working(Baritone bot) {
        // A bare #goal can stay active forever while the player walks by hand. Count it only after
        // a path request. The idle task, inventory pauses and temporary helpers also get no camera.
        return AltoClefBridge.userTaskActive() || RoutineRunner.get().isRunning()
                || bot.getCustomGoalProcess().isPathingToGoal() || bot.getPathingBehavior().isPathing()
                || bot.getPathingControlManager().otherNonTemporaryActive(bot.getCustomGoalProcess());
    }

    public static float distance(float clear) {
        return shot == null ? clear : shot.distance(clear);
    }

    public static boolean turn(double dx, double dy) {
        if (shot == null) {
            return false;
        }
        shot.turn(dx, dy, System.nanoTime());
        return true;
    }
}
