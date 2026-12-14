package adris.altoclef.util.helpers;

import java.util.Locale;

// the backup for servers that refuse breaks: a typical protection line in chat, or a log we kept swinging at with no
// progress, means the whole spot is off limits for the session. pure decision logic, caller supplies clock
public final class LogProtection {
    // how far around the refused log the whole area is blacklisted too
    public static final int BLACKLIST_RADIUS = 16;
    // no break progress at all for this many consecutive swing ticks means the server is refusing it
    public static final int NO_PROGRESS_TICKS = 120;
    // even a legitimate very slow break (underwater, off the ground, wrong tool) is under this long; a moving progress
    // that never finishes gets a generous cap rather than the old 12 s one
    public static final int MAX_BREAK_TICKS = 3000;
    // a protection line counts when it arrives this soon after the swing (and is read this soon after arriving)
    public static final long CHAT_WINDOW_TICKS = 60;
    // a broken log popping back as a log this soon afterwards was reverted by the server
    public static final long REVERT_WINDOW_TICKS = 40;

    // specific refusal phrases protection plugins use. single common words ("protected", "claimed", "not allowed")
    // appear in ordinary player chat too often and must not ban a grove.
    private static final String[] MESSAGES = {
            "don't have permission",
            "do not have permission",
            "no permission to",
            "lack permission",
            "permission to build",
            "permission to break",
            "cannot break",
            "can't break",
            "cannot destroy",
            "cannot be broken",
            "not allowed to break",
            "not allowed to build",
            "not allowed to destroy",
            "not allowed to modify",
            "not allowed to edit",
            "block is protected",
            "area is protected",
            "land is protected",
            "plot is protected",
            "chunk is protected",
            "region is protected",
            "has been protected",
            "land is claimed",
            "area is claimed",
            "plot is claimed",
            "chunk is claimed",
            "region is claimed",
            "has been claimed",
            "you do not own",
            "you don't own"
    };

    private LogProtection() {
    }

    public static boolean protectedMessage(String message) {
        if (message == null || message.isEmpty()) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT)
                .replace('\u2019', '\'')
                .replaceAll("\\s+", " ")
                .trim();
        for (String phrase : MESSAGES) {
            if (lower.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    // a line is right after the attempt when it arrived at or after the swing and within the window either way
    public static boolean messageRightAfterBreak(long attemptAt, long messageAt, long now) {
        if (attemptAt == LogProtectionWatch.NEVER || messageAt == LogProtectionWatch.NEVER) {
            return false;
        }
        return messageAt >= attemptAt && messageAt - attemptAt <= CHAT_WINDOW_TICKS
                && now >= messageAt && now - messageAt <= CHAT_WINDOW_TICKS;
    }

    // a refusal line only counts when the log did not actually break; a stray line right after a successful swing is chat
    public static boolean refusedAfterSwing(boolean logStillThere, long attemptAt, long messageAt, long now) {
        return logStillThere && messageRightAfterBreak(attemptAt, messageAt, now);
    }
}
