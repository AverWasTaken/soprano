package adris.altoclef.ui.gui.hud;

import adris.altoclef.tasks.speedrun.gamer.GamerPhase;
import adris.altoclef.ui.gui.kit.StubCanvas;
import adris.altoclef.ui.gui.kit.Theme;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class GamerPanelTest {
    private static GamerPanel.Card card(String build) {
        return new GamerPanel.Card(GamerPhase.END_PREP, 719, 12, "Getting ready for the End", "Run", "11 blocks to go",
                List.of(new GamerPanel.Line("minecraft:iron_ingot", "Iron", "2/3", GamerPanel.Kind.WORKING, 2.0 / 3),
                        new GamerPanel.Line("minecraft:furnace", "Smelting 37 iron", "3:12 left", GamerPanel.Kind.FURNACE, 0.5)),
                "HP 17    Food 32/70", "Attempt 4", build);
    }

    @Test
    public void glassCardRetainsRunDetailsAndOnlyReservesDebugRoomWhenNeeded() {
        for (float scale : new float[]{0.5f, 1f, 1.5f, 2.5f}) {
            StubCanvas canvas = new StubCanvas();
            GamerPanel panel = new GamerPanel(new Theme(scale, canvas));
            panel.layout(card(null));
            panel.draw(canvas, 0, 0);
            int plain = panel.height();
            assertEquals(1, canvas.count("shadow"));
            assertEquals(2, canvas.count("itemIcon"));
            assertTrue(canvas.texts().containsAll(List.of("End prep", "11:59 / 12:00", "11 blocks to go", "2/3",
                    "Smelting 37 iron", "3:12 left", "HP 17    Food 32/70", "Attempt 4")));
            assertFalse(canvas.texts().stream().anyMatch(s -> s.startsWith("build ")));
            canvas.calls.clear();
            panel.layout(card("build local"));
            panel.draw(canvas, 0, 0);
            assertTrue(panel.height() > plain);
            assertTrue(canvas.texts().contains("build local"));
        }
    }
}
