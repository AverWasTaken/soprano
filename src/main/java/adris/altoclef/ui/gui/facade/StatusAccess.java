package adris.altoclef.ui.gui.facade;

// the status strip and its execution controls
public interface StatusAccess {

    // line is the headline ("Mining iron_ore", "Idle"), detail the small text after it ("goal 120 64 -30"),
    // gamerPhase the run's phase name while #gamer is active, null otherwise
    record Activity(boolean busy, String line, String detail, String gamerPhase, boolean paused) {
        public Activity(boolean busy, String line, String detail, String gamerPhase) {
            this(busy, line, detail, gamerPhase, false);
        }

        public boolean gamerRunning() {
            return gamerPhase != null;
        }
    }

    Activity activity();

    // Use the action the player clicked even if a command changed the state since the last poll.
    default Result setPaused(boolean paused) {
        return Result.fail("Pause controls are unavailable here.");
    }

    // same calls as #stop
    Result stop();
}
