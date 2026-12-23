package adris.altoclef.ui.gui.facade;

// Only an explicit click may start the server. Its endpoint grants access to
// this game session, so it belongs only in the player's private setup prompt.
public interface AiAccess {
    record State(boolean running, String endpoint) {
        @Override
        public String toString() {
            return running ? "AI Mode on" : "AI Mode off";
        }
    }

    State state();
    Result start();
    Result stop();

    record Approval(long id, String command) {}

    default Approval approval() {
        return null;
    }

    default Result decide(long id, boolean approve) {
        return Result.fail("This request is no longer available.");
    }

    AiAccess NONE = new AiAccess() {
        public State state() {
            return new State(false, "");
        }

        public Result start() {
            return Result.fail("AI Mode is unavailable in this view.");
        }

        public Result stop() {
            return Result.ok("AI Mode is off.");
        }
    };
}
