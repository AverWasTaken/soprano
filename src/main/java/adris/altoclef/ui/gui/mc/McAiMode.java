package adris.altoclef.ui.gui.mc;

import adris.altoclef.chains.UserTaskChain;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.gui.facade.AiAccess;
import adris.altoclef.ui.gui.facade.HistoryAccess;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.Safe;
import baritone.api.command.manager.ICommandManager;

// All entry points are client-thread only. Only start() constructs a listener. Neither
// leaving a world nor opening or closing the menu starts or stops the server.
public final class McAiMode implements AiAccess {
    public static final McAiMode INSTANCE = new McAiMode();
    private AiGame game;
    private McpServer server;

    private McAiMode() {}

    @Override
    public State state() {
        return server == null ? new State(false, "") : new State(true, server.endpoint());
    }

    @Override
    public Result start() {
        if (server != null) return Result.ok("AI Mode is already on.");
        try {
            AiGame next = new AiGame();
            server = new McpServer(next.bridge);
            game = next;
            return Result.ok("AI Mode is on.");
        } catch (Throwable unavailable) {
            return Result.fail("Could not start the local server. Try turning AI Mode on again.");
        }
    }

    @Override
    public Result stop() {
        if (server != null) {
            McpServer old = server;
            server = null;
            AiGame previous = game;
            game = null;
            previous.close();
            old.close();
        }
        return Result.ok("AI Mode is off.");
    }

    @Override
    public Approval approval() {
        return AiApproval.pending();
    }

    @Override
    public Result decide(long id, boolean approve) {
        return AiApproval.decide(id, approve);
    }

    public static void registered(ICommandManager manager) {
        AiCommands.registered(manager);
    }

    public static boolean active() {
        return INSTANCE.game != null;
    }

    public static void tick() {
        AiGame active = INSTANCE.game;
        if (active == null) return;
        Safe.run("AI Mode tick", active::tick);
        // A bad HUD snapshot must not disable the player's stop command.
        active.bridge.tick();
    }

    public static void death() {
        AiGame active = INSTANCE.game;
        if (active != null) Safe.run("AI Mode death", active::death);
    }

    public static void userTaskEnded(Task previous, Task next, UserTaskChain.Outcome outcome) {
        AiGame active = INSTANCE.game;
        if (active != null && previous != null) {
            Safe.run("AI Mode user task", () -> active.userTaskEnded(previous, next, outcome));
        }
    }

    public static Runnable legacyFailure() {
        AiGame active = INSTANCE.game;
        return active == null ? () -> {} : active.legacyFailure();
    }

    static void started(Object owner, String command) {
        AiGame active = INSTANCE.game;
        if (active != null) Safe.run("AI Mode task", () -> active.started(owner, command));
    }

    static void ended(HistoryAccess.Outcome outcome, String reason) {
        AiGame active = INSTANCE.game;
        if (active != null) Safe.run("AI Mode result", () -> active.ended(outcome, reason));
    }
}
