package adris.altoclef.ui.gui.mc;

import adris.altoclef.AltoClef;
import adris.altoclef.AltoSettings;
import adris.altoclef.chains.FoodOfferPrompt;
import adris.altoclef.chains.RottenFleshPrompt;
import adris.altoclef.tasks.construction.SchematicBuildTask;
import adris.altoclef.tasks.construction.schematic.NetherPrompt;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.gui.hud.HudObstacles;
import adris.altoclef.ui.gui.hud.ToastPlacement;
import adris.altoclef.ui.gui.hud.ToastView;
import adris.altoclef.ui.gui.hud.TripToastCard;
import adris.altoclef.ui.gui.kit.Anim;
import adris.altoclef.ui.gui.kit.Frame;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.kit.Theme;
import baritone.Baritone;
import baritone.altoclef.AltoClefBridge;
import baritone.api.BaritoneAPI;
import baritone.api.utils.Helper;
import baritone.behavior.trip.TripBehavior;
import baritone.utils.accessor.ISubtitleOverlay;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

// the corner toast in the game: drawn at the end of the hud extract (MixinAltoClefGui) with its own guard, answered with
// Y / N (the keyboard mixin through GuiHotkey with nothing open, MixinScreenTripKeys under the inventory or the pause
// menu) or a click while chat is open (MixinChatScreenToast). it is not part of
// altoclef's hud on purpose: that one only draws while the task runner is active and switches itself off for good after
// a throw, and a trip question comes up when neither is true. client thread only
public final class TripToastHud {

    // three throws and the toast stays off for the session. the chat line still asks, so nothing is lost
    private static final int MAX_ERRORS = 3;

    private static int errors;
    private static boolean broken;

    // the atlases come from HudAtlases (shared with the status panel), built on a scheduled task, never in the hud extract
    private static boolean building;
    private static KitSurface surface;
    private static TripToastCard card;
    private static float surfaceScale;

    private static final Anim right = new Anim(0f);
    private static final Anim bottom = new Anim(0f);
    private static long lastNanos;
    private static long labelsAt;
    private static ToastDelivery delivery = new ToastDelivery(null);
    private static boolean answering;
    // what the head of keyPress last saw: a screen's keyPressed gets repeats too and doesn't say which it is
    private static int lastAction = -1;
    // the hud pass's count, for when the pause menu has us draw on top of it instead
    private static int lastSubtitleRows;
    // overScreen ran since the last hud pass, so the hud pass can leave the drawing to it
    private static boolean overSeen;

    // what's over the game. the inventory family and the pause menu let a key they didn't use go by, chat and every
    // other screen (signs, books, our own gui, other mods') keep their keys, somebody might be typing a y in there
    enum Cover {
        NONE,
        CHAT,
        CONTAINER,
        PAUSE,
        OTHER
    }

    private TripToastHud() {
    }

    // top of the hud extract, before altoclef's hud draws (the #gamer card says where it is in there)
    public static void beginFrame() {
        HudObstacles.begin();
    }

    // ----- drawing

    // how many subtitle rows are up. the list is last frame's when subtitles draw deferred (a screen over the game), close
    // enough, the toast glides anyway
    public static int subtitleRows(Object overlay) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!mc.options.showSubtitles().get() || !(overlay instanceof ISubtitleOverlay subs)) {
                return 0;
            }
            return subs.soprano$audible().size();
        } catch (Throwable t) {
            return 0;
        }
    }

    public static void render(GuiGraphicsExtractor g, int subtitleRows) {
        // cleared first, so a toast that's gone (or a draw that threw) isn't dodged by the status panel forever
        HudObstacles.toast(null);
        lastSubtitleRows = subtitleRows;
        boolean over = overSeen;
        overSeen = false;
        // the screen draws it on top of itself in a moment (overScreen), but only once it has been seen doing that. a
        // loader that draws screens some other way would otherwise lose the toast under pause, and its Y / N with it
        if (over && drawsOverScreen(cover(Minecraft.getInstance().gui.screen()))) {
            return;
        }
        guard("trip toast render", () -> draw(g, subtitleRows));
    }

    // MixinScreenTripKeys, at the end of a screen's extract. the pause menu blurs and tints everything the hud drew, the
    // toast under it was a smudge with a question in it. vanilla's own toasts draw over screens too
    public static void overScreen(Screen screen, GuiGraphicsExtractor g) {
        if (screen != Minecraft.getInstance().gui.screen() || !drawsOverScreen(cover(screen))) {
            return;
        }
        overSeen = true;
        guard("trip toast render", () -> draw(g, lastSubtitleRows));
    }

    // nothing gets out of here into the hud extract, and nothing in here touches AltoClefBridge's hudBroken
    static void guard(String where, Runnable r) {
        if (broken) {
            return;
        }
        try {
            r.run();
        } catch (Throwable t) {
            fail(where, t);
        }
    }

    private static void draw(GuiGraphicsExtractor g, int subtitleRows) {
        Minecraft mc = Minecraft.getInstance();
        session(mc.getConnection());
        Cover cover = activeCover(mc);
        ToastView view = visibleHud(mc) && cover != Cover.OTHER ? currentView() : null;
        if (deferResult(view, cover)) view = null;
        if (view == null) delivery.hide();
        if (card == null && view == null) {
            return;
        }
        Window win = mc.getWindow();
        int guiScale = Math.max(1, win.getGuiScale());
        float scale = ToastPlacement.scale(KitSurface.scaleFor(guiScale), AltoSettings.hudScale());
        if (surface == null || surfaceScale != scale) {
            // the old one (if any) keeps drawing until the new one is ready
            schedule(mc, scale);
            if (surface == null) {
                return;
            }
        }
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.1f, (now - lastNanos) / 1_000_000_000f);
        lastNanos = now;
        // a rebind only happens in the controls screen, twice a second is plenty to notice it and saves two
        // translated strings a frame
        if (labelsAt == 0 || now - labelsAt > 500_000_000L) {
            labelsAt = now;
            card.setKeys(SopranoKeys.label(true), SopranoKeys.label(false));
        }
        card.setButtonsLive(buttonsLive(cover, typing(mc.gui.screen())));
        boolean fresh = card.show(view, now);
        if (!card.visible()) {
            return;
        }
        int winW = win.getWidth();
        int winH = win.getHeight();
        if (view != null) {
            float[] at = ToastPlacement.place(winW, winH, guiScale, card.width(), card.heightFor(view), card.theme().pxf(TripToastCard.MARGIN),
                    subtitleRows, chatOpen(mc), HudObstacles.card());
            glide(right, at[0], now, fresh);
            glide(bottom, at[1], now, fresh);
            card.place(view, winW, winH, right.value(now), bottom.value(now));
        }
        float mx = KitSurface.pointerX();
        float my = KitSurface.pointerY();
        // the pointer only means something with chat open, the rest of the time it's the crosshair's leftover
        if (chatOpen(mc)) {
            card.mouseMove(mx, my);
        } else {
            card.clearHover();
        }
        // the status panel keeps out of this next frame
        HudObstacles.toast(new float[]{card.x(), card.y(), card.w(), card.h()});
        float inv = 1f / guiScale;
        g.pose().pushMatrix();
        g.pose().scale(inv, inv);
        boolean began = false;
        try {
            surface.begin(g, winW, winH);
            began = true;
            surface.syncPreferences(now);
            surface.theme.update(now);
            card.draw(surface.canvas(), new Frame(now, dt, mx, my));
        } finally {
            try {
                if (began) {
                    surface.end();
                }
            } finally {
                g.pose().popMatrix();
            }
        }
        surface.afterFrame();
        if (view != null && (!fresh || !Anim.enabled)) {
            questionPresented(view);
            if (delivery.displayed(view, now)) {
                delivery.hide();
                TaskActivity.dismiss(view.key().id());
            }
        }
    }

    // a fresh toast lands where it belongs, after that it slides when the subtitles or chat push it about
    private static void glide(Anim a, float target, long now, boolean snap) {
        if (snap) {
            a.snap(target);
        } else if (a.target() != target) {
            a.set(target, now, Theme.ANIM);
        }
    }

    private static void schedule(Minecraft mc, float scale) {
        if (building) {
            return;
        }
        building = true;
        mc.schedule(() -> {
            try {
                build(scale);
            } catch (Throwable t) {
                // counts like a draw throw: a build that always fails would otherwise reschedule every frame forever
                fail("trip toast build", t);
            } finally {
                building = false;
            }
        });
    }

    private static void build(float scale) {
        KitSurface s = new KitSurface(scale, HudAtlases.get());
        TripToastCard c = new TripToastCard(s.theme);
        if (card != null) {
            // A resize or a new HUD size mid-question keeps the current card.
            c.adopt(card);
        }
        HudAtlases.prewarm(c.styles());
        surface = s;
        card = c;
        surfaceScale = scale;
    }

    private static boolean chatOpen(Minecraft mc) {
        return mc.gui.screen() instanceof ChatScreen;
    }

    private static Cover activeCover(Minecraft mc) {
        return mc.gui.overlay() == null ? cover(mc.gui.screen()) : Cover.OTHER;
    }

    static Cover cover(Screen screen) {
        if (screen == null) {
            return Cover.NONE;
        }
        if (screen instanceof ChatScreen) {
            return Cover.CHAT;
        }
        if (screen instanceof AbstractContainerScreen<?>) {
            return Cover.CONTAINER;
        }
        if (screen instanceof PauseScreen) {
            return Cover.PAUSE;
        }
        return Cover.OTHER;
    }

    // where a press may answer from. with nothing open the head of keyPress takes it (MixinKeyboardHandler, before
    // KeyMapping ever hears it). under the inventory or the pause menu only from the screen's own keyPressed, which the
    // anvil, the creative search and the recipe book only reach once their text box said no. a text box focused some
    // other way (a modded container) still wins, and chat or any other screen never answers: cancelling a press
    // doesn't cancel the character it types
    static boolean keysAnswer(Cover cover, boolean fromScreen, boolean typing) {
        return switch (cover) {
            case NONE -> !fromScreen;
            case CONTAINER, PAUSE -> fromScreen && !typing;
            case CHAT, OTHER -> false;
        };
    }

    // the buttons look pressable wherever something answers them: the keys with nothing open, under the inventory or
    // the pause menu (unless a search box has the keys), a click with chat open. clicks under the inventory still go
    // to the item grid, the keys are enough
    static boolean buttonsLive(Cover cover, boolean typing) {
        return switch (cover) {
            case NONE, CHAT -> true;
            case CONTAINER, PAUSE -> !typing;
            case OTHER -> false;
        };
    }

    private static boolean typing(Screen screen) {
        return screen != null && screen.getFocused() instanceof EditBox box && box.canConsumeInput();
    }

    // the pause menu blurs what's under it, so the toast goes on top. the inventory only tints, and on top it could sit
    // on the item grid on a small window, so it stays underneath
    static boolean drawsOverScreen(Cover cover) {
        return cover == Cover.PAUSE;
    }

    // ----- input

    // GuiHotkey.onKey asks this first. true means it was ours: answered, and nobody else sees the press
    public static boolean onKey(KeyEvent event, int action) {
        lastAction = action;
        if (broken) {
            return false;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!keysAnswer(activeCover(mc), false, false)) {
                return false;
            }
            return press(mc, event, action);
        } catch (Throwable t) {
            fail("trip toast key", t);
            return false;
        }
    }

    // MixinScreenTripKeys, at the head of Screen.keyPressed. true means answered and the screen leaves it be
    public static boolean onScreenKey(Screen screen, KeyEvent event) {
        if (broken) {
            return false;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (screen != mc.gui.screen()) {
                return false;
            }
            if (!keysAnswer(activeCover(mc), true, typing(screen))) {
                return false;
            }
            return press(mc, event, lastAction);
        } catch (Throwable t) {
            fail("trip toast screen key", t);
            return false;
        }
    }

    private static boolean press(Minecraft mc, KeyEvent event, int action) {
        if (card == null || card.view() == null || !visibleHud(mc) || action != InputConstants.PRESS) return false;
        ToastView view = currentView();
        TripToastCard.Hit hit = keyHit(view, ready(mc, view), action, SopranoKeys.isYes(event), SopranoKeys.isNo(event));
        if (hit == null) return false;
        answer(view, hit);
        return true;
    }

    // Retry is click-only. A Y pressed as a question goes away must never restart a failed task.
    static TripToastCard.Hit keyHit(ToastView view, boolean ready, int action, boolean yes, boolean no) {
        if (view == null || !ready || action != InputConstants.PRESS) return null;
        if (view.asking()) {
            return yes ? TripToastCard.Hit.YES : no ? TripToastCard.Hit.NO : null;
        }
        return view.collecting() && no ? TripToastCard.Hit.STOP : null;
    }

    private static boolean ready(Minecraft mc, ToastView view) {
        return delivery.ready(mc.getConnection(), view) && card.view() != null && card.view().key().equals(view.key());
    }

    // MixinChatScreenToast. The event is in GUI units, the card in framebuffer px.
    public static boolean onChatClick(MouseButtonEvent event) {
        if (broken || card == null || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!visibleHud(mc) || activeCover(mc) != Cover.CHAT) return false;
            int guiScale = Math.max(1, mc.getWindow().getGuiScale());
            float px = ToastPlacement.toDevice(event.x(), guiScale);
            float py = ToastPlacement.toDevice(event.y(), guiScale);
            if (!card.contains(px, py)) return false;
            ToastView view = currentView();
            TripToastCard.Hit hit = card.hit(px, py);
            if (hit != null && ready(mc, view) && (hit != TripToastCard.Hit.RETRY || view.retryable())) {
                answer(view, hit);
            }
            // Even a stale card mustn't pass a click through to a chat link under it.
            return true;
        } catch (Throwable t) {
            fail("corner card click", t);
            return false;
        }
    }

    static String command(TripToastCard.Hit hit, ToastView.Key key) {
        String prefix = switch (key.source()) {
            case TRIP -> "gather";
            case FOOD -> FoodOfferPrompt.COMMAND;
            case ROTTEN -> FoodOfferPrompt.COMMAND + " " + RottenFleshPrompt.SUBCOMMAND;
            case NETHER -> NetherPrompt.COMMAND;
            case TASK -> throw new IllegalArgumentException("Task results do not run chat commands");
        };
        String word = switch (hit) {
            case YES -> "yes";
            case NO -> "no";
            case STOP -> "stop";
            case RETRY -> throw new IllegalArgumentException("Retry requires a task notice");
        };
        return prefix + " " + word + " " + key.id();
    }

    // Command handlers keep their feedback for typed answers and chat buttons.
    public static boolean answering() {
        return answering;
    }

    private static void answer(ToastView view, TripToastCard.Hit hit) {
        delivery.hide();
        MenuSounds.click(Minecraft.getInstance().getSoundManager());
        if (hit == TripToastCard.Hit.RETRY) {
            TaskActivity.retry(view.key().id());
            return;
        }
        Baritone b = (Baritone) BaritoneAPI.getProvider().getPrimaryBaritone();
        answering = true;
        try {
            b.getCommandManager().execute(command(hit, view.key()));
        } finally {
            answering = false;
        }
    }

    private static ToastView currentView() {
        return currentView(((Baritone) BaritoneAPI.getProvider().getPrimaryBaritone()).getTripBehavior());
    }

    private static ToastView currentView(TripBehavior trip) {
        // A typed answer can change the trip between two ticks, even before a click in this frame.
        trip.toast().sync(trip.current());
        ToastView path = ToastView.trip(trip.toast().view(System.currentTimeMillis()));
        AltoClef mod = AltoClefBridge.instanceOrNull();
        Task task = mod == null ? null : mod.getUserTaskChain().getCurrentTask();
        SchematicBuildTask build = task instanceof SchematicBuildTask b ? b : null;
        return ToastDelivery.choose(build == null ? 0 : build.netherQuestionId(), build == null ? null : build.netherItems(),
                path, mod == null ? 0 : mod.getRottenFleshOffer().pendingId(task),
                mod == null ? 0 : mod.getFoodOffer().pendingId(task), TaskActivity.notice());
    }

    private static boolean visibleHud(Minecraft mc) {
        return mc.player != null && mc.level != null && !mc.gui.hud.isHidden();
    }

    // Questions still have live shortcuts under an inventory. A brief result needs to wait
    // for a clear view and, in the case of Retry, a chance to open chat.
    static boolean deferResult(ToastView view, Cover cover) {
        return view != null && view.key().source() == ToastView.Source.TASK && cover != Cover.NONE && cover != Cover.CHAT;
    }

    private static void session(Object connection) {
        if (connection != delivery.connection) {
            delivery = new ToastDelivery(connection);
            if (card != null) card.clear();
        }
    }

    public static boolean useChat() {
        return broken || !visibleHud(Minecraft.getInstance());
    }

    private static void questionPresented(ToastView view) {
        if (!delivery.firstQuestion(view)) return;
        AltoClef mod = AltoClefBridge.instanceOrNull();
        if (mod != null) {
            long id = view.key().id();
            long now = System.currentTimeMillis();
            if (view.key().source() == ToastView.Source.FOOD) mod.getFoodOffer().delivered(id, now);
            if (view.key().source() == ToastView.Source.ROTTEN) mod.getRottenFleshOffer().delivered(id, now);
        }
        TaskSounds.question();
    }

    // The independent client tick keeps questions answerable even when no HUD pass runs.
    public static void tick(TripBehavior trip, boolean inGame) {
        try {
            if (trip.baritone != BaritoneAPI.getProvider().getPrimaryBaritone()) return;
            Minecraft mc = Minecraft.getInstance();
            session(inGame ? mc.getConnection() : null);
            if (!inGame || mc.player == null) return;
            Cover cover = activeCover(mc);
            if (cover == Cover.OTHER) {
                // The menu can stay open indefinitely. This isn't a missing or broken HUD.
                delivery.hide();
                return;
            }
            boolean hidden = !visibleHud(mc);
            ToastView view = currentView(trip);
            if (view == null || deferResult(view, cover) || (hidden && view.key().source() == ToastView.Source.TASK)) {
                delivery.hide();
                return;
            }
            if (hidden || broken) delivery.hide();
            if (!delivery.fallback(view, hidden || broken, System.nanoTime())) return;
            long id = view.key().id();
            switch (view.key().source()) {
                case TRIP -> trip.askInChat();
                case FOOD -> FoodOfferPrompt.ask(id);
                case ROTTEN -> RottenFleshPrompt.ask(id);
                case NETHER -> NetherPrompt.ask(id, ((SchematicBuildTask) AltoClefBridge.instanceOrNull()
                        .getUserTaskChain().getCurrentTask()).netherItems());
                case TASK -> {
                    Helper.HELPER.logDirect(view.title() + " " + view.body(), false);
                    TaskActivity.dismiss(id);
                }
            }
            questionPresented(view);
        } catch (Throwable t) {
            Safe.report("corner card fallback", t);
        }
    }

    private static void fail(String where, Throwable t) {
        delivery.hide();
        Safe.report(where, t);
        if (++errors >= MAX_ERRORS) {
            broken = true;
            System.err.println("trip toast threw " + errors + " times, turning it off. the chat line still asks");
            StatusPanelHud.sayOff("Corner prompt turned off after an error. Questions still show in chat.");
        }
    }
}
