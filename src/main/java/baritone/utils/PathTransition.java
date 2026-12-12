package baritone.utils;

import baritone.pathing.path.PathExecutor;
import net.minecraft.world.level.Level;

import java.lang.ref.WeakReference;

// Render-thread only. Neither an abandoned executor nor a disconnected world should be kept alive by a fade.
final class PathTransition {
    private static final long DURATION = 220_000_000L;
    private final WeakReference<Level> world;
    private WeakReference<PathExecutor> current = new WeakReference<>(null);
    private WeakReference<PathExecutor> previous = new WeakReference<>(null);
    private int currentStart;
    private int previousStart;
    private long changed;
    private boolean waiting;

    PathTransition(Level world) {
        this.world = new WeakReference<>(world);
    }

    boolean in(Level level) {
        return world.get() == level;
    }

    float update(PathExecutor active, int renderBegin, long now) {
        if (current.get() != active) {
            if (current.get() != null) {
                previous = current;
                // Cancellation moves the executor's position beyond its last node.
                previousStart = currentStart;
                changed = now;
            } else if (waiting && previous.get() == null) {
                // The search outlasted the outgoing path. Still ease in the replacement.
                changed = now;
            }
            current = new WeakReference<>(active);
        }
        currentStart = renderBegin;
        waiting = active == null;
        float t = changed == 0 ? 1 : Math.min(1, (now - changed) / (float) DURATION);
        if (t == 1) {
            previous.clear();
            changed = 0;
        }
        return t * t * (3 - 2 * t);
    }

    PathExecutor outgoing() {
        return previous.get();
    }

    int outgoingStart() {
        return previousStart;
    }
}
