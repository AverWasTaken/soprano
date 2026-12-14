package adris.altoclef.util.helpers;

import adris.altoclef.trackers.BanPolicy;
import adris.altoclef.trackers.Bans;
import baritone.api.utils.Dimension;
import net.minecraft.core.BlockPos;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LogProtectionTest {
    private final List<String> lines = new ArrayList<>();
    private final Bans bans = new Bans(lines::add);

    @Test
    public void protectionMessagesAreRecognisedRegardlessOfCase() {
        assertTrue(LogProtection.protectedMessage("You don't have permission to break this block"));
        assertTrue(LogProtection.protectedMessage("YOU CANNOT BREAK THAT"));
        assertTrue(LogProtection.protectedMessage("You are not allowed to do that"));
        assertTrue(LogProtection.protectedMessage("This area is PROTECTED"));
        assertTrue(LogProtection.protectedMessage("This land is claimed"));
        assertFalse(LogProtection.protectedMessage("You found 3 diamonds"));
        assertFalse(LogProtection.protectedMessage(""));
    }

    @Test
    public void aBreakThatNeverLandsTimesOut() {
        assertFalse(LogProtection.breakStuck(LogProtectionWatch.NEVER, 1000));
        assertFalse(LogProtection.breakStuck(100, 100));
        assertFalse(LogProtection.breakStuck(100, 100 + LogProtection.BREAK_TIMEOUT_TICKS - 1));
        assertTrue(LogProtection.breakStuck(100, 100 + LogProtection.BREAK_TIMEOUT_TICKS));
        // a clock that went backwards is not a timeout
        assertFalse(LogProtection.breakStuck(500, 100));
    }

    @Test
    public void aProtectionLineOnlyCountsRightAfterASwing() {
        assertTrue(LogProtection.messageRightAfterBreak(100, 100, 105));
        assertTrue(LogProtection.messageRightAfterBreak(100, 110, 110));
        assertFalse("before the swing", LogProtection.messageRightAfterBreak(100, 99, 110));
        assertFalse("too late after the swing", LogProtection.messageRightAfterBreak(100,
                100 + LogProtection.CHAT_WINDOW_TICKS + 1, 100 + LogProtection.CHAT_WINDOW_TICKS + 1));
        assertFalse("stale line", LogProtection.messageRightAfterBreak(100, 120, 120 + LogProtection.CHAT_WINDOW_TICKS + 1));
        assertFalse(LogProtection.messageRightAfterBreak(LogProtectionWatch.NEVER, 100, 100));
    }

    @Test
    public void theWatchKeepsOnlyProtectionLines() {
        LogProtectionWatch watch = new LogProtectionWatch();
        watch.noteMessage("You found diamonds!", 50);
        assertFalse(watch.recent(50, LogProtection.CHAT_WINDOW_TICKS));
        watch.noteMessage("You don't have permission to break that", 100);
        assertEquals(100, watch.messageAt());
        assertTrue(watch.recent(110, LogProtection.CHAT_WINDOW_TICKS));
        assertTrue(watch.recentSince(90, 110, LogProtection.CHAT_WINDOW_TICKS));
        assertFalse(watch.recentSince(101, 110, LogProtection.CHAT_WINDOW_TICKS));
        assertFalse(watch.recent(200, LogProtection.CHAT_WINDOW_TICKS));
        watch.clear();
        assertFalse(watch.recent(100, LogProtection.CHAT_WINDOW_TICKS));
    }

    @Test
    public void aMessageOrARevertedBreakTriggersTheBlacklist() {
        assertTrue(LogProtection.shouldBlacklist(true, false));
        assertTrue(LogProtection.shouldBlacklist(false, true));
        assertFalse(LogProtection.shouldBlacklist(false, false));

        bans.tick(0);
        Dimension dim = Dimension.OVERWORLD;
        BlockPos target = new BlockPos(100, 64, 100);
        List<BlockPos> known = List.of(target, new BlockPos(110, 64, 100), new BlockPos(120, 64, 100));
        int added = BanPolicy.protectedLogs(bans, dim, target.getX(), target.getY(), target.getZ(), known);
        // the target and the log 10 away; the log 20 away is another tree
        assertEquals(2, added);
        assertTrue(bans.blockBanned(dim, 100, 64, 100));
        assertTrue(bans.blockBanned(dim, 110, 64, 100));
        assertFalse(bans.blockBanned(dim, 120, 64, 100));
        assertFalse("another dimension has its own positions", bans.blockBanned(Dimension.NETHER, 100, 64, 100));
        // longer than any normal task ban: still out late in the session
        bans.tick(1_000_000);
        assertTrue(bans.blockBanned(dim, 100, 64, 100));
        assertTrue(lines.get(0).contains("logs in a protected area near 100 64 100"));
    }
}
