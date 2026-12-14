package adris.altoclef.util.helpers;

// remembers the last protection-looking chat line so the mining task can match it to a swing it just made. the clock
// is the caller's game time, like the other helpers here
public final class LogProtectionWatch {
    public static final long NEVER = Long.MIN_VALUE;

    private long messageAt = NEVER;

    public synchronized void noteMessage(String message, long now) {
        if (LogProtection.protectedMessage(message)) {
            messageAt = now;
        }
    }

    public synchronized long messageAt() {
        return messageAt;
    }

    public synchronized void clear() {
        messageAt = NEVER;
    }
}
