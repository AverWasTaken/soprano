package adris.altoclef.util.helpers;

import baritone.api.utils.Dimension;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

// world half of BaseLogRules with a small per position cache. candidate logs are asked about every tick while a pick
// is made, but the box around one is a few hundred block reads, so an answer is kept for a couple of seconds. only
// fully loaded answers are cached; an unloaded chunk stays unknown until it loads
public final class BaseLogScan {
    public static final int CACHE_TICKS = 40;

    // the caller's world reads; separate from Level so Baritone's threaded scan can use its own block view
    public interface States {
        BlockState at(int x, int y, int z);

        boolean loaded(int x, int z);
    }

    private final Map<BlockPos, Boolean> cache = new HashMap<>();
    private long cacheAt = Long.MIN_VALUE;
    private int cacheRadius = -1;
    private Dimension cacheDim;

    public synchronized boolean allowed(Level level, Dimension dim, long now, BlockPos log, int radius) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        States states = new States() {
            @Override
            public BlockState at(int x, int y, int z) {
                return level.getBlockState(at.set(x, y, z));
            }

            @Override
            public boolean loaded(int x, int z) {
                return level.isLoaded(at.set(x, 0, z));
            }
        };
        return allowed(true, states, dim, now, log.getX(), log.getY(), log.getZ(), radius);
    }

    public synchronized boolean allowed(boolean enabled, States states, Dimension dim, long now,
                                       int x, int y, int z, int radius) {
        if (!enabled) {
            return true;
        }
        if (now < cacheAt || now - cacheAt >= CACHE_TICKS || radius != cacheRadius || dim != cacheDim) {
            cache.clear();
            cacheAt = now;
            cacheRadius = radius;
            cacheDim = dim;
        }
        BlockPos key = new BlockPos(x, y, z);
        Boolean hit = cache.get(key);
        if (hit != null) {
            return hit;
        }
        int scan = Math.max(radius, BaseLogRules.LEAF_RADIUS);
        if (!loadedBox(states, x, z, scan)) {
            return true;
        }
        BaseLogRules.View view = new BaseLogRules.View() {
            @Override
            public BlockState stateAt(int bx, int by, int bz) {
                return states.at(bx, by, bz);
            }

            @Override
            public boolean placedByUs(int bx, int by, int bz) {
                return OurBuildBlocks.GLOBAL.ours(dim, bx, by, bz)
                        || PlacedByUs.GLOBAL.recent(bx, by, bz, now);
            }
        };
        boolean ok = BaseLogRules.allowed(true, view, x, y, z, radius);
        cache.put(key, ok);
        return ok;
    }

    // the scan box is at most a couple of chunks wide at the default radius; sampling the four corners covers them
    private static boolean loadedBox(States states, int x, int z, int radius) {
        if (radius <= 0) {
            return states.loaded(x, z);
        }
        return states.loaded(x - radius, z - radius) && states.loaded(x + radius, z - radius)
                && states.loaded(x - radius, z + radius) && states.loaded(x + radius, z + radius);
    }

    public synchronized void clear() {
        cache.clear();
        cacheAt = Long.MIN_VALUE;
    }
}
