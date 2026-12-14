package adris.altoclef.util.helpers;

import baritone.api.utils.Dimension;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Iterator;
import java.util.LinkedHashMap;

// world half of BaseLogRules with a small per position cache. candidate logs are asked about every tick while a pick
// is made, but the box around one is a few hundred block reads, so an answer is kept for a couple of seconds. each entry
// expires on its own clock so the slow answers do not all land on the same tick. only fully loaded answers are cached;
// an unloaded chunk stays unknown until it loads
public final class BaseLogScan {
    public static final int CACHE_TICKS = 40;
    // a long session can see many scanned candidates; the oldest entry goes if the cache floods
    public static final int CACHE_CAP = 2048;

    // the caller's world reads; separate from Level so Baritone's threaded scan can use its own block view
    public interface States {
        BlockState at(int x, int y, int z);

        boolean loaded(int x, int z);
    }

    private record Cached(boolean allowed, long expiresAt) {
    }

    private final LinkedHashMap<BlockPos, Cached> cache = new LinkedHashMap<>();
    private long lastNow = Long.MIN_VALUE;
    private int cacheRadius = -1;
    private Dimension cacheDim;

    public synchronized boolean allowed(boolean ignoreBasesWhenMining, Level level, Dimension dim, long now, BlockPos log, int radius) {
        if (!ignoreBasesWhenMining) {
            return true;
        }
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
        return allowed(states, dim, now, log.getX(), log.getY(), log.getZ(), radius);
    }

    public synchronized boolean allowed(boolean ignoreBasesWhenMining, States states, Dimension dim, long now,
                                       int x, int y, int z, int radius) {
        if (!ignoreBasesWhenMining) {
            return true;
        }
        return allowed(states, dim, now, x, y, z, radius);
    }

    private synchronized boolean allowed(States states, Dimension dim, long now, int x, int y, int z, int radius) {
        int r = BaseLogRules.clampRadius(radius);
        if (dim != cacheDim || r != cacheRadius || now < lastNow) {
            cache.clear();
            cacheDim = dim;
            cacheRadius = r;
        }
        lastNow = now;
        BlockPos key = new BlockPos(x, y, z);
        Cached hit = cache.get(key);
        if (hit != null) {
            if (now < hit.expiresAt) {
                return hit.allowed;
            }
            cache.remove(key);
        }
        int scan = Math.max(r, BaseLogRules.LEAF_RADIUS);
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
        boolean ok = BaseLogRules.allowed(view, x, y, z, r, dim == Dimension.NETHER);
        cache.put(key, new Cached(ok, now + CACHE_TICKS));
        if (cache.size() > CACHE_CAP) {
            Iterator<BlockPos> it = cache.keySet().iterator();
            while (cache.size() > CACHE_CAP && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        return ok;
    }

    // the scan box is at most a couple of chunks wide at the clamped radius; sampling the four corners covers them
    private static boolean loadedBox(States states, int x, int z, int radius) {
        if (radius <= 0) {
            return states.loaded(x, z);
        }
        return states.loaded(x - radius, z - radius) && states.loaded(x + radius, z - radius)
                && states.loaded(x - radius, z + radius) && states.loaded(x + radius, z + radius);
    }
}
