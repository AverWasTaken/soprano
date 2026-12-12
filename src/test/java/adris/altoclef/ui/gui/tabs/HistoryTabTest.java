package adris.altoclef.ui.gui.tabs;

import adris.altoclef.ui.gui.facade.HistoryAccess;
import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.Button;
import adris.altoclef.ui.gui.kit.Widget;
import adris.altoclef.ui.gui.preview.FakeFacade;
import adris.altoclef.ui.gui.preview.Preview;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class HistoryTabTest {
    private static final class History implements HistoryAccess {
        long repeated;
        List<Entry> list = List.of(
                new Entry(2, "Mine gold", Outcome.FAILED, "9s", "No route", "", true),
                new Entry(1, "Gather wood", Outcome.DONE, "13s", "", "+8 Oak Log", true));

        public List<Entry> entries() {
            return list;
        }

        public Result repeat(long id) {
            repeated = id;
            return Result.ok("Started");
        }
    }

    @Test
    public void searchAndRefreshKeepTheButtonsOnTheRightRun() throws Exception {
        History history = new History();
        HistoryTab[] tabs = new HistoryTab[1];
        Preview preview = new Preview(new FakeFacade(), p -> {
            tabs[0] = new HistoryTab(p.theme, history, p.ctx);
            return List.of(tabs[0]);
        });
        HistoryTab tab = tabs[0];
        preview.settle();
        List<Widget> rows = tab.content().children();
        assertEquals(2, rows.size());
        assertEquals("Retry", ((Button) rows.get(0).children().get(0)).text());
        preview.click(rows.get(0).x() + 10, rows.get(0).y() + 20);
        assertEquals(0, history.repeated);

        tab.onSearch("oak");
        preview.settle();
        rows = tab.content().children();
        assertEquals(1, rows.size());
        Button button = (Button) rows.get(0).children().get(0);
        assertEquals("Repeat", button.text());
        preview.click(button.x() + button.w() / 2f, button.y() + button.h() / 2f);
        assertEquals(1, history.repeated);

        history.list = List.of();
        preview.settle();
        assertTrue(tab.content().children().isEmpty());
    }
}
