package adris.altoclef.ui.gui.model;

import adris.altoclef.ui.gui.facade.HistoryAccess.Entry;
import adris.altoclef.ui.gui.facade.HistoryAccess.Outcome;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

public class TaskJournalTest {
    @Test
    public void onlyTheActualOwnerCanFinishAndOnlyOnce() {
        TaskJournal log = new TaskJournal();
        Object first = new String("goal");
        Object next = new String("goal");
        log.start(first, "Home", "goto 120 68 -5", "overworld", 0, Map.of());
        log.start(next, "Home", "goto 120 68 -5", "overworld", 20, Map.of());
        assertEquals(Outcome.REPLACED, log.entries().get(0).outcome());
        assertNull(log.finish(first, Outcome.FAILED, "stale search", 21, Map.of()));
        assertTrue(log.running());
        assertEquals("Home", log.title());
        assertEquals(65_000L, log.elapsedMillis(65_000_000_020L));
        Entry entry = log.finish(next, Outcome.DONE, "", 65_000_000_020L, Map.of());
        assertEquals("1m 5s", entry.duration());
        assertNull(log.finish(next, Outcome.STOPPED, "", 70_000_000_000L, Map.of()));
        assertEquals(2, log.entries().size());
    }

    @Test
    public void replayIsBoundToTheOriginalWorldAndDimension() {
        TaskJournal log = new TaskJournal();
        Object mining = new Object();
        log.start(mining, "Mine iron", "mine 6 iron_ore", "overworld", 0, Map.of("Iron", 1, "Dirt", 9));
        Entry result = log.finish(mining, Outcome.FAILED, "No route", 4, Map.of("Iron", 5, "Dirt", 2, "Coal", 3));
        assertEquals("No route", result.reason());
        assertEquals("+4 Iron · +3 Coal", result.gains());
        assertEquals("mine 6 iron_ore", log.command(result.id(), "overworld"));
        assertNull(log.command(result.id(), "the_nether"));
        log.clear();
        assertTrue(log.entries().isEmpty());
        log.start(mining, "Mine coal", "mine coal_ore", "overworld", 7, Map.of());
        log.finish(mining, Outcome.STOPPED, "", 8, Map.of());
        assertNull(log.command(result.id(), "overworld"));
    }

    @Test
    public void onlyRecognizedSingleTaskRequestsCanBeReplayed() {
        assertTrue(TaskJournal.userTask("deposit dirt 32"));
        assertTrue(TaskJournal.userTask("give Alex apple"));
        assertNull(TaskJournal.repeatable("give Alex apple"));
        assertTrue(TaskJournal.travel("wp goto home"));
        assertFalse(TaskJournal.travel(null));
        assertFalse(TaskJournal.travel("custom go_home"));
        assertFalse(TaskJournal.userTask("gather yes"));
        assertEquals("get iron_pickaxe", TaskJournal.repeatable(" get iron_pickaxe "));
        assertNull(TaskJournal.repeatable("get iron_pickaxe;goto 100 100"));
        assertNull(TaskJournal.repeatable("goto 20 20\nstop"));
        assertNull(TaskJournal.repeatable("set allowBreak true"));
        assertNull(TaskJournal.repeatable("custom arbitrary"));
        assertNull(TaskJournal.repeatable("whitelist add Guest"));
    }

    @Test
    public void historyForgetsOldActionsAndRetainsNonRepeatableTasksWithoutCommands() {
        TaskJournal log = new TaskJournal();
        Object key = new Object();
        log.start(key, "First", "get apple", "overworld", 0, Map.of());
        long first = log.finish(key, Outcome.DONE, "", 1, Map.of()).id();
        for (int i = 0; i < TaskJournal.LIMIT; i++) {
            log.start(key, "Build", null, "overworld", 2, Map.of());
            log.finish(key, Outcome.STOPPED, "", 3, Map.of());
        }
        assertEquals(TaskJournal.LIMIT, log.entries().size());
        assertNull(log.command(first, "overworld"));
        assertFalse(log.entries().get(0).repeatable());
    }
}
