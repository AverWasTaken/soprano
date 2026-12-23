package adris.altoclef.ui;

import adris.altoclef.tasks.ResourceTask;
import adris.altoclef.tasks.squashed.GatherBillTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.gui.hud.StatusPanel.Role;
import adris.altoclef.ui.gui.hud.StatusPanel.Row;
import adris.altoclef.ui.gui.kit.Icon;
import adris.altoclef.util.ItemTarget;
import adris.altoclef.util.helpers.RecipeBill;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// For one #get. The game may replace a child for many reasons, including a broken tool or a fight.
// Only a target observed going from short to held gets a check. Keep that milestone when a craft uses it up.
final class GetProgress {
    private final List<ItemTarget> watching = new ArrayList<>();
    private final List<ItemTarget> completed = new ArrayList<>(2);

    List<Row> rows(GatherBillTask goal, List<Task> tasks, List<ItemStack> bag, boolean interrupted) {
        Task current = null;
        for (int i = tasks.size() - 1; i >= 0; i--) {
            Task task = tasks.get(i);
            if (task == goal) {
                break;
            }
            if (current == null && !task.hudPlumbing()) {
                current = task;
            }
            // "Mining raw iron" says more than the click or movement at the bottom of the tree.
            if (!interrupted && task instanceof ResourceTask) {
                current = task;
                break;
            }
        }
        ItemTarget[] working = current instanceof ResourceTask resource && !interrupted
                ? resource.getItemTargets() : new ItemTarget[0];
        return rowsForStep(goal, current, working, bag, interrupted);
    }

    List<Row> rowsForStep(GatherBillTask goal, Task current, ItemTarget[] working, List<ItemStack> bag, boolean interrupted) {
        ItemTarget[] targets = goal.hudTargets();
        observe(working, bag);
        List<Row> rows = new ArrayList<>(6);
        String total = Arrays.equals(targets, working) ? "" : count(targets, bag);
        String title = goal.getHudName();
        rows.add(new Row(title, total, Role.ROOT, Icon.GET));
        for (ItemTarget done : completed) {
            if (!includes(working, done)) {
                rows.add(new Row(HudText.items(done), "", Role.DONE, Icon.CHECK));
            }
        }
        String action = current == null ? (interrupted ? "" : goal.getHudState()) : current.getHudName();
        String state = count(working, bag);
        if (state.isEmpty() && current != null) {
            state = current.getHudState();
        }
        if (action.isBlank() || action.equals(title)) {
            action = interrupted ? "Waiting to continue" : "Gathering items";
        }
        rows.add(new Row(action, state, Role.CURRENT, Icon.DOT));
        int planned = 0;
        for (RecipeBill.Node step : goal.hudPlan()) {
            ItemTarget target = new ItemTarget(step.name(), step.gross());
            if (target.isEmpty() || includes(working, target)) {
                continue;
            }
            // The bill also credits items already in a crafting grid. Reduce its shortfall for later pickups.
            int remaining = Math.min(step.net(), step.gross() - held(target, bag));
            if (remaining <= 0) {
                continue;
            }
            String verb = step.kind() == null ? "Collect " : switch (step.kind()) {
                case CRAFT, CRAFT_TABLE -> "Craft ";
                case SMELT -> "Smelt ";
                case FILL -> "Fill ";
            };
            rows.add(new Row(verb + HudText.items(new ItemTarget(target, remaining)), "Planned", Role.PLANNED, Icon.RING));
            if (++planned == 2) {
                break;
            }
        }
        return rows;
    }

    private static boolean includes(ItemTarget[] targets, ItemTarget wanted) {
        for (ItemTarget target : targets) {
            if (target != null && Arrays.equals(target.getMatches(), wanted.getMatches())) {
                return true;
            }
        }
        return false;
    }

    private void observe(ItemTarget[] working, List<ItemStack> bag) {
        for (ItemTarget previous : watching) {
            if (held(previous, bag) >= previous.getTargetCount()) {
                completed.remove(previous);
                completed.add(previous);
                if (completed.size() > 2) {
                    completed.remove(0);
                }
            }
        }
        watching.clear();
        for (ItemTarget target : working) {
            if (counted(target) && held(target, bag) < target.getTargetCount()) {
                watching.add(target);
            }
        }
    }

    // Count what is put away, like GatherBillTask.isFinished. The cursor and an open crafting grid don't qualify.
    private static int held(ItemTarget target, List<ItemStack> bag) {
        int have = 0;
        for (ItemStack stack : bag) {
            if (!stack.isEmpty() && target.matches(stack.getItem())) {
                have += stack.getCount();
            }
        }
        return have;
    }

    private static boolean counted(ItemTarget target) {
        return target != null && !target.isEmpty() && target.getTargetCount() > 0 && target.getTargetCount() <= 9999;
    }

    static String count(ItemTarget[] targets, List<ItemStack> bag) {
        if (targets.length == 0) {
            return "";
        }
        int met = 0;
        for (ItemTarget target : targets) {
            if (!counted(target)) {
                return "";
            }
            int have = held(target, bag);
            if (targets.length == 1) {
                return have + "/" + target.getTargetCount();
            }
            if (have >= target.getTargetCount()) {
                met++;
            }
        }
        return met + "/" + targets.length + " targets";
    }
}
