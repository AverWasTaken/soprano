package adris.altoclef.util.helpers;

// marks the little window while the local player's BlockItem.place runs, so the level change hook can tell our own
// placements (including both halves of a bed or door) from blocks other players put down nearby
public final class OwnPlacementGate {
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    private OwnPlacementGate() {
    }

    public static void begin() {
        DEPTH.set(DEPTH.get() + 1);
    }

    public static void end() {
        int depth = DEPTH.get() - 1;
        if (depth <= 0) {
            DEPTH.remove();
        } else {
            DEPTH.set(depth);
        }
    }

    public static boolean active() {
        return DEPTH.get() > 0;
    }

    // a tick boundary clears a leaked gate if a modded place call threw straight out of BlockItem.place
    public static void reset() {
        DEPTH.remove();
    }
}
