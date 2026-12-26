package adris.altoclef.tasks.resources;

import adris.altoclef.AltoClef;
import adris.altoclef.TaskCatalogue;
import adris.altoclef.tasks.construction.CastLava;
import adris.altoclef.tasks.speedrun.gamer.portal.LavaHunt;
import adris.altoclef.util.helpers.GameClock;
import adris.altoclef.tasks.ResourceTask;
import adris.altoclef.tasks.construction.PlaceObsidianBucketTask;
import adris.altoclef.tasks.movement.TimeoutWanderTask;
import adris.altoclef.tasksystem.Task;
import baritone.api.utils.Dimension;
import adris.altoclef.util.ItemTarget;
import adris.altoclef.util.MiningRequirement;
import adris.altoclef.util.helpers.StorageHelper;
import adris.altoclef.util.helpers.WorldHelper;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public class CollectObsidianTask extends ResourceTask {

    private final int _count;
    private BlockPos _lastMold;
    private CollectBucketLiquidTask _fetch;
    private boolean _fetchNearby;
    private int _searchStart;
    private int _searchY;
    private PlaceObsidianBucketTask _placeObsidianTask;

    public CollectObsidianTask(int count) {
        super(Items.OBSIDIAN, count);
        _count = count;
    }

    // A loose block of obsidian has no fixed destination. Pick the mold at the
    // end of the bucket trip and reuse its walls after mining out the middle.
    static BlockPos moldNear(BlockPos feet, BlockPos previous, Predicate<BlockPos> usable) {
        if (previous != null && previous.distSqr(feet) <= 24 * 24 && usable.test(previous)) return previous;
        // Leave working space outside a fresh mold. Starting in its middle can
        // pin the player against the last wall and prevent its placement.
        for (int r : MOLD_RADII) {
            for (int x = -r; x <= r; ++x) {
                for (int z = -r; z <= r; ++z) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != r) continue;
                    for (int y : HEIGHTS) {
                        BlockPos p = feet.offset(x, y, z);
                        if (usable.test(p)) return p;
                    }
                }
            }
        }
        return null;
    }

    private static final int[] MOLD_RADII = {4, 3, 5, 6, 7, 8, 9, 10, 2};
    private static final int[] HEIGHTS = {0, -1, 1, -2, 2};

    static boolean preferCast(boolean water, boolean lava, boolean empty, boolean source) {
        return water && (lava || (empty && source));
    }

    static boolean dryMold(CastLava.Cells cells, BlockPos p) {
        if (cells.at(p) != CastLava.Mat.OPEN || cells.at(p.below()) != CastLava.Mat.SOLID
                || cells.at(p.above()) != CastLava.Mat.OPEN || cells.at(p.above(2)) != CastLava.Mat.OPEN) return false;
        // The west wall becomes the floor of the pouring stand.
        BlockPos stand = CastLava.stand(p);
        if (!CastLava.safeStand(c -> c.equals(stand.below()) ? CastLava.Mat.SOLID : cells.at(c), stand)) return false;
        for (BlockPos c : CastLava.footprint(p, List.of())) {
            CastLava.Mat mat = cells.at(c);
            if (mat != CastLava.Mat.OPEN && mat != CastLava.Mat.SOLID) return false;
        }
        return true;
    }

    private BlockPos findMold(AltoClef mod) {
        CastLava.Cells cells = PlaceObsidianBucketTask.cells(mod);
        return moldNear(mod.getPlayer().blockPosition(), _lastMold, p -> {
            if (!mod.getWorld().isLoaded(p) || mod.getBlockTracker().unreachable(p)
                    || !dryMold(cells, p) || WorldHelper.dropWouldBurn(mod, p)) return false;
            for (BlockPos pos : WorldHelper.scanRegion(mod, p.offset(-1, -1, -1), p.offset(1, 2, 1))) {
                if (!mod.getWorld().isLoaded(pos) || !WorldHelper.canBreak(mod, pos) || !WorldHelper.canPlace(mod, pos)) return false;
            }
            return true;
        });
    }

    @Override
    protected boolean shouldAvoidPickingUp(AltoClef mod) {
        return false;
    }

    @Override
    protected void onResourceStart(AltoClef mod) {
        mod.getBehaviour().push();

        mod.getBehaviour().setRayTracingFluidHandling(ClipContext.Fluid.SOURCE_ONLY);

        mod.getBlockTracker().trackBlock(Blocks.OBSIDIAN);
        mod.getBlockTracker().trackBlock(Blocks.LAVA);
    }

    @Override
    protected adris.altoclef.tasksystem.Task onResourceTick(AltoClef mod) {

        // Get a diamond pickaxe FIRST
        if (!StorageHelper.miningRequirementMet(mod, MiningRequirement.DIAMOND)) {
            setDebugState("Getting diamond pickaxe first");
            return new SatisfyMiningRequirementTask(MiningRequirement.DIAMOND);
        }

        if (_placeObsidianTask != null && mod.getWorld().getBlockState(_placeObsidianTask.getPos()).is(Blocks.OBSIDIAN)) {
            // Finish picking up our water before the tracker sends us mining.
            if (!_placeObsidianTask.isFinished(mod) && !mod.getBlockTracker().unreachable(_placeObsidianTask.getPos())) {
                return _placeObsidianTask;
            }
            mod.getBlockTracker().addBlock(Blocks.OBSIDIAN, _placeObsidianTask.getPos());
            _placeObsidianTask = null;
        }

        // Don't abandon a pour (or its cleanup) when a chunk scan finds more obsidian.
        if (_placeObsidianTask != null) {
            if (!mod.getBlockTracker().unreachable(_placeObsidianTask.getPos())) return _placeObsidianTask;
            _placeObsidianTask = null;
        }

        // A scan can spot obsidian hundreds of blocks underground as we arrive at a pool.
        // Keep distant mining as a fallback when we don't have a local source to cast from.
        boolean water = mod.getItemStorage().hasItem(Items.WATER_BUCKET);
        boolean lava = mod.getItemStorage().hasItem(Items.LAVA_BUCKET);
        boolean empty = mod.getItemStorage().hasItem(Items.BUCKET);
        // Commit to a nearby scoop across the edge of the search radius, but
        // never pull a miner away for a water or iron errand on the way there.
        _fetchNearby = water && empty && !lava && (_fetch == null || !_fetch.noSource())
                && (_fetchNearby || mod.getBlockTracker().anyFound(p -> p.closerToCenterThan(mod.getPlayer().position(), 24)
                        && WorldHelper.isSourceBlock(mod, p, true), Blocks.LAVA));
        boolean localCast = WorldHelper.getCurrentDimension() != Dimension.NETHER
                && preferCast(water, lava, empty, _fetchNearby);
        Predicate<BlockPos> goodObsidian = p -> p.closerToCenterThan(mod.getPlayer().position(), localCast ? 32 : 800)
                && WorldHelper.canBreak(mod, p) && !WorldHelper.dropWouldBurn(mod, p);
        if (mod.getBlockTracker().anyFound(goodObsidian, Blocks.OBSIDIAN) || mod.getEntityTracker().itemDropped(Items.OBSIDIAN)) {

            setDebugState("Mining/Collecting obsidian");
            _fetchNearby = false;
            // lava crust obsidian is 9 seconds of digging to watch the drop burn. leave it be, the bucket cast below scoops that
            // same lava and makes obsidian that lands on something. obsidian with a floor under it still beats a cast
            return new MineAndCollectTask(new ItemTarget(Items.OBSIDIAN, _count), new Block[]{Blocks.OBSIDIAN}, MiningRequirement.DIAMOND)
                    .onlyWhere(goodObsidian);
        }

        if (WorldHelper.getCurrentDimension() == Dimension.NETHER) {
            final double AVERAGE_GOLD_PER_OBSIDIAN = 11.475;
            int gold_buffer = (int) (AVERAGE_GOLD_PER_OBSIDIAN * _count);
            setDebugState("We can't place water, so we're trading for obsidian");
            return new TradeWithPiglinsTask(gold_buffer, Items.OBSIDIAN, _count);
        }

        if (!water) {
            return TaskCatalogue.getItemTask(Items.WATER_BUCKET, 1);
        }
        if (!lava) {
            _searchY = mod.getPlayer().getBlockY();
            if (_fetch == null) {
                _searchStart = WorldHelper.getTicks();
                _fetch = new CollectBucketLiquidTask.CollectLavaBucketTask(1)
                        .leaveAlone(p -> GameClock.since(_searchStart, WorldHelper.getTicks()) < 20 * 60
                                && !LavaHunt.inBand(p.getY(), _searchY));
            }
            return _fetch;
        }
        _fetch = null;
        if (subTask() instanceof TimeoutWanderTask walk && !walk.isFinished(mod)) return walk;
        BlockPos goodPos = findMold(mod);
        if (goodPos != null) {
            _lastMold = goodPos;
            _placeObsidianTask = new PlaceObsidianBucketTask(goodPos);
        } else {
            setDebugState("Walking until we find a spot to place obsidian");
            return new TimeoutWanderTask(5);
        }
        setDebugState("Placing Obsidian");
        return _placeObsidianTask;
    }

    @Override
    protected void onResourceStop(AltoClef mod, adris.altoclef.tasksystem.Task interruptTask) {
        mod.getBlockTracker().stopTracking(Blocks.LAVA);
        mod.getBlockTracker().stopTracking(Blocks.OBSIDIAN);
        mod.getBehaviour().pop();
    }

    @Override
    protected boolean isEqualResource(ResourceTask other) {
        if (other instanceof CollectObsidianTask task) {
            return task._count == _count;
        }
        return false;
    }

    @Override
    protected String toDebugStringName() {
        return "Collect " + _count + " blocks of obsidian";
    }
}
