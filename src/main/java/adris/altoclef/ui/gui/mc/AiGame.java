package adris.altoclef.ui.gui.mc;

import adris.altoclef.RoutineRunner;
import adris.altoclef.chains.UserTaskChain;
import adris.altoclef.commands.AltoClefCommands;
import adris.altoclef.tasks.squashed.GatherBillTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.gui.facade.HistoryAccess.Outcome;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.hud.ToastView;
import adris.altoclef.ui.gui.mc.McpProtocol.Failure;
import adris.altoclef.ui.gui.model.MovementProfiles;
import adris.altoclef.ui.gui.tabs.SettingWords;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.api.BaritoneAPI;
import baritone.api.command.ICommand;
import baritone.command.defaults.ExecutionControlCommands;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.UUID;

// One launch, potentially many connections. Never pass a game object to an HTTP worker.
final class AiGame {
    final AiBridge bridge = new AiBridge(this::call);
    private final Minecraft mc = Minecraft.getInstance();
    private final McSettings settings = new McSettings();
    private Object connection;
    private String world = "";
    private boolean closed;
    private boolean dead;
    private boolean gamePaused;
    private boolean pathingPaused;
    private ToastView.Key questionKey;
    private String question = "";
    private long sequence;
    private String task = "";
    private Object agentOwner;
    private String dispatch;
    private boolean dispatchFailed;
    private String progress = "";
    private long nextProgress;

    void close() {
        closed = true;
        bridge.close();
        AiApproval.clear();
    }

    private Object currentConnection() {
        return mc.player == null || mc.level == null ? null : mc.getConnection();
    }

    private void syncWorld() {
        Object current = currentConnection();
        if (connection == current) return;
        if (connection != null) {
            AiApproval.clear();
            event("disconnected", "Left the world. Check status and ask the player before starting again.");
            task = progress = question = "";
            questionKey = null;
            agentOwner = null;
            gamePaused = pathingPaused = dead = false;
        }
        connection = current;
        world = current == null ? "" : UUID.randomUUID().toString();
        if (current != null) event("connected", "Joined " + dimension() + ". Check status for this world.");
    }

    void tick() {
        syncWorld();
        if (connection != null) {
            if (!mc.player.isAlive()) death();
            else if (dead) {
                dead = false;
                event("respawned", "Player is alive again. Ask before retrying.");
            }
            if (task.isEmpty() && TaskActivity.current() != null) started(null, null);
            observe();
        }
    }

    void death() {
        syncWorld();
        if (connection == null || dead) return;
        dead = true;
        event("death", "Player died in " + dimension() + " at " + position() + ". Ask before retrying.");
        AiApproval.clear();
        // An existing auto-respawn preference must not silently resume an agent's job.
        // Never cancel work that the player took over, or a task already running at startup.
        if (agentOwner != null && (TaskActivity.tracked(agentOwner) || agentOwner == userTask())) {
            new McCommands().run("stop", AiCommands.resolve("stop"));
        }
    }

    private void observe() {
        if (gamePaused != mc.isPaused()) {
            gamePaused = mc.isPaused();
            event(gamePaused ? "game_paused" : "game_resumed", gamePaused ? "Minecraft is paused." : "Minecraft resumed.");
        }
        boolean paused = paused();
        if (pathingPaused != paused) {
            pathingPaused = paused;
            event(paused ? "paused" : "resumed", paused ? "Soprano paused." : "Soprano resumed.");
        }
        ToastView view = TripToastHud.currentView();
        ToastView.Key key = view != null && view.asking() ? view.key() : null;
        if (!Objects.equals(questionKey, key)) {
            questionKey = key;
            question = key == null ? "" : view.title() + " " + view.body();
            if (key == null) event("question_closed", "The in-game question closed.");
            else event("question", question + " Ask the player to answer in game.");
        }
        if (!task.isEmpty() && !dead && !gamePaused && System.nanoTime() - nextProgress >= 0) {
            nextProgress = System.nanoTime() + (agentOwner instanceof GatherBillTask ? 2_000_000_000L : 10_000_000_000L);
            String now = progress();
            if (!now.isBlank() && !now.equals(progress)) event("progress", task + " · " + now);
            progress = now;
        }
    }

    private String progress() {
        if (agentOwner instanceof GatherBillTask gather) {
            StringJoiner counts = new StringJoiner(", ");
            for (var target : gather.hudTargets()) {
                int have = 0;
                for (var stack : mc.player.getInventory().getNonEquipmentItems()) {
                    if (!stack.isEmpty() && target.matches(stack.getItem())) have += stack.getCount();
                }
                counts.add((target.isCatalogueItem() ? target.getCatalogueName() : "item") + " " + have + "/" + target.getTargetCount());
            }
            return counts.toString();
        }
        var current = TaskActivity.current();
        if (current != null && !current.progress().isEmpty()) return current.progress();
        return agentOwner != null ? dimension() + " at " + position() : "";
    }

    void started(Object owner, String command) {
        syncWorld();
        if (connection == null) return;
        if (!task.isEmpty()) ended(Outcome.REPLACED, "");
        sequence++;
        agentOwner = dispatch == null ? null : owner;
        // No raw HUD labels, routine names, chat messages or file paths from player-issued work.
        task = dispatch != null ? dispatch : command == null ? "Player task" : "Player task: " + command.split("\\s+", 2)[0];
        progress = "";
        nextProgress = System.nanoTime();
        event("started", task);
    }

    void ended(Outcome outcome, String reason) {
        if (task.isEmpty()) return;
        String detail = task + " · " + outcome.label;
        if (outcome == Outcome.FAILED && agentOwner != null && AiCommands.direct(task.split(" ", 2)[0], task)
                && !reason.isBlank()) detail += ". " + reason;
        if (outcome != Outcome.DONE) detail += ". Ask before retrying.";
        event(outcome.name().toLowerCase(Locale.ROOT), detail);
        task = progress = "";
        agentOwner = null;
    }

    // The history panel deliberately skips older custom routines. Follow the actual
    // root task through its callback instead, without making the routine replayable.
    void userTaskEnded(Task previous, Task next, UserTaskChain.Outcome outcome) {
        if (previous != agentOwner) return; // journaled jobs already reported their outcome
        if (outcome == UserTaskChain.Outcome.FINISHED && next != null) {
            agentOwner = next;
            progress = "";
            nextProgress = System.nanoTime();
            event("progress", "Continuing to the next step.");
            return;
        }
        if (outcome == UserTaskChain.Outcome.CANCELLED) AltoClefCommands.abortSequences();
        ended(switch (outcome) {
            case FINISHED -> Outcome.DONE;
            case CANCELLED -> Outcome.STOPPED;
            case REPLACED -> Outcome.REPLACED;
        }, "");
    }

    private void event(String type, String message) {
        bridge.publish(world, taskId(), type, message);
    }

    private long taskId() {
        return task.isEmpty() ? 0 : sequence;
    }

    private Map<String, ?> call(String name, JsonObject args) {
        if (name.equals("commands")) return AiCommands.help(args.has("name") ? args.get("name").getAsString() : null);
        syncWorld();
        if (name.equals("status")) return status();
        if (connection == null) throw new Failure("Join a world first. Check status before continuing.");
        if (name.equals("inventory")) return inventory();
        requireSession(args.get("worldSession").getAsString());
        if (name.equals("set_profile")) {
            if (AiApproval.pending() != null) throw new Failure("A command is waiting for in-game approval.");
            String requested = args.get("name").getAsString();
            var profile = MovementProfiles.PRESETS.stream().filter(p -> p.name().equals(requested)).findFirst().orElseThrow();
            Result result = settings.applyProfile(profile);
            if (!result.ok()) throw new Failure(result.message());
            event("profile", result.message());
            return Map.of("message", result.message(), "profile", profile.name(), "cursor", bridge.cursor());
        }
        if (name.equals("run_command")) return run(args.get("command").getAsString());
        throw new Failure("Unknown tool.");
    }

    private void requireSession(String expected) {
        if (closed || connection == null || connection != currentConnection() || !world.equals(expected)) {
            throw new Failure("The world changed. Check status and ask the player before continuing.");
        }
    }

    private Map<String, ?> run(String line) {
        String label = AiCommands.label(line);
        ICommand command = AiCommands.resolve(label);
        boolean control = AiCommands.control(label);
        if (!control) requireLocal();
        if (!control && AiApproval.pending() != null) throw new Failure("A command is waiting for in-game approval.");
        if (!control && (dead || !mc.player.isAlive())) throw new Failure("Player died. Ask before retrying.");
        long before = bridge.cursor();
        if (!AiCommands.direct(label, line)) {
            Pending pending = new Pending(label, line, command);
            AiApproval.request(line, pending::approve, pending::decided);
            event("approval_requested", "Review " + label + " in the AI Mode tab.");
            return Map.of("pendingApproval", true, "command", label, "cursor", before);
        }
        if (!control && busy()) throw new Failure("Soprano is busy. Ask the player before stopping the current task.");
        if (label.equals("stop")) AiApproval.clear();
        long prior = sequence;
        Result result = execute(line, command);
        if (!result.ok()) {
            event("command_failed", label + " failed. Ask before retrying.");
            throw new Failure(result.message());
        }
        if (sequence == prior) event("command", "Executed " + label + ". Check status for the result.");
        return Map.of("accepted", true, "cursor", before, "taskId", sequence == prior ? 0 : sequence,
                "gamePaused", mc.isPaused(), "message", "Check events and inventory before reporting success.");
    }

    private Result execute(String line, ICommand command) {
        Task previous = userTask();
        dispatch = line;
        dispatchFailed = false;
        try {
            Result result = new McCommands().run(line, command);
            if (dispatchFailed) return Result.fail("A step in the saved routine failed. Check the game for details.");
            Task current = userTask();
            if (result.ok() && current != null && current != previous && !TaskActivity.tracked(current)
                    && !RoutineRunner.get().isRunning()) {
                started(current, null);
            }
            return result;
        } finally {
            dispatch = null;
        }
    }

    // A bad later step returns through the legacy error callback while the last good
    // step is finishing. Close only this launch's job, before that finish can report success.
    Runnable legacyFailure() {
        if (dispatch == null) return () -> {};
        long before = sequence;
        return () -> {
            if (closed) return;
            if (sequence == before && dispatch != null) dispatchFailed = true;
            if (sequence == before + 1 && agentOwner != null) ended(Outcome.FAILED, "");
        };
    }

    // Commands like inventory and coords use AltoClef.log, which copies the output
    // to the active Butler user. Never send local requests through that context.
    private static void requireLocal() {
        var mod = AltoClefBridge.instanceOrNull();
        if (mod != null && mod.getButler().hasCurrentUser()) {
            throw new Failure("A remote Butler task is active. Wait for it to finish before sending commands.");
        }
    }

    private static Task userTask() {
        var mod = AltoClefBridge.instanceOrNull();
        return mod == null || mod.getUserTaskChain().isRunningIdleTask() ? null : mod.getUserTaskChain().getCurrentTask();
    }

    private final class Pending {
        final String label;
        final String line;
        final ICommand command;
        final String expectedWorld = world;
        final long previous = sequence;
        final long current = taskId();
        final boolean wasBusy = busy();
        boolean approved;

        Pending(String label, String line, ICommand command) {
            this.label = label;
            this.line = line;
            this.command = command;
        }

        Result approve() {
            approved = true;
            requireSession(expectedWorld);
            requireLocal();
            if (!mc.player.isAlive() || dead || AiCommands.resolve(label) != command
                    || previous != sequence || current != taskId() || !wasBusy && busy()) {
                return Result.fail("The game changed. Ask again after checking the current task.");
            }
            return execute(line, command);
        }

        void decided(Result result) {
            if (closed) return;
            String type = !approved ? "approval_rejected" : result.ok() ? "approved" : "command_failed";
            String message = !approved ? " declined or expired." : result.ok() ? " approved and dispatched." : " failed after approval.";
            bridge.publish(expectedWorld, previous != sequence ? sequence : taskId(), type, label + message
                    + (result.ok() ? " Check status for the outcome." : " Ask before retrying."));
        }
    }

    private static Baritone bot() {
        return (Baritone) BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    private static boolean paused() {
        return ExecutionControlCommands.isPaused() || bot().getBuilderProcess().isPaused();
    }

    private boolean busy() {
        var bot = bot();
        return TaskActivity.current() != null || paused() || userTask() != null
                || RoutineRunner.get().isRunning() || bot.getCustomGoalProcess().isPathingToGoal()
                || bot.getPathingControlManager().otherNonTemporaryActive(bot.getCustomGoalProcess());
    }

    private String dimension() {
        return mc.level.dimension().identifier().toString();
    }

    private List<Integer> position() {
        var pos = mc.player.blockPosition();
        return List.of(pos.getX(), pos.getY(), pos.getZ());
    }

    private Map<String, ?> status() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("cursor", bridge.cursor());
        status.put("connected", connection != null);
        status.put("gamePaused", mc.isPaused());
        status.put("worldSession", world);
        if (connection == null) return status;
        status.put("dimension", dimension());
        status.put("position", position());
        status.put("dead", dead);
        status.put("health", mc.player.getHealth());
        status.put("food", mc.player.getFoodData().getFoodLevel());
        status.put("pathingPaused", paused());
        status.put("busy", busy());
        status.put("taskId", taskId());
        status.put("task", task);
        status.put("progress", progress);
        status.put("question", question);
        status.put("pendingApproval", AiApproval.pending() != null);
        status.put("profile", profile());
        status.put("fastMode", Baritone.settings().fastMode.value);
        return status;
    }

    private String profile() {
        for (var preset : MovementProfiles.PRESETS) {
            if (preset.values().entrySet().stream().allMatch(e -> {
                var v = settings.get(e.getKey());
                return v != null && SettingWords.sameValue(v.kind(), v.value(), e.getValue());
            })) return preset.name();
        }
        return "Custom";
    }

    private Map<String, ?> inventory() {
        Map<String, Integer> items = new TreeMap<>();
        var bag = mc.player.getInventory();
        for (int i = 0; i < bag.getContainerSize(); i++) {
            var stack = bag.getItem(i);
            if (!stack.isEmpty()) items.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return Map.of("worldSession", world, "items", items);
    }
}
