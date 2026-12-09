package adris.altoclef.ui.gui.mc;

import adris.altoclef.AltoClef;
import adris.altoclef.tasks.speedrun.gamer.GamerTask;
import adris.altoclef.ui.gui.kit.Anim;
import adris.altoclef.ui.gui.kit.Canvas;
import adris.altoclef.ui.gui.kit.Icon;
import adris.altoclef.ui.gui.kit.Keys;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.kit.WheelArt;
import adris.altoclef.ui.gui.kit.WheelMath;
import adris.altoclef.ui.gui.kit.WheelPainter;
import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.utils.Helper;
import baritone.command.defaults.ExecutionControlCommands;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

// hold the wheel key (V out of the box) and this comes up over the world: eight slices round a glass hub, flick the
// mouse toward one and let go of the key to run it. no blur, no dim, no pause, the world keeps going behind it. a
// click picks too, 1..8 pick straight away, esc or letting go in the middle backs out. the press that opened it was
// GuiHotkey's, the release comes here through keyReleased, and tick() catches the release we never got told about
// (the window lost focus with the key down) so the wheel can never get stuck on screen
public final class RadialWheelScreen extends Screen {

    private static final int LEFT = 0;
    private static final int RIGHT = 2;
    private static final int GET_TAB = 0;
    private static final int WAYPOINTS_TAB = 3;

    // the baked masks only depend on the scale and take a few ms of java2d, so they outlive the screen. the textures
    // they upload to do not (McAtlases.releaseAll on removed), the next open uploads the same pixels again
    private static WheelArt cachedArt;

    private final Minecraft mc = Minecraft.getInstance();
    private KitSurface surface;
    private final Anim open = new Anim(0f);
    private final Anim[] push = new Anim[WheelMath.SLICES];
    private int hovered = -1;
    // a slice that opens the gui, picked while the wheel key is still down: it waits for the release, or the key's
    // repeats would land in the gui's search box
    private int armed = -1;
    private int ticksOpen;
    private boolean done;
    private boolean opened;
    private float lastScale = -1f;

    public RadialWheelScreen() {
        super(Component.literal("soprano wheel"));
        for (int i = 0; i < push.length; i++) {
            push[i] = new Anim(0f);
        }
        ensureSurface(mc.getWindow().getHeight());
    }

    // ----- what the slices are, read fresh every frame so the toggles always say what they will do

    record Slice(Icon icon, String label, String subtitle, boolean danger, boolean badge, int tab, String command, boolean pathStyle) {

        boolean opensGui() {
            return tab >= 0;
        }

        WheelPainter.Item item() {
            return new WheelPainter.Item(icon, label, subtitle, danger, badge);
        }
    }

    static List<Slice> slices() {
        boolean gamer = gamerRunning();
        boolean paused = paused();
        boolean depth = depthAware();
        List<Slice> out = new ArrayList<>(WheelMath.SLICES);
        out.add(new Slice(Icon.GET, "Get / Mine", "Open Get & Mine tab", false, false, GET_TAB, null, false));
        out.add(new Slice(Icon.EAT, "Get Food", "Gather 30 hunger of food", false, false, -1, "food 30", false));
        out.add(new Slice(Icon.LEVEL_UP, "Surface", "Climb to the surface", false, false, -1, "surface", false));
        out.add(new Slice(Icon.WAYPOINTS, "Waypoints", "Open Waypoints tab", false, false, WAYPOINTS_TAB, null, false));
        out.add(gamer
                ? new Slice(Icon.STOP, "Stop #gamer", "Stop active #gamer run", true, false, -1, "stop", false)
                : new Slice(Icon.RUN, "Beat Game", "Start #gamer speedrun", false, false, -1, "gamer", false));
        out.add(new Slice(Icon.EYE, "Path Style", depth ? "Depth ghost: ON" : "Classic X-ray", false, depth, -1, null, true));
        out.add(paused
                ? new Slice(Icon.PLAY, "Resume", "Continue task", false, false, -1, "resume", false)
                : new Slice(Icon.PAUSE, "Pause", "Hold current task", false, false, -1, "pause", false));
        out.add(new Slice(Icon.STOP, "Stop All", "Cancel task & pathing", true, false, -1, "stop", false));
        return out;
    }

    private static boolean gamerRunning() {
        try {
            AltoClef mod = AltoClef.getInstance();
            return mod != null && mod.getUserTaskChain() != null && mod.getUserTaskChain().getCurrentTask() instanceof GamerTask;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean paused() {
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            return ExecutionControlCommands.isPaused() || b.getBuilderProcess().isPaused();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean depthAware() {
        try {
            return BaritoneAPI.getSettings().renderPathDepthAware.value;
        } catch (Throwable t) {
            return false;
        }
    }

    // ----- picking

    // the one way a slice runs. closes first, so a command that opens something of its own gets a clean slate
    private void select(int slice) {
        if (done || slice < 0 || slice >= WheelMath.SLICES) {
            return;
        }
        done = true;
        Slice s = slices().get(slice);
        Safe.run("wheel click sound", () -> MenuSounds.click(mc.getSoundManager()));
        if (s.opensGui()) {
            // straight to the gui, no null screen in between, or the mouse gets grabbed and let go and the cursor
            // jumps to the middle (same as MoveScreen's way back)
            mc.gui.setScreen(new GuiScreen(s.tab()));
            return;
        }
        close();
        if (s.pathStyle()) {
            Safe.run("wheel path style", () -> {
                new McSettings().toggle("renderPathDepthAware");
                Helper.HELPER.logDirect(depthAware()
                        ? "Path style: depth ghost. Hidden parts of the path show as a faint dashed line."
                        : "Path style: classic. The path draws through walls at full strength.");
            });
            return;
        }
        if (s.command() != null) {
            Safe.run("wheel command " + s.command(), () ->
                    BaritoneAPI.getProvider().getPrimaryBaritone().getCommandManager().execute(s.command()));
        }
    }

    // a click or a digit. a gui slice with the key still held waits for the release (see armed)
    private void choose(int slice) {
        if (done || slice < 0) {
            return;
        }
        if (slices().get(slice).opensGui() && wheelKeyDown()) {
            if (armed != slice) {
                armed = slice;
                Safe.run("wheel hover sound", () -> MenuSounds.hover(MenuSounds.note(slice)));
            }
            return;
        }
        select(slice);
    }

    // the wheel key came up: whatever is armed, else whatever the mouse is on, else nothing
    private void releasePick() {
        if (armed >= 0) {
            select(armed);
        } else if (hovered >= 0) {
            select(hovered);
        } else {
            cancel();
        }
    }

    private void cancel() {
        done = true;
        close();
    }

    private void close() {
        if (mc.gui.screen() == this) {
            mc.gui.setScreen(null);
        }
    }

    private static boolean wheelKeyDown() {
        int sc = SopranoKeys.radialWheelScancode();
        return sc > 0 && InputConstants.isKeyDown(sc);
    }

    // ----- lifecycle

    @Override
    protected void init() {
        if (!opened) {
            opened = true;
            long now = System.nanoTime();
            if (surface != null) {
                surface.syncPreferences(now);
            }
            open.snap(0f);
            open.set(1f, now, Theme.ANIM_FAST);
            updateHover(KitSurface.pointerX(), KitSurface.pointerY());
        }
    }

    @Override
    public void tick() {
        try {
            if (done) {
                close();
                return;
            }
            ticksOpen++;
            if (!mc.isWindowActive()) {
                // alt tab with the key down: the release went to another window. back out, nothing runs
                cancel();
                return;
            }
            int sc = SopranoKeys.radialWheelScancode();
            if (ticksOpen >= 1 && sc > 0 && !InputConstants.isKeyDown(sc)) {
                // let go and we never heard it: same as hearing it
                releasePick();
            } else if (sc <= 0 && armed >= 0) {
                // unbound or on a mouse button mid hold: nothing to wait for
                select(armed);
            }
        } catch (Throwable t) {
            Safe.report("wheel tick", t);
            cancel();
        }
    }

    @Override
    public void removed() {
        // every way off this screen comes through here. the gui we may be handing over to builds its own canvases
        // before this runs, but release only drops the uploads: its first draw puts them back
        McAtlases.releaseAll();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    // no blur and no dim: the wheel is a quick flick over the world, not a menu you sit in
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
    }

    @Override
    public void resize(int w, int h) {
        this.width = w;
        this.height = h;
    }

    // ----- drawing

    private void ensureSurface(int windowHeight) {
        float scale = Theme.scaleFor(windowHeight);
        if (surface != null && scale == lastScale) {
            return;
        }
        surface = new KitSurface(scale);
        lastScale = scale;
        WheelArt art = cachedArt;
        if (art == null || art.scale != scale) {
            cachedArt = new WheelArt(scale);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        Window win = mc.getWindow();
        int winW = win.getWidth();
        int winH = win.getHeight();
        try {
            ensureSurface(winH);
        } catch (Throwable t) {
            Safe.report("wheel surface", t);
            cancel();
            return;
        }
        float inv = 1f / Math.max(1, win.getGuiScale());
        g.pose().pushMatrix();
        g.pose().scale(inv, inv);
        boolean began = false;
        try {
            surface.begin(g, winW, winH);
            began = true;
            long now = System.nanoTime();
            surface.syncPreferences(now);
            surface.theme.update(now);
            updateHover(KitSurface.pointerX(), KitSurface.pointerY());
            draw(surface.canvas(), surface.theme, winW, winH, now);
        } catch (Throwable t) {
            Safe.report("wheel render", t);
        } finally {
            try {
                if (began) {
                    surface.end();
                }
            } catch (Throwable t) {
                Safe.report("wheel render end", t);
            }
            g.pose().popMatrix();
        }
        surface.afterFrame();
    }

    private void updateHover(float px, float py) {
        if (done) {
            return;
        }
        float scale = surface == null ? 1f : surface.theme.scale;
        Window win = mc.getWindow();
        int slice = WheelMath.sliceAt(px - win.getWidth() / 2.0, py - win.getHeight() / 2.0, WheelMath.DEAD_ZONE * scale);
        if (slice != hovered) {
            hovered = slice;
            if (slice >= 0 && armed < 0) {
                Safe.run("wheel hover sound", () -> MenuSounds.hover(MenuSounds.note(slice)));
            }
        }
    }

    private void draw(Canvas c, Theme theme, int winW, int winH, long now) {
        List<Slice> slices = slices();
        int focus = armed >= 0 ? armed : hovered;
        float[] pushed = new float[WheelMath.SLICES];
        for (int i = 0; i < push.length; i++) {
            push[i].set(i == focus ? 1f : 0f, now, Theme.ANIM_FAST);
            pushed[i] = push[i].value(now);
        }
        List<WheelPainter.Item> items = new ArrayList<>(slices.size());
        for (Slice sl : slices) {
            items.add(sl.item());
        }
        float cx = winW / 2f;
        float cy = winH / 2f;
        float t = open.value(now);
        if (surface.plain()) {
            WheelPainter.paintPlain(c, theme, items, focus, cx, cy, t);
        } else {
            WheelPainter.paint(c, theme, cachedArt, items, focus, pushed, cx, cy, t);
        }
    }

    // ----- input. everything returns true: nothing typed or clicked here reaches the game

    @Override
    public boolean keyPressed(KeyEvent event) {
        Safe.run("wheel key down", () -> {
            if (done || SopranoKeys.isRadialWheel(event)) {
                // the held key's own repeats
                return;
            }
            int key = McKeys.toKit(event.key());
            if (key == Keys.ESCAPE) {
                cancel();
                return;
            }
            int slice = WheelMath.hotkeySlice(key);
            if (slice >= 0) {
                choose(slice);
            }
        });
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        Safe.run("wheel key up", () -> {
            if (!done && SopranoKeys.isRadialWheel(event)) {
                releasePick();
            }
        });
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return true;
    }

    // picks on the release, so the button's up never lands on whatever screen comes next
    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        Safe.run("wheel mouse up", () -> {
            if (done) {
                return;
            }
            int button = McKeys.buttonToKit(event.button());
            if (button == RIGHT) {
                cancel();
            } else if (button == LEFT) {
                updateHover(KitSurface.pointerX(), KitSurface.pointerY());
                if (hovered >= 0) {
                    choose(hovered);
                } else {
                    cancel();
                }
            }
        });
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return true;
    }

    @Override
    public void mouseMoved(double x, double y) {
        Safe.run("wheel mouse move", () -> updateHover(KitSurface.pointerX(), KitSurface.pointerY()));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return true;
    }
}
