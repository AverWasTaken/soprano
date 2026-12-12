package adris.altoclef.ui;

import adris.altoclef.AltoClef;
import adris.altoclef.chains.UserTaskChain;
import adris.altoclef.tasks.ResourceTask;
import adris.altoclef.tasks.squashed.GatherBillTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.tasksystem.TaskChain;
import adris.altoclef.ui.gui.hud.StatusPanel;
import adris.altoclef.ui.gui.hud.StatusRows;
import adris.altoclef.ui.gui.hud.TaskIcons;
import adris.altoclef.ui.gui.mc.StatusPanelHud;
import adris.altoclef.ui.gui.mc.TaskActivity;
import baritone.Baritone;
import baritone.api.Settings;
import baritone.command.defaults.ExecutionControlCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

// The goal and active chain in the top left. Project the planner and inventory once a tick, never per frame.
public class CommandStatusOverlay {

    // laid out once per tick, drawn every frame
    private List<StatusPanel.Row> _rows = List.of();
    private int _keepTop = 1;
    private String _timer;
    private long _layoutTick = -1;
    private boolean _layoutActive;

    private Task _root;
    private long _started;
    private GetProgress _progress;

    // Every frame, from AltoClef inside StatusPanelHud.guard. Direct travel and
    // mining commands can still have a goal when the task runner is idle.
    public void render(AltoClef mod, GuiGraphicsExtractor graphics, boolean active) {
        Minecraft mc = Minecraft.getInstance();
        // off is off: no task strings get built for a panel nobody sees
        if (mc.level == null || mc.player == null || !Baritone.settings().altoShowTaskChains.value) {
            StatusPanelHud.render(graphics, null, 1, null, true);
            _layoutTick = -1;
            _root = null;
            _progress = null;
            return;
        }
        long now = System.currentTimeMillis();
        long tick = mc.level.getGameTime();
        if (tick != _layoutTick || active != _layoutActive) {
            _layoutTick = tick;
            _layoutActive = active;
            layout(mod, active, now, mc.player.getInventory().getNonEquipmentItems());
        }
        // f1 hides the hud and f3 lives in the same corner, it was there first
        boolean hidden = mc.gui.hud.isHidden() || mc.getDebugOverlay().showDebugScreen();
        StatusPanelHud.render(graphics, shownRows(), _keepTop, _timer, hidden);
    }

    private void layout(AltoClef mod, boolean active, long now, List<ItemStack> bag) {
        TaskChain chain = active ? mod.getTaskRunner().getCurrentTaskChain() : null;
        List<Task> tasks = chain == null ? List.of() : chain.getTasks();
        UserTaskChain user = mod.getUserTaskChain();
        Task goal = active && !user.isRunningIdleTask() ? user.getCurrentTask() : null;
        // The chain caches the last tick. A replacement command can already own the goal before its first tick.
        if (chain == user && !tasks.isEmpty() && tasks.get(0) != user.getCurrentTask()) {
            tasks = List.of();
        }
        Task root = goal != null ? goal : tasks.isEmpty() ? null : tasks.get(0);
        if (root != _root) {
            _root = root;
            _started = now;
            _progress = root instanceof GatherBillTask ? new GetProgress() : null;
        }
        long elapsed = goal == null ? now - _started : (long) (user.elapsedSeconds() * 1000);
        boolean detailed = Baritone.settings().altoHudDetailed.value;
        if (root == null) {
            TaskActivity.Current current = TaskActivity.current();
            if (current != null) {
                _rows = List.of(new StatusPanel.Row(current.title(), current.progress(),
                        StatusPanel.Role.ONLY, TaskIcons.forName(current.title())));
                _keepTop = 1;
                _timer = timerFor(current.millis());
                return;
            }
        }
        if (!detailed && goal instanceof GatherBillTask get) {
            _rows = _progress.rows(get, tasks, bag, chain != null && chain != user);
            _keepTop = 1;
            _timer = timerFor(elapsed);
            return;
        }
        List<StatusRows.TaskLine> lines = new ArrayList<>(tasks.size());
        if (!detailed && goal != null && (chain != user || tasks.isEmpty())) {
            // Keep the player's goal above an interruption such as eating or mob defense.
            lines.add(new StatusRows.TaskLine(goal.getHudName(), goal.getHudState(), null, null, false));
        }
        for (Task task : tasks) {
            // the debug strings are only worth building when somebody is going to read them
            String state = task.getHudState();
            if (!detailed && state.isBlank() && task instanceof ResourceTask resource) {
                state = GetProgress.count(resource.getItemTargets(), bag);
            }
            lines.add(new StatusRows.TaskLine(task.getHudName(), state,
                    detailed ? name(task) : null, detailed ? task.getDebugState() : null, task.hudPlumbing()));
        }
        String chainName = chain == null ? null : chain.getName();
        layoutLines(chainName, chain == null || (!detailed && goal != null) ? null : hudName(chain), lines, elapsed);
    }

    // the settings half of the line building, apart from the task runner so a test can hand it lines. the developer view
    // (altoHudDetailed) is the old hud exactly: class names, raw states, nothing hidden
    void layoutLines(String chainName, String chainHud, List<StatusRows.TaskLine> lines, long elapsed) {
        Settings s = Baritone.settings();
        if (lines.isEmpty()) {
            _rows = List.of();
            _timer = null;
            return;
        }
        _timer = timerFor(elapsed);
        boolean detailed = s.altoHudDetailed.value;
        String header = detailed ? chainName : chainHud;
        _rows = StatusRows.build(header, chainHud, lines, detailed);
        _keepTop = StatusRows.keepTop(header);
    }

    private static String timerFor(long elapsed) {
        String time = Baritone.settings().altoShowTimer.value ? formatElapsed(Math.max(0, elapsed)) : null;
        return ExecutionControlCommands.isPaused() ? (time == null ? "Pathing paused" : time + "  Pathing paused") : time;
    }

    // null is "switched off", which is not the same as "nothing running": off forgets the idle pill too
    List<StatusPanel.Row> shownRows() {
        return Baritone.settings().altoShowTaskChains.value ? _rows : null;
    }

    String timer() {
        return _timer;
    }

    private static String name(Task task) {
        try {
            return task.getDebugName();
        } catch (Throwable t) {
            // a task's debug string is allowed to be sloppy, the hud is not allowed to die from it
            return task.getClass().getSimpleName();
        }
    }

    private static String hudName(TaskChain chain) {
        try {
            return chain.getHudName();
        } catch (Throwable t) {
            return chain.getName();
        }
    }

    static String formatElapsed(long ms) {
        long s = ms / 1000;
        long m = s / 60;
        long h = m / 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m % 60, s % 60) : String.format("%02d:%02d", m, s % 60);
    }
}
