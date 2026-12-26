package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.hud.ToastView;
import adris.altoclef.ui.gui.hud.TripToastCard;
import baritone.altoclef.AltoClefBridge;
import baritone.behavior.trip.GatherPlan;
import baritone.behavior.trip.Trip;
import baritone.behavior.trip.TripToast;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import org.junit.Assume;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

// the game side of the toast that runs without a game: which presses are ours, what an answer runs, the rebind, and
// that a toast that throws turns itself off without touching altoclef's hud
public class TripToastHudTest {

    private static ToastView asking() {
        TripToast t = new TripToast();
        t.ask(4, new GatherPlan(Trip.Ask.STUCK, 20, 24, false), 0);
        return ToastView.trip(t.view(0));
    }

    private static ToastView collecting() {
        TripToast t = new TripToast();
        t.collecting(4, false, 3, 24, TripToast.Phase.BY_HAND);
        return ToastView.trip(t.view(0));
    }

    private static ToastView done() {
        TripToast t = new TripToast();
        t.done(4, false, 24, 0);
        return ToastView.trip(t.view(0));
    }

    @Test
    public void keysOnlyWhileAQuestionWaits() {
        int press = InputConstants.PRESS;
        assertEquals(TripToastCard.Hit.YES, TripToastHud.keyHit(asking(), true, press, true, false));
        assertEquals(TripToastCard.Hit.NO, TripToastHud.keyHit(asking(), true, press, false, true));
        assertNull("some other key", TripToastHud.keyHit(asking(), true, press, false, false));
        assertEquals("N stops a gather", TripToastCard.Hit.STOP, TripToastHud.keyHit(collecting(), true, press, false, true));
        assertNull("Y means nothing while collecting", TripToastHud.keyHit(collecting(), true, press, true, false));
        assertNull("nothing to answer", TripToastHud.keyHit(done(), true, press, true, true));
        assertNull("no toast", TripToastHud.keyHit(null, true, press, true, true));
    }

    @Test
    public void notWhenNotReadyNorOnRepeatOrRelease() {
        // ready is false until this toast got drawn (and with the hud hidden), so a press then is just a press
        assertNull(TripToastHud.keyHit(asking(), false, InputConstants.PRESS, true, false));
        assertNull(TripToastHud.keyHit(asking(), true, InputConstants.REPEAT, true, false));
        assertNull(TripToastHud.keyHit(asking(), true, 0, true, false));
    }

    @Test
    public void whichScreensLetTheKeysAnswer() {
        // nothing open: the head of keyPress answers, the screen hook never runs
        assertTrue(TripToastHud.keysAnswer(TripToastHud.Cover.NONE, false, false));
        assertFalse(TripToastHud.keysAnswer(TripToastHud.Cover.NONE, true, false));
        // the inventory and the pause menu: only once the screen let the key go by, never at the head of keyPress
        for (TripToastHud.Cover c : new TripToastHud.Cover[]{TripToastHud.Cover.CONTAINER, TripToastHud.Cover.PAUSE}) {
            assertTrue(c.name(), TripToastHud.keysAnswer(c, true, false));
            assertFalse(c + " at the head, before the screen saw it", TripToastHud.keysAnswer(c, false, false));
            assertFalse(c + " with a text box focused", TripToastHud.keysAnswer(c, true, true));
        }
        // chat, signs, books, our own gui, anybody's screen: the y is a letter there
        for (TripToastHud.Cover c : new TripToastHud.Cover[]{TripToastHud.Cover.CHAT, TripToastHud.Cover.OTHER}) {
            assertFalse(c.name(), TripToastHud.keysAnswer(c, true, false));
            assertFalse(c.name(), TripToastHud.keysAnswer(c, false, false));
        }
        assertEquals(TripToastHud.Cover.NONE, TripToastHud.cover(null));
    }

    @Test
    public void buttonsDimOnlyWhereNothingAnswers() {
        assertTrue(TripToastHud.buttonsLive(TripToastHud.Cover.NONE, false));
        assertTrue("clicks work with chat open", TripToastHud.buttonsLive(TripToastHud.Cover.CHAT, false));
        assertTrue("the keys work under the inventory", TripToastHud.buttonsLive(TripToastHud.Cover.CONTAINER, false));
        assertFalse("not while the creative search has them", TripToastHud.buttonsLive(TripToastHud.Cover.CONTAINER, true));
        assertTrue(TripToastHud.buttonsLive(TripToastHud.Cover.PAUSE, false));
        assertFalse(TripToastHud.buttonsLive(TripToastHud.Cover.OTHER, false));
        // only the pause menu blurs, so only it gets the toast drawn over it
        assertTrue(TripToastHud.drawsOverScreen(TripToastHud.Cover.PAUSE));
        for (TripToastHud.Cover c : new TripToastHud.Cover[]{TripToastHud.Cover.NONE, TripToastHud.Cover.CHAT,
                TripToastHud.Cover.CONTAINER, TripToastHud.Cover.OTHER}) {
            assertFalse(c.name(), TripToastHud.drawsOverScreen(c));
        }
    }

    @Test
    public void commandsUseTheDisplayedSourceAndFullId() {
        ToastView.Key trip = new ToastView.Key(ToastView.Source.TRIP, 17, 1);
        assertEquals("gather yes 17", TripToastHud.command(TripToastCard.Hit.YES, trip));
        assertEquals("gather no 17", TripToastHud.command(TripToastCard.Hit.NO, trip));
        assertEquals("gather stop 17", TripToastHud.command(TripToastCard.Hit.STOP, trip));
        assertEquals("hungry yes 17", TripToastHud.command(TripToastCard.Hit.YES, ToastView.food(17).key()));
        assertEquals("hungry rotten no 17", TripToastHud.command(TripToastCard.Hit.NO, ToastView.rotten(17).key()));
        assertEquals("schem nether yes 4000000000", TripToastHud.command(TripToastCard.Hit.YES, ToastView.nether(4_000_000_000L, "quartz").key()));
        for (ToastView question : new ToastView[]{ToastView.food(1), ToastView.rotten(1), ToastView.nether(1, "quartz")}) {
            assertEquals(TripToastCard.Hit.YES, TripToastHud.keyHit(question, true, InputConstants.PRESS, true, false));
            assertEquals(TripToastCard.Hit.NO, TripToastHud.keyHit(question, true, InputConstants.PRESS, false, true));
        }
        ToastView failure = ToastView.result(1, false, "Mine", "No pickaxe", true);
        assertNull("Retry needs an explicit click", TripToastHud.keyHit(failure, true, InputConstants.PRESS, true, true));
    }

    @Test
    public void matchingNumberAloneCannotAnswerAChangedOrUndrawnCard() {
        Object session = new Object();
        ToastDelivery d = new ToastDelivery(session);
        ToastView food = ToastView.food(1);
        assertFalse(d.ready(session, food));
        d.displayed(food, 0);
        assertTrue(d.ready(session, ToastView.food(1)));
        assertFalse(d.ready(session, ToastView.rotten(1)));
        assertFalse(d.ready(session, ToastView.nether(1, "quartz")));
        assertFalse(d.ready(session, ToastView.food(2)));
        assertFalse(d.ready(new Object(), food));
        d.hide();
        assertFalse("second press before the next frame", d.ready(session, food));
        TripToast trip = new TripToast();
        trip.ask(1, new GatherPlan(Trip.Ask.STUCK, 4, 4, false), 0);
        d.displayed(ToastView.trip(trip.view(0)), 1);
        trip.collecting(1, false, 0, 4, TripToast.Phase.BY_HAND);
        assertFalse("a stale No cannot become Stop", d.ready(session, ToastView.trip(trip.view(0))));
    }

    @Test
    public void questionsTakePriorityOverProgressAndTaskResults() {
        TaskActivity.Notice result = new TaskActivity.Notice(1, true, "Mine", "Done", false);
        assertEquals(ToastView.Source.NETHER, ToastDelivery.choose(1, "quartz", asking(), 1, 1, result).key().source());
        assertEquals(ToastView.Source.TRIP, ToastDelivery.choose(0, null, asking(), 1, 1, result).key().source());
        assertEquals(ToastView.Source.ROTTEN, ToastDelivery.choose(0, null, collecting(), 1, 1, result).key().source());
        assertEquals(ToastView.Source.FOOD, ToastDelivery.choose(0, null, done(), 0, 1, result).key().source());
        assertTrue(ToastDelivery.choose(0, null, collecting(), 0, 0, result).collecting());
        assertEquals(ToastView.Kind.SUCCESS, ToastDelivery.choose(0, null, null, 0, 0, result).kind());
        assertNull(ToastDelivery.choose(0, null, null, 0, 0, null));
    }

    @Test
    public void questionChimesAndChatFallbackAreOncePerQuestion() {
        ToastDelivery d = new ToastDelivery(new Object());
        ToastView food = ToastView.food(1);
        ToastView nether = ToastView.nether(1, "quartz");
        assertTrue(d.firstQuestion(food));
        assertFalse(d.fallback(food, false, 0));
        d.displayed(food, 1);
        assertFalse("no routine chat", d.fallback(food, false, 3_000_000_000L));
        assertTrue("HUD hidden mid-question", d.fallback(food, true, 3_000_000_001L));
        assertFalse("no invisible shortcuts", d.ready(d.connection, food));
        assertTrue(d.firstQuestion(nether));
        assertTrue(d.fallback(nether, true, 3_000_000_002L));
        assertFalse(d.firstQuestion(food));
        assertFalse(d.fallback(food, true, 3_000_000_003L));
        assertFalse("progress is silent", d.firstQuestion(collecting()));
        ToastView next = ToastView.food(2);
        assertFalse(d.fallback(next, false, 4_000_000_000L));
        assertTrue("no HUD frame arrived", d.fallback(next, false, 7_000_000_000L));
    }

    @Test
    public void menusDoNotTimeOutAResultOrTriggerChatBehindTheScreen() {
        ToastDelivery d = new ToastDelivery(new Object());
        ToastView result = ToastView.result(1, false, "Build", "No materials", true);
        for (TripToastHud.Cover c : TripToastHud.Cover.values()) {
            assertEquals(c != TripToastHud.Cover.NONE && c != TripToastHud.Cover.CHAT, TripToastHud.deferResult(result, c));
        }
        assertFalse(TripToastHud.deferResult(ToastView.food(1), TripToastHud.Cover.CONTAINER));
        assertFalse(d.fallback(result, false, 0));
        d.hide();
        assertFalse("first tick after closing the menu", d.fallback(result, false, 60_000_000_000L));
        assertFalse("still has its full lifetime", d.displayed(result, 60_000_000_001L));
    }

    @Test
    public void resultLifetimeCountsOnlyDisplayedTime() {
        ToastDelivery d = new ToastDelivery(new Object());
        ToastView success = ToastView.result(1, true, "Mine", "Done", false);
        ToastView failure = ToastView.result(2, false, "Travel", "No route", true);
        long step = 250_000_000L;
        for (int i = 0; i <= 8; i++) assertFalse(d.displayed(success, i * step));
        d.displayed(ToastView.food(1), 9 * step);
        for (int i = 0; i < 4; i++) assertFalse(d.displayed(success, (100 + i) * step));
        assertTrue(d.displayed(success, 104 * step));
        for (int i = 0; i <= 16; i++) assertFalse(d.displayed(failure, (105 + i) * step));
        d.hide();
        for (int i = 0; i < 16; i++) assertFalse(d.displayed(failure, (200 + i) * step));
        assertTrue(d.displayed(failure, 216 * step));
    }

    @Test
    public void rebindingIsRespected() {
        KeyMapping[] keys = SopranoKeys.all();
        Assume.assumeTrue("key mappings need the game's input classes", keys.length == 3);
        KeyMapping yes = keys[0];
        KeyMapping no = keys[1];
        assertSame("built once", yes, SopranoKeys.all()[0]);
        assertTrue(SopranoKeys.isYes(new KeyEvent(InputConstants.KEY_Y, 0, 0, false)));
        assertTrue(SopranoKeys.isNo(new KeyEvent(InputConstants.KEY_N, 0, 0, false)));
        assertFalse(SopranoKeys.isYes(new KeyEvent(InputConstants.KEY_N, 0, 0, false)));
        try {
            yes.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_B));
            assertFalse("the old key is just a key now", SopranoKeys.isYes(new KeyEvent(InputConstants.KEY_Y, 0, 0, false)));
            assertTrue(SopranoKeys.isYes(new KeyEvent(InputConstants.KEY_B, 0, 0, false)));
            yes.setKey(InputConstants.UNKNOWN);
            assertFalse("unbound answers nothing", SopranoKeys.isYes(new KeyEvent(InputConstants.KEY_Y, 0, 0, false)));
            assertNull("and gets no chip", SopranoKeys.label(true));
        } finally {
            yes.setKey(yes.getDefaultKey());
            no.setKey(no.getDefaultKey());
        }
        assertEquals("Soprano", SopranoKeys.name("key.category.soprano.soprano"));
        assertNull(SopranoKeys.name("key.jump"));
    }

    @Test
    public void pauseKeyStartsUnbound() {
        KeyMapping[] keys = SopranoKeys.all();
        Assume.assumeTrue("key mappings need the game's input classes", keys.length == 3);
        KeyMapping pause = keys[2];
        assertTrue("nobody gets a pause key they didn't ask for", pause.isUnbound());
        assertFalse(SopranoKeys.isPause(new KeyEvent(InputConstants.KEY_P, 0, 0, false)));
        assertEquals("Pause/Resume Soprano", SopranoKeys.name(pause.getName()));
        try {
            pause.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_P));
            assertTrue(SopranoKeys.isPause(new KeyEvent(InputConstants.KEY_P, 0, 0, false)));
            assertFalse("the trip keys are not the pause key", SopranoKeys.isPause(new KeyEvent(InputConstants.KEY_Y, 0, 0, false)));
        } finally {
            pause.setKey(pause.getDefaultKey());
        }
    }

    @Test
    public void aThrowingToastTurnsItselfOffAndLeavesAltoclefsHudAlone() throws Exception {
        Field broken = TripToastHud.class.getDeclaredField("broken");
        Field errors = TripToastHud.class.getDeclaredField("errors");
        broken.setAccessible(true);
        errors.setAccessible(true);
        Field hudBroken = AltoClefBridge.class.getDeclaredField("hudBroken");
        hudBroken.setAccessible(true);
        boolean altoBefore = hudBroken.getBoolean(null);
        broken.setBoolean(null, false);
        errors.setInt(null, 0);
        try {
            // no game here, so the real draw falls over too. it may not escape into the hud extract either way
            TripToastHud.render(null, 0);
            broken.setBoolean(null, false);
            errors.setInt(null, 0);
            int[] ran = {0};
            for (int i = 0; i < 5; i++) {
                TripToastHud.guard("test", () -> {
                    ran[0]++;
                    throw new IllegalStateException("boom");
                });
            }
            assertEquals("three strikes and it stops trying", 3, ran[0]);
            assertTrue(broken.getBoolean(null));
            assertEquals("altoclef's hud is none of its business", altoBefore, hudBroken.getBoolean(null));
            // and once off, the real thing is a no-op too
            TripToastHud.render(null, 0);
        } finally {
            broken.setBoolean(null, false);
            errors.setInt(null, 0);
        }
    }
}
