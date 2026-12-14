package adris.altoclef.util.helpers;

import adris.altoclef.trackers.BanPolicy;
import adris.altoclef.trackers.Bans;
import baritone.api.utils.Dimension;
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
        assertTrue(LogProtection.protectedMessage("You are not allowed to break blocks here"));
        assertTrue(LogProtection.protectedMessage("This block is PROTECTED"));
        assertTrue(LogProtection.protectedMessage("This land is claimed"));
        assertTrue(LogProtection.protectedMessage("You don\u2019t have permission to build here"));
        assertTrue(LogProtection.protectedMessage("   You   cannot   break   this   "));
    }

    @Test
    public void ordinaryPlayerChatDoesNotBanTheArea() {
        assertFalse(LogProtection.protectedMessage("protected"));
        assertFalse(LogProtection.protectedMessage("claimed"));
        assertFalse(LogProtection.protectedMessage("not allowed"));
        assertFalse(LogProtection.protectedMessage("I claimed that base earlier"));
        assertFalse(LogProtection.protectedMessage("the land was proclaimed ours"));
        assertFalse(LogProtection.protectedMessage("reclaimed my favourite spot"));
        assertFalse(LogProtection.protectedMessage("you're not allowed to say that lol"));
        assertFalse(LogProtection.protectedMessage("that door is protected from rain"));
        assertFalse(LogProtection.protectedMessage("You found 3 diamonds"));
        assertFalse(LogProtection.protectedMessage(""));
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
        assertTrue(LogProtection.refusedAfterSwing(true, 100, 105, 110));
        assertFalse("the log broke, a stray line is not a refusal", LogProtection.refusedAfterSwing(false, 100, 105, 110));
    }

    @Test
    public void theWatchKeepsOnlyProtectionLines() {
        LogProtectionWatch watch = new LogProtectionWatch();
        watch.noteMessage("You found diamonds!", 50);
        assertEquals(LogProtectionWatch.NEVER, watch.messageAt());
        watch.noteMessage("You don't have permission to break that", 100);
        assertEquals(100, watch.messageAt());
        assertTrue(LogProtection.messageRightAfterBreak(90, watch.messageAt(), 110));
        assertFalse(LogProtection.messageRightAfterBreak(101, watch.messageAt(), 110));
        watch.clear();
        assertEquals(LogProtectionWatch.NEVER, watch.messageAt());
    }

    @Test
    public void aProtectedAreaBlacklistsLogsFoundLaterToo() {
        bans.tick(0);
        Dimension dim = Dimension.OVERWORLD;
        assertTrue(BanPolicy.protectedArea(bans, dim, 100, 64, 100));
        assertTrue(bans.blockBanned(dim, 100, 64, 100));
        assertTrue("a log the tracker has not seen yet is inside the area", bans.blockBanned(dim, 110, 64, 100));
        assertTrue(bans.blockBanned(dim, 100, 70, 110));
        assertFalse("outside the 16 block radius", bans.blockBanned(dim, 120, 64, 100));
        assertFalse("another dimension has its own positions", bans.blockBanned(Dimension.NETHER, 100, 64, 100));
        // longer than any normal task ban: still out late in the session
        bans.tick(1_000_000);
        assertTrue(bans.blockBanned(dim, 110, 64, 100));
        assertTrue(lines.get(0).contains("area near 100 64 100"));
        assertFalse("the same area twice is one ban", BanPolicy.protectedArea(bans, dim, 100, 64, 100));
    }
}
