package adris.altoclef.ui.gui.mc;

import adris.altoclef.RoutineRunner;
import adris.altoclef.resume.SavedTask;
import adris.altoclef.resume.TaskResume;
import adris.altoclef.tasks.construction.SchematicBuildTask;
import adris.altoclef.tasks.resources.BranchMiningTask;
import adris.altoclef.tasks.speedrun.gamer.GamerTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.gui.facade.HistoryAccess;
import adris.altoclef.ui.gui.facade.HistoryAccess.Entry;
import adris.altoclef.ui.gui.facade.HistoryAccess.Outcome;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.model.TaskJournal;
import adris.altoclef.ui.gui.model.Wording;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.api.BaritoneAPI;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.Helper;
import baritone.command.defaults.ExecutionControlCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// All writes are on the client thread. A command is only a possible replay action.
// The task, trip or process that actually started owns the result, including across
// pauses and temporary detours for supplies. A late callback cannot close a newer job.
public final class TaskActivity {
    public record Notice(long id, boolean success, String title, String detail, boolean retryable) {}

    private static final TaskJournal journal = new TaskJournal();
    private static Object connection;
    private static Notice notice;
    private static Request request;
    private static int have;
    private static int need;

    static final HistoryAccess HISTORY = new HistoryAccess() {
        public List<Entry> entries() {
            return connected() ? journal.entries() : List.of();
        }

        public Result repeat(long id) {
            if (!connected()) {
                return Result.fail("That task belongs to another world.");
            }
            String command = journal.command(id, dimension());
            if (command == null) {
                return Result.fail("Repeat this task in its original dimension.");
            }
            Baritone bot = (Baritone) BaritoneAPI.getProvider().getPrimaryBaritone();
            if (journal.running() || ExecutionControlCommands.isPaused() || AltoClefBridge.userTaskActive()
                    || RoutineRunner.get().isRunning() || bot.getCustomGoalProcess().isPathingToGoal()
                    || bot.getPathingControlManager().otherNonTemporaryActive(bot.getCustomGoalProcess())) {
                return Result.fail("Stop the current task before starting another.");
            }
            return new McCommands().run(command);
        }
    };

    private TaskActivity() {}

    // Only the player's input handlers open this scope. A whisper, automation step,
    // API call or idle command is never a source of replayable text.
    public static final class Request implements AutoCloseable {
        private final Request previous = request;
        private final String command;
        private final boolean userTask;
        private final boolean travel;
        private boolean started;
        // the line as typed, and what starts the same job again after a restart when that isn't the line
        private final String raw;
        private SavedTask.Job again;

        private Request(String line) {
            command = TaskJournal.repeatable(line);
            userTask = TaskJournal.userTask(line);
            travel = TaskJournal.travel(line);
            raw = line;
            // the gui's creative build opens a second scope inside its own
            again = line == null && previous != null ? previous.again : null;
            request = this;
        }

        @Override
        public void close() {
            request = previous;
        }
    }

    public static Request command(String line) {
        return new Request(line);
    }

    // for the jobs that depend on where the player stood when they asked, the typed line isn't enough to find them again
    public static void resumeAs(SavedTask.Job job) {
        if (request != null && !request.started) {
            request.again = job;
        }
    }

    // a saved task's line, run the way the player's own typing is so it lands in the history again
    public static Result again(String line) {
        return new McCommands().run(line);
    }

    public static void requested(Object owner, String label) {
        if (request != null && !request.started) {
            start(owner, label, request.command);
        }
    }

    public static void trip(Goal goal) {
        // RoutineGotoTask runs the stock goto command too. That trip is just one
        // step of a routine and must never take over its history or notification.
        if (request == null || !request.travel || request.started) {
            return;
        }
        Safe.run("trip history", () -> {
            String destination = McStatus.goalText(goal);
            String command = request.command;
            if (command == null && goal instanceof GoalBlock block) {
                var p = block.getGoalPos();
                command = "goto " + p.getX() + " " + p.getY() + " " + p.getZ();
            }
            request.again = SavedTask.trip(goal);
            start(goal, destination.isBlank() ? "Travel" : destination, command);
        });
    }

    public static void task(Task task) {
        if ((request != null && request.userTask && !request.started) || task instanceof SchematicBuildTask) {
            Safe.run("task name", () -> start(task, task.getHudName(), request == null ? null : request.command));
        }
    }

    public static void routine(Object owner, String name) {
        start(owner, name, null);
    }

    private static void start(Object owner, String label, String command) {
        Safe.run("task start", () -> {
            Minecraft mc = Minecraft.getInstance();
            if (owner == null || mc.player == null || mc.level == null || mc.getConnection() == null) {
                return;
            }
            if (!connected()) {
                clear();
                connection = mc.getConnection();
            }
            if (request != null) {
                request.started = true;
            }
            notice = null;
            have = need = 0;
            String title = label == null || label.isBlank() ? "Task" : Wording.soprano(label);
            journal.start(owner, title, command, dimension(), System.nanoTime(), inventory());
            McAiMode.started(owner, command);
            SavedTask.Job job = request == null ? null : request.again != null ? request.again : SavedTask.typed(request.raw);
            // baritone's own jobs are about the blocks around here. altoclef's know their way through a portal
            boolean here = !(owner instanceof Task) || owner instanceof SchematicBuildTask || owner instanceof BranchMiningTask;
            TaskResume.started(job, title, here);
        });
    }

    public static boolean cardsEnabled() {
        return Safe.test("task notifications", () ->
                Baritone.settings().taskNotifications.value && !Minecraft.getInstance().gui.hud.isHidden());
    }

    public static boolean tracked(Object owner) {
        return journal.owns(owner);
    }

    public static boolean showOnPanel(Object owner) {
        return tracked(owner) && cardsEnabled() && Baritone.settings().altoShowTaskChains.value;
    }

    public static void progress(Object owner, int count, int target) {
        if (tracked(owner)) {
            have = count;
            need = target;
        }
    }

    // Ordinary Baritone commands have no AltoClef task tree. The panel can still
    // show their goal and reuse the very same count that decides when mining ends.
    public record Current(String title, String progress, long millis) {}

    public static Current current() {
        if (!journal.running() || !connected()) {
            return null;
        }
        return new Current(journal.title(), need > 0 ? have + "/" + need : "", journal.elapsedMillis(System.nanoTime()));
    }

    public static boolean completed(Object owner) {
        if (!tracked(owner)) {
            return false;
        }
        finish(owner, Outcome.DONE, "");
        return true;
    }

    public static boolean failed(Object owner, String reason) {
        if (!tracked(owner)) {
            return false;
        }
        finish(owner, Outcome.FAILED, reason);
        return true;
    }

    public static void stopped(Object owner) {
        finish(owner, Outcome.STOPPED, "");
    }

    public static void replaced(Object owner) {
        finish(owner, Outcome.REPLACED, "");
    }

    public static void taskEnded(Task task, boolean finished) {
        if (!tracked(task)) {
            return;
        }
        if (!finished) {
            stopped(task);
        } else if (task instanceof SchematicBuildTask build && build.failureReason() != null) {
            failed(task, build.failureReason());
        } else if (task instanceof GamerTask gamer && gamer.runFailure() != null) {
            failed(task, gamer.runFailure());
        } else {
            completed(task);
        }
    }

    private static void finish(Object owner, Outcome outcome, String reason) {
        if (!journal.owns(owner)) {
            return;
        }
        Safe.run("task result", () -> {
            if (!connected()) {
                clear();
                return;
            }
            Entry e = journal.finish(owner, outcome, Wording.soprano(reason), System.nanoTime(), inventory());
            if (e != null) McAiMode.ended(outcome, e.reason());
            TaskResume.ended();
            if (e == null || outcome == Outcome.REPLACED || outcome == Outcome.STOPPED) {
                return;
            }
            boolean success = outcome == Outcome.DONE;
            String detail = success ? "Completed in " + e.duration() + (e.gains().isEmpty() ? "" : " · " + e.gains())
                    : (e.reason().isBlank() ? "Could not finish this task." : e.reason());
            if (cardsEnabled()) {
                notice = new Notice(e.id(), success, e.title(), detail, !success && e.repeatable());
            } else {
                Helper.HELPER.logDirect(e.title() + " · " + detail);
            }
            TaskSounds.result(success);
        });
    }

    private static Map<String, Integer> inventory() {
        Map<String, Integer> counts = new HashMap<>();
        for (ItemStack stack : Minecraft.getInstance().player.getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty()) {
                counts.merge(stack.getItemName().getString(), stack.getCount(), Integer::sum);
            }
        }
        return counts;
    }

    private static boolean connected() {
        return connection != null && connection == Minecraft.getInstance().getConnection()
                && Minecraft.getInstance().level != null && Minecraft.getInstance().player != null;
    }

    private static String dimension() {
        return Minecraft.getInstance().level.dimension().identifier().toString();
    }

    public static Notice notice() {
        return notice != null && connected() ? notice : null;
    }

    public static void dismiss(long id) {
        if (notice != null && notice.id() == id) {
            notice = null;
        }
    }

    public static void retry(long id) {
        Notice shown = notice();
        if (shown == null || !shown.retryable() || shown.id() != id) {
            return;
        }
        dismiss(id);
        Result result = HISTORY.repeat(id);
        if (!result.ok()) {
            Helper.HELPER.logDirect(result.message());
        }
    }

    public static void tick() {
        if (connection != null && !connected()) {
            clear();
        }
        TaskSounds.tick();
    }

    public static void clear() {
        journal.clear();
        // the file stays. leaving the world is exactly what it's for
        TaskResume.left();
        connection = null;
        notice = null;
        TaskSounds.clear();
    }
}
