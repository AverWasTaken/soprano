package adris.altoclef.util.helpers;

import net.minecraft.core.BlockPos;

// marks the little window while the local player's BlockItem.place runs, so the level change hook can tell our own
// placements (including both halves of a bed or door) from blocks other players put down nearby
public final class OwnPlacementGate {
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<BlockPos> TARGET = new ThreadLocal<>();

    private OwnPlacementGate() {
    }

    public static void begin(BlockPos target) {
        DEPTH.set(DEPTH.get() + 1);
        TARGET.set(target.immutable());
    }

    public static void end() {
        int depth = DEPTH.get() - 1;
        if (depth <= 0) {
            DEPTH.remove();
            TARGET.remove();
        } else {
            DEPTH.set(depth);
        }
    }

    public static boolean active() {
        return DEPTH.get() > 0;
    }

    // the cell our item was aimed at (a slab turning into a double slab changes old and new block at this same cell)
    public static boolean isTarget(int x, int y, int z) {
        BlockPos target = TARGET.get();
        return target != null && target.getX() == x && target.getY() == y && target.getZ() == z;
    }

    // a tick boundary clears a leaked gate if a modded place call threw straight out of BlockItem.place
    public static void reset() {
        DEPTH.remove();
        TARGET.remove();
    }
}
