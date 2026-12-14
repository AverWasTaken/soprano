package adris.altoclef.tasks.resources;

import adris.altoclef.AltoClef;
import adris.altoclef.Debug;
import adris.altoclef.tasks.CraftInInventoryTask;
import adris.altoclef.tasks.ResourceTask;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.util.*;
import baritone.api.utils.Dimension;
import adris.altoclef.util.helpers.ItemHelper;
import adris.altoclef.util.helpers.LocalBlockSearch;
import adris.altoclef.util.helpers.PlankRules;
import adris.altoclef.util.helpers.StorageHelper;
import baritone.Baritone;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

public class CollectPlanksTask extends ResourceTask {

    private final Item[] _planks;
    private final Item[] _logs;
    private final int _targetCount;
    private boolean _logsInNether;
    // we already fell through to mining logs for this target (see craftHeldLogsNow)
    private boolean _chopping;

    // the top of each column the first time we asked about it, see PlankRules.safePlank. static because a task restart
    // must not forget it: the roof plank we dug out last time would make the floor under it look like the surface
    private static final Long2IntOpenHashMap SURFACE_SEEN = new Long2IntOpenHashMap();
    // planks we already looked around for a door or a bed, see PlankRules.buildMarker. a box of 1331 blocks is fine once
    // per plank, not once per plank per tick
    private static final Long2BooleanOpenHashMap BUILD_SEEN = new Long2BooleanOpenHashMap();
    private static Level _surfaceLevel;
    // no tree anywhere near, so planks go on the mine list too (PlankRules.plankMode). sticky so the miner doesn't get
    // swapped every time we walk along the edge of the log range
    private boolean _plankMode;
    // plankNear's last look, see there
    private long _plankLookTick = Long.MIN_VALUE / 2;
    private boolean _plankSeen;
    // logs stay tracked for the whole job, not just while a miner runs. the miner swap in and out of planks mode drops
    // its tracking for a tick, the tracker forgets it ever looked, and "not scanned" flips us right back
    private Block[] _logBlocks;

    public CollectPlanksTask(Item[] planks, Item[] logs, int count, boolean logsInNether) {
        super(new ItemTarget(planks, count));
        _planks = planks;
        _logs = logs;
        _targetCount = count;
        _logsInNether = logsInNether;
    }

    public CollectPlanksTask(int count) {
        this(ItemHelper.PLANKS, ItemHelper.LOG, count, false);
    }

    public CollectPlanksTask(Item plank, Item log, int count) {
        this(new Item[]{plank}, new Item[]{log}, count, false);
    }

    public CollectPlanksTask(Item plank, int count) {
        this(plank, ItemHelper.planksToLog(plank), count);
    }

    private static CraftingRecipe generatePlankRecipe(Item[] logs) {
        return CraftingRecipe.newShapedRecipe(
                "planks",
                new Item[][]{
                        logs, null,
                        null, null
                },
                4
        );
    }

    @Override
    protected boolean shouldAvoidPickingUp(AltoClef mod) {
        return false;
    }

    // logs in the bag turn into planks before any tree is touched, even when they do not reach the target on their own (it
    // used to be all or nothing: 3 logs for 16 planks meant walking off to chop with 12 planks sitting in the bag). once we
    // have gone chopping, the logs that come in are only crafted when they finish the job, one inventory open per log is
    // slow and nobody wants that
    static boolean craftHeldLogsNow(int heldLogs, int potentialPlanks, int target, boolean chopping) {
        return heldLogs > 0 && (potentialPlanks >= target || !chopping);
    }

    @Override
    protected boolean craftableFromHeld(AltoClef mod) {
        return StorageHelper.craftUsableCount(mod, _logs) > 0;
    }

    @Override
    protected void onResourceStart(AltoClef mod) {
        _chopping = false;
        _plankMode = false;
        _logBlocks = MineAndCollectTask.itemTargetToBlockList(new ItemTarget[]{new ItemTarget(_logs)});
        mod.getBlockTracker().trackBlock(_logBlocks);
    }

    @Override
    protected Task onResourceTick(AltoClef mod) {

        // Craft when we can
        // counted the way the craft counts (craftUsableCount). logs in a furnace slot used to count as held, so we never
        // went chopping and the craft below said out of materials forever
        int totalInventoryPlankCount = StorageHelper.craftUsableCount(mod, _planks);
        int heldLogs = StorageHelper.craftUsableCount(mod, _logs);
        int potentialPlanks = totalInventoryPlankCount + heldLogs * 4;
        if (craftHeldLogsNow(heldLogs, potentialPlanks, _targetCount, _chopping)) {
            for (Item logCheck : _logs) {
                int count = StorageHelper.craftUsableCount(mod, logCheck);
                if (count > 0) {
                    Item plankCheck = ItemHelper.logToPlanks(logCheck);
                    if (plankCheck == null) {
                        Debug.logError("Invalid/Un-convertable log: " + logCheck + " (failed to find corresponding plank)");
                    }
                    int plankCount = StorageHelper.craftUsableCount(mod, plankCheck);
                    int otherPlankCount = totalInventoryPlankCount - plankCount;
                    int targetTotalPlanks = Math.min(count * 4 + plankCount, _targetCount - otherPlankCount);
                    setDebugState("We have " + logCheck + ", crafting " + targetTotalPlanks + " planks.");
                    return new CraftInInventoryTask(new RecipeTarget(plankCheck, targetTotalPlanks, generatePlankRecipe(_logs)));
                }
            }
        }

        // nothing left to craft from, the rest of the target is trees
        _chopping = true;
        // Collect planks and logs
        boolean wasPlankMode = _plankMode;
        _plankMode = PlankRules.plankMode(Baritone.settings().altoMinePlanksWithoutTrees.value, mod.getBehaviour().exclusivelyMineLogs(),
                _logsInNether, mod.getBlockTracker().hasBeenScanned(_logBlocks), nearestLog(mod), _plankMode);
        if (_plankMode != wasPlankMode) {
            Debug.logMessage(_plankMode ? "planks: no tree within " + (int) PlankRules.LOG_NEAR + " blocks, surface planks count too"
                    : "planks: there's a tree again, back to logs");
        }
        Block[] plankBlocks = MineAndCollectTask.itemTargetToBlockList(new ItemTarget[]{new ItemTarget(_planks)});
        MineAndCollectTask mineTask;
        if (_plankMode && plankNear(mod, plankBlocks)) {
            // planks only, and found by looking round our feet ourselves. the tracker keeps the 25 nearest of a type, a hut
            // next door fills all 25, and the pile behind it never makes the list. with logs on the list too a buried log
            // 180 blocks off won over the planks we could see
            setDebugState("No trees near, planks on the surface count too");
            mineTask = new MineAndCollectTask(new ItemTarget[]{new ItemTarget(_planks)}, MiningRequirement.HAND)
                    .onlyWhere(pos -> !isOneOf(knownBlock(mod, pos), plankBlocks) || plankOk(mod, pos))
                    .localSearch(PlankRules.PLANK_SEARCH);
        } else {
            // the plain logs miner from before, the tree logic only runs for an all logs list
            mineTask = new MineAndCollectTask(new ItemTarget[]{new ItemTarget(_logs)}, MiningRequirement.HAND);
        }
        // Kinda jank
        if (_logsInNether) {
            mineTask.forceDimension(Dimension.NETHER);
        }
        return mineTask;
    }

    private static Block knownBlock(AltoClef mod, BlockPos pos) {
        if (mod.getChunkTracker().isChunkLoaded(pos)) {
            return mod.getWorld().getBlockState(pos).getBlock();
        }
        return mod.getBlockTracker().knownBlockAt(pos);
    }

    private static boolean isOneOf(Block block, Block[] blocks) {
        if (block == null) {
            return false;
        }
        for (Block b : blocks) {
            if (b == block) {
                return true;
            }
        }
        return false;
    }

    // a plank we'd take, within PLANK_SEARCH of the feet. a cube of block reads, so once a second and not every tick
    private boolean plankNear(AltoClef mod, Block[] plankBlocks) {
        long tick = mod.getWorld().getGameTime();
        if (tick - _plankLookTick >= 20 || tick < _plankLookTick) {
            _plankLookTick = tick;
            _plankSeen = LocalBlockSearch.nearest(mod.getPlayer().blockPosition(), PlankRules.PLANK_SEARCH,
                    pos -> isOneOf(mod.getWorld().getBlockState(pos).getBlock(), plankBlocks) && plankOk(mod, pos)).isPresent();
        }
        return _plankSeen;
    }

    private boolean plankOk(AltoClef mod, BlockPos pos) {
        // out past render distance we can't see what is under it, and that is the one thing we need to know
        if (!mod.getChunkTracker().isChunkLoaded(pos)) {
            return false;
        }
        BlockState below = mod.getWorld().getBlockState(pos.below());
        boolean solidBelow = !below.isAir() && below.getFluidState().isEmpty() && below.isCollisionShapeFullBlock(mod.getWorld(), pos.below());
        return PlankRules.safePlank(pos.getY(), surfaceTop(mod, pos), solidBelow) && !nearBuild(mod, pos);
    }

    private static boolean nearBuild(AltoClef mod, BlockPos pos) {
        Level level = mod.getWorld();
        forgetOtherLevels(level);
        long key = pos.asLong();
        if (BUILD_SEEN.containsKey(key)) {
            return BUILD_SEEN.get(key);
        }
        int r = PlankRules.BUILD_RADIUS;
        // a corner chunk we can't see reads as air, and air says "nobody lives here". so: unsafe for now, and not
        // remembered, the next look once it loads decides
        if (!mod.getChunkTracker().isChunkLoaded(pos.offset(-r, 0, -r)) || !mod.getChunkTracker().isChunkLoaded(pos.offset(r, 0, r))
                || !mod.getChunkTracker().isChunkLoaded(pos.offset(-r, 0, r)) || !mod.getChunkTracker().isChunkLoaded(pos.offset(r, 0, -r))) {
            return true;
        }
        boolean found = false;
        for (BlockPos p : BlockPos.betweenClosed(pos.offset(-r, -r, -r), pos.offset(r, r, r))) {
            Block block = level.getBlockState(p).getBlock();
            if (PlankRules.buildMarker(block)) {
                Debug.logInternal("planks: leaving " + pos.toShortString() + " alone, " + block + " at " + p.toShortString() + " says somebody lives there");
                found = true;
                break;
            }
        }
        BUILD_SEEN.put(key, found);
        return found;
    }

    private static void forgetOtherLevels(Level level) {
        if (level != _surfaceLevel) {
            // a new world (or dimension, a new ClientLevel either way): the old columns mean nothing here
            SURFACE_SEEN.clear();
            BUILD_SEEN.clear();
            _surfaceLevel = level;
        }
    }

    // getNearestTracking already skips the ones we gave up on as unreachable, so a log across a ravine doesn't count
    private double nearestLog(AltoClef mod) {
        return mod.getBlockTracker().getNearestTracking(mod.getPlayer().position(), _logBlocks)
                .map(p -> Math.sqrt(p.distToCenterSqr(mod.getPlayer().position())))
                .orElse(Double.MAX_VALUE);
    }

    private static int surfaceTop(AltoClef mod, BlockPos pos) {
        Level level = mod.getWorld();
        forgetOtherLevels(level);
        long column = BlockPos.asLong(pos.getX(), 0, pos.getZ());
        if (!SURFACE_SEEN.containsKey(column)) {
            // the heightmap is the first free block above the top, so the top solid block is one under it
            SURFACE_SEEN.put(column, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()) - 1);
        }
        return SURFACE_SEEN.get(column);
    }

    @Override
    protected void onResourceStop(AltoClef mod, Task interruptTask) {
        if (_logBlocks != null) {
            mod.getBlockTracker().stopTracking(_logBlocks);
            _logBlocks = null;
        }
    }

    @Override
    protected boolean isEqualResource(ResourceTask other) {
        return other instanceof CollectPlanksTask;
    }

    @Override
    protected String toDebugStringName() {
        return "Crafting " + _targetCount + " planks " + Arrays.toString(_planks);
    }

    public CollectPlanksTask logsInNether() {
        _logsInNether = true;
        return this;
    }
}
