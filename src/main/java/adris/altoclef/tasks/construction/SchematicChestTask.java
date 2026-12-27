package adris.altoclef.tasks.construction;

import adris.altoclef.AltoClef;
import adris.altoclef.tasks.InteractWithBlockTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.trackers.storage.ContainerCache;
import adris.altoclef.trackers.storage.ContainerType;
import adris.altoclef.util.helpers.StorageHelper;
import adris.altoclef.util.helpers.WorldHelper;
import baritone.Baritone;
import baritone.api.utils.Dimension;
import baritone.utils.schematic.library.InventoryCounts;
import baritone.utils.schematic.library.MaterialList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// One pass over the supply chests for a single inventory-sized batch. The cache tells us where to walk,
// never what we actually picked up. A stale entry gets one visit, then the normal gather can cover the shortfall.
final class SchematicChestTask extends Task {
    private static final int OPEN_WAIT = 40;
    private static final int STALL_TICKS = 20 * 15;
    private final List<ContainerCache> remaining;
    private final Map<String, Integer> targets;
    private BlockPos pos;
    private InteractWithBlockTask open;
    private double closest;
    private int stalled;
    private int openWait;
    private int waiting;
    private boolean done;

    SchematicChestTask(List<ContainerCache> nearby, Map<String, Integer> targets) {
        this.remaining = new ArrayList<>(nearby);
        this.targets = targets;
    }

    static List<ContainerCache> nearby(AltoClef mod) {
        double range = Baritone.settings().altoResourceChestLocateRange.value;
        if (range <= 0 || !mod.getItemStorage().hasAnyContainers()) return List.of();
        Vec3 player = mod.getPlayer().position();
        Dimension dimension = WorldHelper.getCurrentDimension();
        return mod.getItemStorage().getCachedContainers(c -> eligible(c, dimension, player, range));
    }

    static boolean eligible(ContainerCache chest, Dimension dimension, Vec3 player, double range) {
        return range > 0 && chest.getDimension() == dimension && chest.getContainerType() == ContainerType.CHEST
            && chest.getBlockPos().closerToCenterThan(player, range);
    }

    static Map<String, Integer> stock(List<ContainerCache> chests, Map<String, Integer> need, Map<String, Integer> have) {
        Map<String, Integer> stock = new LinkedHashMap<>();
        if (chests.isEmpty()) return stock;
        need.forEach((id, count) -> {
            int shortBy = count - have.getOrDefault(id, 0);
            if (shortBy <= 0) return;
            Item item = SchematicBuildTask.item(id);
            int found = 0;
            for (ContainerCache chest : chests) {
                found += chest.getItemCount(item);
                if (found >= shortBy) break;
            }
            if (found > 0) stock.put(id, found);
        });
        return stock;
    }

    @Override
    protected void onStart(AltoClef mod) {
        stalled = waiting = 0;
        closest = Double.MAX_VALUE;
    }

    @Override
    protected Task onTick(AltoClef mod) {
        Vec3 player = mod.getPlayer().position();
        Map<String, Integer> have = InventoryCounts.of(mod.getPlayer().getInventory());
        if (pos == null) {
            ContainerCache next = remaining.stream()
                .filter(c -> !stock(List.of(c), targets, have).isEmpty())
                .min(Comparator.comparingDouble(c -> c.getBlockPos().distToCenterSqr(player))).orElse(null);
            if (next == null) {
                done = true;
                return null;
            }
            remaining.remove(next);
            pos = next.getBlockPos();
            open = new InteractWithBlockTask(pos);
            closest = Double.MAX_VALUE;
            stalled = openWait = waiting = 0;
        }
        double distance = pos.distToCenterSqr(player);
        if (distance + 1 < closest) {
            closest = distance;
            stalled = 0;
        }
        if (++stalled > STALL_TICKS || mod.getItemStorage().getContainerAtPosition(pos).isEmpty()) {
            return leave(mod);
        }
        if (!atChest(mod)) {
            // A second click in flight opens another window on the server. Our transfers would then go to a
            // closed menu, and the late window could be mistaken for the next chest as we turn towards it.
            if (open.getClickStatus() == InteractWithBlockTask.ClickResponse.CLICK_ATTEMPTED && ++openWait < OPEN_WAIT) {
                return null;
            }
            openWait = 0;
            return open;
        }
        ChestMenu menu = (ChestMenu) mod.getPlayer().containerMenu;
        if (!menu.getCarried().isEmpty()) return null;
        Move move = nextMove(menu, targets, have);
        if (move == null) {
            // The open packet can precede the contents. Give an empty screen time to fill.
            if (++waiting < OPEN_WAIT && menu.getContainer().isEmpty()) return null;
            return leave(mod);
        }
        waiting = OPEN_WAIT;
        if (mod.getSlotHandler().takeFromChest(menu, move.from(), move.to(), move.count())) stalled = 0;
        return null;
    }

    record Move(int from, int to, int count) {}

    // Only chest rows are sources. Top up a matching stack before spending another empty inventory slot.
    static Move nextMove(ChestMenu menu, Map<String, Integer> targets, Map<String, Integer> have) {
        int rows = menu.getRowCount() * 9;
        for (int i = 0; i < rows; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (stack.isEmpty()) continue;
            String id = MaterialList.itemId(stack.getItem());
            int take = Math.min(stack.getCount(), targets.getOrDefault(id, 0) - have.getOrDefault(id, 0));
            if (take <= 0) continue;
            int empty = -1;
            for (int j = rows; j < menu.slots.size(); j++) {
                ItemStack dest = menu.getSlot(j).getItem();
                if (dest.isEmpty()) {
                    if (empty < 0) empty = j;
                } else if (ItemStack.isSameItemSameComponents(stack, dest)) {
                    int room = dest.getMaxStackSize() - dest.getCount();
                    if (room > 0) return new Move(i, j, Math.min(take, room));
                }
            }
            if (empty >= 0) return new Move(i, empty, take);
        }
        return null;
    }

    private boolean atChest(AltoClef mod) {
        return pos != null && mod.getPlayer().containerMenu instanceof ChestMenu
            && mod.getItemStorage().getLastBlockPosInteraction().filter(pos::equals).isPresent();
    }

    private Task leave(AltoClef mod) {
        if (atChest(mod)) StorageHelper.closeScreen();
        pos = null;
        open = null;
        return null;
    }

    @Override
    protected void onStop(AltoClef mod, Task interruptTask) {
        if (mod.getPlayer() != null && atChest(mod)) StorageHelper.closeScreen();
    }

    @Override
    public boolean isFinished(AltoClef mod) {
        return done;
    }

    @Override
    protected boolean isEqual(Task other) {
        return this == other;
    }

    @Override
    protected String toDebugString() {
        return "Taking building materials from chests";
    }
}
