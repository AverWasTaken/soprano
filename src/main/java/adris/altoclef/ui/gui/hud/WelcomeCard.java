package adris.altoclef.ui.gui.hud;

import adris.altoclef.ui.gui.kit.Button;
import adris.altoclef.ui.gui.kit.Canvas;
import adris.altoclef.ui.gui.kit.Control;
import adris.altoclef.ui.gui.kit.Frame;
import adris.altoclef.ui.gui.kit.Icon;
import adris.altoclef.ui.gui.kit.TextStyle;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.kit.Widget;
import adris.altoclef.ui.gui.model.MovementProfiles;
import adris.altoclef.ui.gui.model.MovementProfiles.Profile;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

// A click is possible only while chat has released the pointer. Nothing here takes a game key.
public final class WelcomeCard extends Control {

    public static final int WIDTH = 376;
    public static final int HEIGHT = 154;
    private final Button close;
    private final List<Button> start;
    private final List<Button> presets = new ArrayList<>();
    private final Button back;
    private boolean choosing;
    private String menu = "";
    private String commands = "";
    private String feedback;

    public WelcomeCard(Theme theme, Runnable dismiss, Consumer<String> open, Consumer<Profile> apply) {
        super(theme);
        close = new Button(theme, "", Button.Kind.GHOST, Icon.CLOSE, dismiss);
        start = List.of(
                new Button(theme, "Get items", Button.Kind.SECONDARY, Icon.GET, () -> open.accept("get")),
                new Button(theme, "Go to", Button.Kind.SECONDARY, Icon.GOTO, () -> open.accept("goto")),
                new Button(theme, "Profiles", Button.Kind.PRIMARY, Icon.SETTINGS, () -> choosing = true));
        back = new Button(theme, "", Button.Kind.GHOST, Icon.CHEVRON_LEFT, () -> choosing = false);
        for (Profile p : MovementProfiles.PRESETS) {
            presets.add(new Button(theme, p.name(), () -> apply.accept(p)));
        }
    }

    public void instructions(String menu, String commands) {
        this.menu = menu;
        this.commands = commands;
    }

    public void feedback(String line) {
        choosing = false;
        feedback = line;
    }

    @Override
    protected void layout() {
        int pad = theme.px(14);
        int gap = theme.px(6);
        int bh = theme.px(Theme.CONTROL_H);
        int left = x + pad;
        int room = w - 2 * pad;
        close.setBounds(x + w - theme.px(40), y + theme.px(6), bh, bh);
        back.setBounds(x + theme.px(6), y + theme.px(6), bh, bh);
        int col = (room - 2 * gap) / 3;
        for (int i = 0; i < start.size(); i++) {
            start.get(i).setBounds(left + i * (col + gap), y + theme.px(88), col, bh);
        }
        col = (room - gap) / 2;
        for (int i = 0; i < presets.size(); i++) {
            presets.get(i).setBounds(left + (i % 2) * (col + gap), y + theme.px(44) + (i / 2) * (bh + gap), col, bh);
        }
    }

    @Override
    public List<Widget> children() {
        return choosing ? List.of(close, back, presets.get(0), presets.get(1), presets.get(2), presets.get(3))
                : List.of(close, start.get(0), start.get(1), start.get(2));
    }

    @Override
    public void draw(Canvas c, Frame frame) {
        stamp(frame);
        HudGlass.draw(c, theme, x, y, w, h, theme.pxf(Theme.CARD_RADIUS));
        boolean live = frame.mouseX() >= 0;
        mouseMove(frame.mouseX(), frame.mouseY());
        String hint = live ? "Get items and Go to open the menu. No task starts." : "Open chat to click or dismiss.";
        if (choosing) {
            line(c, "Choose a movement profile", 40, 12, theme.label, Theme.TEXT);
            if (live) {
                hint = "Click a preset to apply its movement settings.";
                for (int i = 0; i < presets.size(); i++) {
                    if (presets.get(i).contains(frame.mouseX(), frame.mouseY())) {
                        hint = MovementProfiles.PRESETS.get(i).description();
                    }
                }
            }
        } else {
            line(c, "Welcome to Soprano", 14, 12, theme.label, Theme.TEXT);
            line(c, menu, 14, 40, theme.body, Theme.TEXT);
            line(c, commands, 14, 62, theme.smallLabel, Theme.TEXT_2);
            if (feedback != null) {
                hint = feedback;
            }
        }
        line(c, hint, 14, 124, theme.small, Theme.TEXT_2);
        for (Widget child : children()) {
            child.draw(c, frame);
        }
    }

    private void line(Canvas c, String text, int left, int top, TextStyle style, int color) {
        int room = w - theme.px(left) - theme.px(top == 12 ? 44 : 14);
        c.text(theme.measurer.ellipsize(text, style, room), x + theme.px(left),
                baseline(c, style, y + theme.px(top), theme.px(18)), style, theme.color(color));
    }
}
