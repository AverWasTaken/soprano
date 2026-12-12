package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.hud.HudObstacles;
import adris.altoclef.ui.gui.hud.ToastPlacement;
import adris.altoclef.ui.gui.hud.WelcomeCard;
import adris.altoclef.ui.gui.kit.Frame;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.model.MovementProfiles.Profile;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.api.Settings;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;

// Only a HUD overlay until a player deliberately clicks Get or Go to. The normal game keeps the
// keyboard and pointer. Chat supplies a free pointer just as it does for the trip prompt.
public final class WelcomeHud {

    private static final int DISPLAY_TICKS = 20 * 30;
    private static final McSettings SETTINGS = new McSettings();
    private static final McKeyNames KEYS = new McKeyNames();
    private static final McStatus STATUS = new McStatus();
    private static KitSurface surface;
    private static WelcomeCard card;
    private static float scale;
    private static boolean scheduled;
    private static boolean drawn;
    private static boolean busy;
    private static int ticks;

    private WelcomeHud() {
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !Baritone.settings().showWelcome.value) {
            clear();
            return;
        }
        // A deliberate task means the player has already found their way in. For temporary
        // work (eating, for example) just get out of the way until the bot is idle again.
        if (AltoClefBridge.userTaskActive()) {
            dismiss();
            return;
        }
        busy = STATUS.activity().busy();
        if (!visible(mc)) {
            drawn = false;
            return;
        }
        // Only count time the player actually saw the hint. Leave it up while they use chat.
        if (drawn && mc.gui.screen() == null && ++ticks >= DISPLAY_TICKS) {
            dismiss();
            return;
        }
        Window win = mc.getWindow();
        float next = scale(win.getWidth(), win.getHeight(), win.getGuiScale());
        if (!scheduled && (card == null || scale != next)) {
            scheduled = true;
            mc.schedule(() -> {
                try {
                    if (visible(mc)) {
                        surface = new KitSurface(next, HudAtlases.get());
                        card = new WelcomeCard(surface.theme, WelcomeHud::dismiss, WelcomeHud::open, WelcomeHud::apply);
                        scale = next;
                        drawn = false;
                        instructions();
                    }
                } catch (Throwable t) {
                    Safe.report("welcome card", t);
                } finally {
                    scheduled = false;
                }
            });
        } else if (card != null && mc.gui.screen() == null && ticks % 10 == 0) {
            instructions();
        }
    }

    private static boolean visible(Minecraft mc) {
        return !busy && Baritone.settings().showWelcome.value && mc.player != null && mc.level != null
                && !mc.gui.hud.isHidden() && mc.gui.overlay() == null && !CinematicCamera.active()
                && !mc.getDebugOverlay().showDebugScreen() && HudObstacles.card() == null && HudObstacles.toast() == null
                && (mc.gui.screen() == null || mc.gui.screen() instanceof ChatScreen);
    }

    static float scale(int width, int height, int guiScale) {
        float fit = Math.min(width / (2f * (WelcomeCard.WIDTH + 16)), height / (2f * (WelcomeCard.HEIGHT + 16)));
        return Math.max(0.5f, Math.min(KitSurface.scaleFor(guiScale), (float) Math.floor(fit * 4) / 4));
    }

    private static void instructions() {
        Settings s = Baritone.settings();
        String key = s.guiKeyEnabled.value && McKeys.toGame(s.guiKey.value) > 0 ? KEYS.name(s.guiKey.value) : null;
        String prefix = s.prefixControl.value ? s.prefix.value : s.chatControl.value || s.chatControlAnyway.value ? "" : null;
        card.instructions(menuHint(key, prefix), commandHint(prefix));
    }

    static String menuHint(String key, String prefix) {
        if (key != null) {
            return "Press " + key + " in game to open the menu.";
        }
        return prefix == null ? "Open chat and click Get items to open the menu."
                : "Type " + prefix + "gui in chat to open the menu.";
    }

    static String commandHint(String prefix) {
        return prefix == null ? "Use Pause, Resume and Stop in the menu."
                : "In chat    " + prefix + "pause     " + prefix + "resume     " + prefix + "stop";
    }

    public static void render(GuiGraphicsExtractor graphics) {
        drawn = false;
        if (card == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!visible(mc)) {
            return;
        }
        Window win = mc.getWindow();
        Theme theme = surface.theme;
        int margin = theme.px(16);
        int width = theme.px(WelcomeCard.WIDTH);
        card.setBounds(win.getWidth() - margin - width, margin, width, theme.px(WelcomeCard.HEIGHT));
        long now = System.nanoTime();
        boolean chat = mc.gui.screen() instanceof ChatScreen;
        Frame frame = new Frame(now, 0, chat ? KitSurface.pointerX() : -1, chat ? KitSurface.pointerY() : -1);
        float inv = 1f / Math.max(1, win.getGuiScale());
        graphics.pose().pushMatrix();
        try {
            graphics.pose().scale(inv, inv);
            surface.begin(graphics, win.getWidth(), win.getHeight());
            try {
                surface.syncPreferences(now);
                theme.update(now);
                card.draw(surface.canvas(), frame);
            } finally {
                surface.end();
            }
        } finally {
            graphics.pose().popMatrix();
        }
        surface.afterFrame();
        drawn = true;
    }

    public static boolean onChatClick(MouseButtonEvent event) {
        if (!drawn || card == null || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        return Safe.test("welcome click", () -> {
            Minecraft mc = Minecraft.getInstance();
            if (!(mc.gui.screen() instanceof ChatScreen) || !visible(mc)) {
                return false;
            }
            int guiScale = Math.max(1, mc.getWindow().getGuiScale());
            float x = ToastPlacement.toDevice(event.x(), guiScale);
            float y = ToastPlacement.toDevice(event.y(), guiScale);
            WelcomeCard target = card;
            if (!target.contains(x, y)) {
                return false;
            }
            if (target.mouseDown(x, y, 0, 0)) {
                target.mouseUp(x, y, 0, 0);
                MenuSounds.click(mc.getSoundManager());
            }
            return true;
        });
    }

    private static void open(String tab) {
        Minecraft mc = Minecraft.getInstance();
        dismiss();
        mc.gui.setScreen(new GuiScreen(tab));
    }

    private static void apply(Profile profile) {
        Result r = SETTINGS.applyProfile(profile);
        card.feedback(r.message());
        if (r.ok()) {
            ticks = DISPLAY_TICKS - 60;
        }
    }

    private static void dismiss() {
        SETTINGS.set("showWelcome", "false");
        clear();
    }

    private static void clear() {
        drawn = false;
        ticks = 0;
        card = null;
        surface = null;
    }
}
