package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.kit.Keys;
import adris.altoclef.ui.gui.preview.FakeFacade;
import adris.altoclef.ui.gui.preview.Preview;
import adris.altoclef.ui.gui.tabs.Tabs;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

// GuiScreen needs a running game, so this does what it does around a Shell: startOn(opensOn(..)) when it's built,
// remember(..) when it's removed. the tabs are the real ones
public class GuiLastTabTest {

    @Before
    @After
    public void newSession() {
        GuiScreen.lastTab = null;
    }

    private static Preview open(String asked) throws Exception {
        Preview p = new Preview(1600, 900, new FakeFacade(), pv -> Tabs.create(pv.facade, pv.theme, pv.ctx));
        p.shell.startOn(GuiScreen.opensOn(asked));
        p.settle();
        return p;
    }

    private static void pick(Preview p, int tab) {
        p.click(p.shell.x() + p.shell.sidebarW() / 2f, p.shell.tabRowY(tab) + p.shell.tabRowH() / 2f);
        p.settle();
    }

    private static void escape(Preview p) {
        p.key(Keys.ESCAPE);
        assertTrue(p.shell.closing());
        p.advance(1000);
        p.settle();
        assertTrue(p.shell.closed(p.now));
        GuiScreen.remember(p.shell);
        p.shell.dispose();
    }

    @Test
    public void firstOpenIsGet() throws Exception {
        assertNull(GuiScreen.opensOn(null));
        assertEquals("get", open(null).shell.activeId());
    }

    @Test
    public void everyTabComesBackAfterEscape() throws Exception {
        List<String> ids = List.of("get", "goto", "follow", "waypoints", "schematics", "history", "commands", "settings", "effortless", "ai");
        for (int i = ids.size() - 1; i >= 0; i--) {
            Preview p = open(null);
            pick(p, i);
            assertEquals(ids.get(i), p.shell.activeId());
            escape(p);
            Preview again = open(null);
            assertEquals(ids.get(i), again.shell.activeId());
            assertNull(again.shell.focusedWidget());
            escape(again);
            assertEquals(ids.get(i), GuiScreen.lastTab);
        }
    }

    @Test
    public void anAskedForTabBeatsTheRememberedOne() throws Exception {
        Preview p = open(null);
        pick(p, 5);
        escape(p);
        Preview asked = open("settings");
        assertEquals("settings", asked.shell.activeId());
        escape(asked);
        assertEquals("settings", open(null).shell.activeId());
    }

    @Test
    public void aRememberedTabThatIsGoneFallsBackToGet() throws Exception {
        GuiScreen.lastTab = "retired";
        assertEquals("get", open(null).shell.activeId());
    }

    @Test
    public void aPanelWithNoTabsForgetsNothing() throws Exception {
        GuiScreen.lastTab = "history";
        Preview empty = new Preview(1600, 900, new FakeFacade(), pv -> List.of());
        GuiScreen.remember(empty.shell);
        assertEquals("history", GuiScreen.lastTab);
    }
}
