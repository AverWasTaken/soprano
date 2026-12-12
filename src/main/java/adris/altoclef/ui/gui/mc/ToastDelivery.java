package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.hud.ToastView;

import java.util.EnumMap;

// Client-thread state for one connection. A frame only counts after the renderer finished it.
// A question can be covered by another question and then return without chiming a second time.
final class ToastDelivery {
    private static final long SUCCESS_NS = 3_000_000_000L;
    private static final long FAILURE_NS = 8_000_000_000L;
    private static final long MISSING_FRAME_NS = 2_000_000_000L;

    private final EnumMap<ToastView.Source, ToastView.Key> sounded = new EnumMap<>(ToastView.Source.class);
    private final EnumMap<ToastView.Source, ToastView.Key> posted = new EnumMap<>(ToastView.Source.class);
    final Object connection;
    private ToastView.Key displayed;
    private ToastView.Key waiting;
    private long waitingSince;
    private ToastView.Key result;
    private long visibleNs;
    private long lastFrame;

    ToastDelivery(Object connection) {
        this.connection = connection;
    }

    // The build stops for its answer. A trip question can also block the path. Food offers
    // can wait for either, but always come before progress or a task result.
    static ToastView choose(long nether, String items, ToastView trip, long rotten, long food, TaskActivity.Notice notice) {
        if (nether != 0) return ToastView.nether(nether, items);
        if (trip != null && trip.asking()) return trip;
        if (rotten != 0) return ToastView.rotten(rotten);
        if (food != 0) return ToastView.food(food);
        if (trip != null) return trip;
        if (notice == null) return null;
        return ToastView.result(notice.id(), notice.success(), notice.title(), notice.detail(), notice.retryable());
    }

    boolean ready(Object currentConnection, ToastView view) {
        return connection != null && connection == currentConnection && view != null && view.key().equals(displayed);
    }

    void hide() {
        displayed = null;
        waiting = null;
    }

    boolean firstQuestion(ToastView view) {
        return view.asking() && !view.key().equals(sounded.put(view.key().source(), view.key()));
    }

    // Return true when the result has spent its full lifetime on screen. A hidden HUD,
    // a question taking its place or a render stall doesn't eat the player's time to click.
    boolean displayed(ToastView view, long now) {
        ToastView.Key key = view.key();
        if (key.source() == ToastView.Source.TASK) {
            if (!key.equals(result)) {
                result = key;
                visibleNs = 0;
            } else if (key.equals(displayed)) {
                visibleNs += Math.min(now - lastFrame, 250_000_000L);
            }
        }
        displayed = key;
        lastFrame = now;
        waiting = null;
        return key.source() == ToastView.Source.TASK
                && visibleNs >= (view.kind() == ToastView.Kind.FAILURE ? FAILURE_NS : SUCCESS_NS);
    }

    // The HUD hook may never be called (F1, a failed renderer, another mod). The client
    // tick can still deliver one clickable chat line. Give a cold atlas time to build first.
    boolean fallback(ToastView view, boolean unavailable, long now) {
        if (view == null || (!view.asking() && view.key().source() != ToastView.Source.TASK)) {
            waiting = null;
            return false;
        }
        ToastView.Key key = view.key();
        if (!key.equals(waiting)) {
            waiting = key;
            waitingSince = now;
        }
        if (!unavailable && now - waitingSince < MISSING_FRAME_NS) return false;
        displayed = null;
        return !key.equals(posted.put(key.source(), key));
    }
}
