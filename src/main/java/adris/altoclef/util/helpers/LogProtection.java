package adris.altoclef.util.helpers;

import adris.altoclef.trackers.Bans;
import baritone.api.utils.Dimension;
import net.minecraft.core.BlockPos;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

// the backup for servers that refuse breaks: a typical protection line in chat, or a log we swung at and that never
// went away, means the whole spot is off limits for the session. pure decision logic, caller supplies clock and logs
public final class LogProtection {
    // how far around the refused log the tracked logs are blacklisted too
    public static final int BLACKLIST_RADIUS = 16;
    // a log that stays after this many ticks of swinging is not mining slowly, it is refused
    public static final long BREAK_TIMEOUT_TICKS = 240;
    // a protection line counts when it arrives this soon after the swing (and is read this soon after arriving)
    public static final long CHAT_WINDOW_TICKS = 60;
    // a broken log popping back as a log this soon afterwards was reverted by the server
    public static final long REVERT_WINDOW_TICKS = 40;

    private static final String[] MESSAGES = {
            "don't have permission",
            "do not have permission",
            "cannot break",
            "can't break",
            "not allowed",
            "protected",
            "claimed"
    };

    private LogProtection() {
    }

    public static boolean protectedMessage(String message) {
        if (message == null || message.isEmpty()) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        for (String phrase : MESSAGES) {
            if (lower.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    // true when the break has been running on the same log for long enough that it is not going to land
    public static boolean breakStuck(long startedAt, long now) {
        return startedAt != LogProtectionWatch.NEVER && now >= startedAt && now - startedAt >= BREAK_TIMEOUT_TICKS;
    }

    // a line is right after the attempt when it arrived at or after the swing and within the window either way
    public static boolean messageRightAfterBreak(long attemptAt, long messageAt, long now) {
        if (attemptAt == LogProtectionWatch.NEVER || messageAt == LogProtectionWatch.NEVER) {
            return false;
        }
        return messageAt >= attemptAt && messageAt - attemptAt <= CHAT_WINDOW_TICKS
                && now >= messageAt && now - messageAt <= CHAT_WINDOW_TICKS;
    }

    public static boolean shouldBlacklist(boolean protectedMessage, boolean breakStuck) {
        return protectedMessage || breakStuck;
    }

    // the refused log itself and whatever logs the tracker already knows about inside the radius
    public static Set<Bans.Key> areaKeys(Dimension dim, int x, int y, int z, Iterable<BlockPos> knownLogs, int radius) {
        Set<Bans.Key> out = new LinkedHashSet<>();
        out.add(Bans.Key.block(dim, x, y, z));
        long r2 = (long) radius * radius;
        for (BlockPos pos : knownLogs) {
            long dx = pos.getX() - x;
            long dy = pos.getY() - y;
            long dz = pos.getZ() - z;
            if (dx * dx + dy * dy + dz * dz <= r2) {
                out.add(Bans.Key.block(dim, pos.getX(), pos.getY(), pos.getZ()));
            }
        }
        return out;
    }
}
