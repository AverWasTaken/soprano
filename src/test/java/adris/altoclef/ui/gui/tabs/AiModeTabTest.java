package adris.altoclef.ui.gui.tabs;

import adris.altoclef.ui.gui.facade.AiAccess;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.Button;
import adris.altoclef.ui.gui.kit.Keys;
import adris.altoclef.ui.gui.kit.Widget;
import adris.altoclef.ui.gui.preview.FakeFacade;
import adris.altoclef.ui.gui.preview.Preview;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class AiModeTabTest {
    private static final class Local implements AiAccess {
        int starts;
        boolean running;
        boolean fail;
        Approval approval;
        long allowed;

        public Approval approval() {
            return approval;
        }

        public Result decide(long id, boolean allow) {
            if (approval == null || approval.id() != id) {
                return Result.fail("Request expired.");
            }
            approval = null;
            if (allow) allowed = id;
            return Result.ok("Answered");
        }

        public State state() {
            return new State(running, running ? "http://127.0.0.1:1234/mcp/private-" + starts : "");
        }

        public Result start() {
            starts++;
            if (fail) return Result.fail("Listener unavailable.");
            running = true;
            return Result.ok("Running");
        }

        public Result stop() {
            running = false;
            return Result.ok("Stopped");
        }
    }

    private AiModeTab tab;
    private final Local server = new Local();
    private final FakeFacade game = new FakeFacade();

    private Preview open() throws Exception {
        Preview p = new Preview(960, 540, 1f, game, pv -> {
            tab = new AiModeTab(pv.theme, server, pv.ctx);
            return List.of(tab);
        });
        p.settle();
        return p;
    }

    private void click(Preview p, String label) {
        Widget panel = p.shell.overlay() == null ? tab.children().get(0) : p.shell.overlay();
        Button button = (Button) panel.children().stream()
                .filter(w -> w instanceof Button b && label.equals(b.text())).findFirst().orElseThrow();
        assertTrue(button.y() >= tab.y() && button.y() + button.h() <= tab.y() + tab.h());
        assertTrue(button.x() >= tab.x() && button.x() + button.w() <= tab.x() + tab.w());
        p.click(button.x() + button.w() / 2f, button.y() + button.h() / 2f);
        p.settle();
    }

    @Test
    public void aiModeIsPinnedAboveGetAndKeepsItsShortcut() throws Exception {
        Preview p = new Preview(1100, 667, 1f, game, pv -> Tabs.create(pv.facade, pv.theme, pv.ctx));
        p.settle();
        assertEquals(0, p.shell.activeIndex());
        assertTrue(p.shell.tabRowY(8) + p.shell.tabRowH() < p.shell.tabRowY(0));
        p.click(p.shell.x() + 28, p.shell.tabRowY(8) + p.shell.tabRowH() / 2f);
        p.settle();
        assertTrue(p.shell.children().get(0) instanceof AiModeTab);
        assertNull(p.shell.overlay());
        p.shell.keyDown(Keys.ONE, Keys.MOD_CTRL);
        assertEquals(0, p.shell.activeIndex());
        p.shell.keyDown(Keys.ONE + 8, Keys.MOD_CTRL);
        assertTrue(p.shell.children().get(0) instanceof AiModeTab);
    }

    @Test
    public void startsOnlyOnClickAndCopiesOnlyOnRequest() throws Exception {
        game.clipboard.set("keep");
        Preview p = open();
        assertEquals(0, server.starts);
        click(p, "Start AI Mode");
        assertTrue(server.running);
        assertNotNull(p.shell.overlay());
        assertEquals("keep", game.clipboard.get());
        assertFalse(tab.title().contains("private-"));
        assertFalse(server.state().toString().contains("private-"));
        click(p, "Copy prompt");
        assertNull(p.shell.overlay());
        String prompt = game.clipboard.get();
        assertTrue(prompt.contains(server.state().endpoint()));
        assertTrue(prompt.contains("worldSession"));
        assertTrue(prompt.contains("wait_events"));
        assertTrue(prompt.contains("Speedrunner"));
        assertTrue(prompt.contains("Never auto-retry"));
    }

    @Test
    public void closingThePopupOrReopeningTheMenuKeepsTheSessionUntilStopped() throws Exception {
        Preview p = open();
        click(p, "Start AI Mode");
        p.shell.keyDown(Keys.ESCAPE, 0);
        assertNull(p.shell.overlay());
        assertTrue(server.running);
        p = open();
        assertEquals(1, server.starts);
        click(p, "Copy prompt");
        String old = server.state().endpoint();
        assertTrue(game.clipboard.get().contains(old));
        click(p, "Stop server");
        assertFalse(server.running);
        click(p, "Start AI Mode");
        click(p, "Later");
        click(p, "Copy prompt");
        assertFalse(game.clipboard.get().contains(old));
        assertTrue(game.clipboard.get().contains(server.state().endpoint()));
    }

    @Test
    public void reviewAppliesOnlyToTheCommandShown() throws Exception {
        server.running = true;
        server.approval = new AiAccess.Approval(1, "set smoothLook true");
        Preview p = open();
        Widget review = tab.children().get(0).children().get(0);
        click(p, "Review request");
        Widget allow = p.shell.overlay().children().get(1);
        assertTrue(allow.x() + allow.w() < review.x());
        assertEquals(0, server.allowed);
        p.shell.keyDown(Keys.ENTER, 0);
        assertEquals(0, server.allowed);
        server.approval = new AiAccess.Approval(2, "set smoothLook false");
        p.settle();
        assertNull(p.shell.overlay());
        click(p, "Review request");
        click(p, "Deny");
        assertEquals(0, server.allowed);
        server.approval = new AiAccess.Approval(3, "set smoothLook true");
        p.settle();
        click(p, "Review request");
        click(p, "Allow once");
        assertEquals(3, server.allowed);
        assertNull(server.approval);
    }

    @Test
    public void failedStartupKeepsTheClipboardAndAllowsAnotherAttempt() throws Exception {
        server.fail = true;
        game.clipboard.set("keep");
        Preview p = open();
        click(p, "Start AI Mode");
        assertNull(p.shell.overlay());
        assertEquals("keep", game.clipboard.get());
        server.fail = false;
        click(p, "Start AI Mode");
        assertTrue(server.running);
    }
}
