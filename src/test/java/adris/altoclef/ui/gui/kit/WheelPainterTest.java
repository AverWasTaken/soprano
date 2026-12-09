package adris.altoclef.ui.gui.kit;

import adris.altoclef.ui.gui.preview.Java2dCanvas;
import org.junit.Before;
import org.junit.Test;

import java.awt.FontFormatException;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

// the wheel drawn on the preview canvas over a stand in for the world, dark and light, nothing hovered and a slice
// hovered. the pictures land in build/gui-preview for eyeballing; the asserts only check that it drew and that the
// hovered slice really comes out in the accent
public class WheelPainterTest {

    private GlyphAtlas glyphs;
    private ShapeAtlas shapes;

    @Before
    public void setUp() throws IOException, FontFormatException {
        glyphs = new GlyphAtlas(AwtFonts.load());
        shapes = new ShapeAtlas();
    }

    private static List<WheelPainter.Item> items() {
        List<WheelPainter.Item> out = new ArrayList<>();
        out.add(new WheelPainter.Item(Icon.GET, "Get / Mine", "Open Get & Mine tab", false, false));
        out.add(new WheelPainter.Item(Icon.EAT, "Get Food", "Gather 30 hunger of food", false, false));
        out.add(new WheelPainter.Item(Icon.LEVEL_UP, "Surface", "Climb to the surface", false, false));
        out.add(new WheelPainter.Item(Icon.WAYPOINTS, "Waypoints", "Open Waypoints tab", false, false));
        out.add(new WheelPainter.Item(Icon.RUN, "Beat Game", "Start #gamer speedrun", false, false));
        out.add(new WheelPainter.Item(Icon.EYE, "Path Style", "Depth ghost: ON", false, true));
        out.add(new WheelPainter.Item(Icon.PAUSE, "Pause", "Hold current task", false, false));
        out.add(new WheelPainter.Item(Icon.STOP, "Stop All", "Cancel task & pathing", true, false));
        return out;
    }

    // a sky and some grass, so the glass has something to sit on
    private static void world(Java2dCanvas c) {
        int w = c.width();
        int h = c.height();
        for (int y = 0; y < h; y++) {
            float t = y / (float) h;
            int row = t < 0.55f ? Theme.lerp(0xFF7FB2F0, 0xFFB9D6F7, t / 0.55f) : Theme.lerp(0xFF5E9B3A, 0xFF3F6E27, (t - 0.55f) / 0.45f);
            c.fillRect(0, y, w, 1, row);
        }
    }

    private Java2dCanvas paint(boolean dark, int focus, float scale, String name) throws IOException {
        int size = Math.round(420 * scale);
        Java2dCanvas c = new Java2dCanvas(size, size, glyphs, shapes);
        world(c);
        Theme theme = new Theme(scale, glyphs);
        theme.setDark(dark);
        c.setTheme(theme);
        float[] pushed = new float[WheelMath.SLICES];
        if (focus >= 0) {
            pushed[focus] = 1f;
        }
        WheelPainter.paint(c, theme, new WheelArt(scale), items(), focus, pushed, size / 2f, size / 2f, 1f);
        c.save(Paths.get("build", "gui-preview", name));
        return c;
    }

    @Test
    public void drawsEveryState() throws IOException {
        Java2dCanvas rest = paint(true, -1, 1f, "wheel_dark_rest.png");
        Java2dCanvas hot = paint(true, 2, 1f, "wheel_dark_hover_surface.png");
        paint(true, 7, 1f, "wheel_dark_hover_stop.png");
        paint(false, -1, 1f, "wheel_light_rest.png");
        paint(false, 1, 1f, "wheel_light_hover_food.png");
        paint(true, 5, 2f, "wheel_dark_hover_path_2x.png");
        // the hovered slice's middle (three o'clock) turns blue-ish, the resting one is grey glass
        int mid = Math.round((WheelMath.OUTER + WheelMath.INNER) / 2f + WheelMath.HOVER_PUSH);
        int x = 210 + mid;
        int y = 210 + 20;
        int a = rest.image().getRGB(x, y);
        int b = hot.image().getRGB(x, y);
        assertTrue(String.format("%08x vs %08x", a, b), (b & 0xFF) > ((b >> 16) & 0xFF) + 60);
        assertNotEquals(a, b);
    }

    @Test
    public void plainFallbackDraws() throws IOException {
        Java2dCanvas c = new Java2dCanvas(420, 420, glyphs, shapes);
        world(c);
        Theme theme = new Theme(1f, glyphs);
        c.setTheme(theme);
        WheelPainter.paintPlain(c, theme, items(), 3, 210, 210, 1f);
        c.save(Paths.get("build", "gui-preview", "wheel_plain.png"));
    }

    @Test
    public void subtitlesWrapIntoTheHub() {
        Theme theme = new Theme(1f, glyphs);
        float[] widths = {86, 76};
        for (WheelPainter.Item it : items()) {
            List<String> lines = WheelPainter.wrap(glyphs, it.subtitle(), theme.small, widths);
            assertTrue(it.subtitle(), lines.size() >= 1 && lines.size() <= 2);
            for (int i = 0; i < lines.size(); i++) {
                assertTrue(lines.get(i) + " is too wide", glyphs.measure(lines.get(i), theme.small) <= widths[i] + 0.5f);
            }
        }
        List<String> forced = WheelPainter.wrap(glyphs, "Move to pick\nEsc to cancel", theme.small, widths);
        assertEquals(List.of("Move to pick", "Esc to cancel"), forced);
    }
}
