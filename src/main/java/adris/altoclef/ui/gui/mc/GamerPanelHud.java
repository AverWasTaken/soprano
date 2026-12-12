package adris.altoclef.ui.gui.mc;

import adris.altoclef.AltoSettings;
import adris.altoclef.ui.gui.hud.GamerPanel;
import adris.altoclef.ui.gui.hud.HudObstacles;
import adris.altoclef.ui.gui.hud.StatusPanel;
import adris.altoclef.ui.gui.kit.Safe;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

// Independent from the task panel toggle. Share the glyph atlases and keep construction off the HUD extract.
public final class GamerPanelHud {
    private static final int MAX_ERRORS = 3;
    private int errors;
    private boolean building;
    private KitSurface surface;
    private GamerPanel panel;

    public void render(GuiGraphicsExtractor g, GamerPanel.Card card) {
        if (errors >= MAX_ERRORS) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            Window win = mc.getWindow();
            int gs = Math.max(1, win.getGuiScale());
            float scale = scale(win.getWidth(), win.getHeight(), gs, AltoSettings.hudScale());
            if (surface == null || surface.theme.scale != scale) {
                schedule(mc, scale);
                if (panel == null) {
                    return;
                }
            }
            panel.layout(card);
            int margin = surface.theme.px(StatusPanel.MARGIN);
            int x = win.getWidth() - margin - panel.width();
            int bottom = win.getHeight() - margin;
            if (x < win.getWidth() / 2 + 120 * gs) {
                bottom -= 60 * gs;
            }
            int y = Math.max(margin, Math.min((win.getHeight() - panel.height()) / 2, bottom - panel.height()));
            HudObstacles.card(x, y, panel.width(), panel.height());
            StatusPanelHud.drawSurface(surface, g, win, canvas -> panel.draw(canvas, x, y));
        } catch (Throwable t) {
            fail(t);
        }
    }

    static float scale(int w, int h, int guiScale, float hudScale) {
        float desired = StatusPanelHud.scale(guiScale, hudScale);
        // Leave the hotbar clear on narrow windows. Reserve the tallest card so the scale stays put as jobs change.
        if (w / 2f - (GamerPanel.WIDTH + StatusPanel.MARGIN) * desired < 120 * guiScale) {
            h -= 60 * guiScale;
        }
        float fit = Math.min(w / (float) (GamerPanel.WIDTH + 2 * StatusPanel.MARGIN), h / 340f);
        return Math.max(0.5f, Math.min(desired, (float) Math.floor(fit * 4) / 4));
    }

    private void schedule(Minecraft mc, float scale) {
        if (building) {
            return;
        }
        building = true;
        mc.schedule(() -> {
            try {
                KitSurface next = new KitSurface(scale, HudAtlases.get());
                GamerPanel nextPanel = new GamerPanel(next.theme);
                HudAtlases.prewarm(nextPanel.styles());
                surface = next;
                panel = nextPanel;
            } catch (Throwable t) {
                fail(t);
            } finally {
                building = false;
            }
        });
    }

    private void fail(Throwable t) {
        Safe.report("gamer panel", t);
        if (++errors == MAX_ERRORS) {
            StatusPanelHud.sayOff("Gamer panel turned off after an error. See the game log.");
        }
    }
}
