package adris.altoclef.ui.gui.facade;

import java.util.List;

// Completed work in this connection only. Replay resolves an id in the live session,
// never a command supplied by a row that might have outlived the world.
public interface HistoryAccess {
    enum Outcome {
        DONE("Completed"), FAILED("Failed"), STOPPED("Stopped"), REPLACED("Replaced");

        public final String label;

        Outcome(String label) {
            this.label = label;
        }
    }

    record Entry(long id, String title, Outcome outcome, String duration, String reason, String gains,
                 boolean repeatable) {}

    List<Entry> entries();
    Result repeat(long id);

    HistoryAccess NONE = new HistoryAccess() {
        public List<Entry> entries() {
            return List.of();
        }

        public Result repeat(long id) {
            return Result.fail("History is unavailable.");
        }
    };
}
