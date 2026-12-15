package adris.altoclef.util.helpers;

import baritone.api.utils.Dimension;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

// build-type blocks our own client put down, remembered for the whole world session and separated by dimension.
// PlacedByUs only keeps the last 64 placements for a minute, which is enough for cobble scaffolding but forgets the
// crafting table or furnace we left behind after a short trip. base-log filtering asks this so our own camp is never
// mistaken for somebody else's base. pure: positions are plain ints, the caller supplies the dimension.
public final class OurBuildBlocks {
    // a run places a handful of stations and torches; the oldest only goes if something goes badly wrong
    public static final int CAP_PER_DIMENSION = 4096;

    public static final OurBuildBlocks GLOBAL = new OurBuildBlocks();

    private final Map<Dimension, LinkedHashMap<Long, Boolean>> ours = new HashMap<>();

    static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    public synchronized void record(Dimension dim, int x, int y, int z) {
        LinkedHashMap<Long, Boolean> at = ours.computeIfAbsent(dim, d -> new LinkedHashMap<>());
        long k = key(x, y, z);
        at.remove(k);
        at.put(k, Boolean.TRUE);
        Iterator<Long> it = at.keySet().iterator();
        while (at.size() > CAP_PER_DIMENSION && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    public synchronized boolean ours(Dimension dim, int x, int y, int z) {
        LinkedHashMap<Long, Boolean> at = ours.get(dim);
        return at != null && at.containsKey(key(x, y, z));
    }

    public synchronized int size(Dimension dim) {
        LinkedHashMap<Long, Boolean> at = ours.get(dim);
        return at == null ? 0 : at.size();
    }

    public synchronized void clear() {
        ours.clear();
    }
}
