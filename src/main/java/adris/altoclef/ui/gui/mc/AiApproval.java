package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.facade.AiAccess.Approval;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.Safe;
import baritone.api.utils.Helper;

import java.util.function.Consumer;
import java.util.function.Supplier;

// Only the Minecraft client thread can offer or answer a request. There is no
// network tool for approving one. The id outlives world changes and restarts.
final class AiApproval {
    private record Request(Approval view, Supplier<Result> run, Consumer<Result> notifyAgent) {}

    private static long sequence;
    private static Request current;

    private AiApproval() {}

    static void request(String line, Supplier<Result> onApproved, Consumer<Result> onDecision) {
        offer(line, onApproved, onDecision);
        Safe.run("AI Mode request", () -> Helper.HELPER.logDirect(
                "An agent wants to run a command. Open AI Mode in the Soprano menu to review it."));
    }

    // Keep the pending decision independent of how the game delivers the notice.
    static void offer(String line, Supplier<Result> onApproved, Consumer<Result> onDecision) {
        if (current != null) {
            throw new McpProtocol.Failure("A command is already waiting for the player.");
        }
        if (line.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                || c == '§' || c == 0x2028 || c == 0x2029)) {
            throw new McpProtocol.Failure("The command contains hidden or formatting characters.");
        }
        current = new Request(new Approval(++sequence, line), onApproved, onDecision);
    }

    static Approval pending() {
        return current == null ? null : current.view();
    }

    static Result decide(long id, boolean approve) {
        Request request = current;
        if (request == null || request.view().id() != id) {
            return Result.fail("This request is no longer available.");
        }
        // Consume first. Even a command that changes worlds cannot run twice.
        current = null;
        Result result;
        try {
            result = approve ? request.run().get() : Result.fail("The player declined the command.");
        } catch (RuntimeException e) {
            result = Result.fail("The command failed. Check the game before trying again.");
        }
        request.notifyAgent().accept(result);
        return approve ? result : Result.ok("Command declined.");
    }

    static void clear() {
        Request request = current;
        current = null;
        if (request != null) {
            request.notifyAgent().accept(Result.fail("The approval expired. Ask the player before trying again."));
        }
    }
}
