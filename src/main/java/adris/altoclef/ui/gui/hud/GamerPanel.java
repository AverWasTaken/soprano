package adris.altoclef.ui.gui.hud;

import adris.altoclef.tasks.speedrun.gamer.GamerPhase;
import adris.altoclef.tasks.speedrun.gamer.HudRules;
import adris.altoclef.ui.gui.kit.Canvas;
import adris.altoclef.ui.gui.kit.Icon;
import adris.altoclef.ui.gui.kit.TextStyle;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.kit.Weight;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

// A frozen tick of the run. All coordinates are framebuffer pixels, as in StatusPanel.
public final class GamerPanel {
    public enum Kind { KIT, WORKING, DONE, FURNACE, DETOUR }

    public record Line(String itemId, String name, String value, Kind kind, double progress) {
    }

    public record Card(GamerPhase phase, double seconds, double budget, String action, String combat, String warning,
                       List<Line> lines, String vitals, String attempt, String build) {
    }

    private record Pair(String name, String value, float valueWidth) {
    }

    public static final int WIDTH = 264;
    private static final int PAD = 12;
    private static final int INNER = WIDTH - PAD * 2;
    private static final int LEAD = 24;
    private static final int ROW = 24;
    private static final int BAR = 6;
    private static final int ALERT = 28;
    private static final int DEBUG = 18;

    private final Theme theme;
    private final TextStyle title;
    private final TextStyle number;
    private final List<Pair> fitted = new ArrayList<>();
    private Card card;
    private Pair heading;
    private Pair footer;
    private Pair alert;
    private String action;
    private String build;
    private HudRules.Dot[] phases;
    private int height;

    public GamerPanel(Theme theme) {
        this.theme = theme;
        title = new TextStyle(Weight.SEMIBOLD, theme.px(14));
        number = theme.smallLabel.asTabular();
    }

    public TextStyle[] styles() {
        return new TextStyle[]{title, number};
    }

    public int width() {
        return theme.px(WIDTH);
    }

    public int height() {
        return theme.px(height);
    }

    public void layout(Card next) {
        if (next == card) {
            return;
        }
        card = next;
        phases = HudRules.dots(card.phase());
        String name = HudRules.title(card.phase());
        name = name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
        heading = fit(name, title, HudRules.titleClock(card.phase(), card.seconds(), card.budget()), INNER - LEAD);
        alert = card.combat() == null ? null : fit(card.combat(), title, card.warning(), INNER - 16);
        String description = card.action() == null || card.action().isBlank() ? card.phase().hud() : card.action();
        action = theme.measurer.ellipsize(description, theme.label, px(INNER));
        footer = fit(card.vitals(), number, card.attempt(), INNER);
        build = card.build() == null ? null : theme.measurer.ellipsize(card.build(), number, px(INNER));
        // 10 px top and bottom, the title, time bar + phase marks, the action, divider and vitals.
        height = 20 + ROW + 16 + ROW + 8 + ROW + (alert == null ? 0 : ALERT) + (build == null ? 0 : DEBUG);
        fitted.clear();
        for (Line line : card.lines()) {
            fitted.add(fit(line.name(), theme.label, line.value(), INNER - LEAD));
            height += ROW + (line.progress() >= 0 ? BAR : 0);
        }
    }

    private Pair fit(String name, TextStyle style, String value, int room) {
        String right = theme.measurer.ellipsize(value == null ? "" : value, number, px(room - 60));
        float w = theme.measurer.measure(right, number);
        float left = px(room) - (w > 0 ? w + px(8) : 0);
        return new Pair(theme.measurer.ellipsize(name, style, left), right, w);
    }

    public void draw(Canvas g, int x, int y) {
        HudGlass.draw(g, theme, x, y, width(), height(), px(Theme.CARD_RADIUS));
        float left = x + px(PAD);
        float right = left + px(INNER);
        float top = y + px(10);
        if (alert != null) {
            g.fillRoundRect(left, top, px(INNER), px(ROW), px(Theme.CONTROL_RADIUS), theme.color(Theme.DANGER_FILL));
            pair(g, alert, left + px(8), right - px(8), top, title, Theme.DANGER, Theme.DANGER);
            top += px(ALERT);
        }
        int accent = card.phase() == GamerPhase.DONE ? Theme.PATH_START : Theme.ACCENT_TEXT;
        g.icon(Icon.BOLT, left, top + px(4), px(16), theme.color(accent));
        pair(g, heading, left + px(LEAD), right, top, title, Theme.TEXT, Theme.TEXT_2);
        top += px(ROW);
        bar(g, left, right, top, HudRules.titleFraction(card.phase(), card.seconds(), card.budget()), accent);
        float step = (px(INNER) + px(3)) / phases.length;
        for (int i = 0; i < phases.length; i++) {
            int color = switch (phases[i]) {
                case DONE -> Theme.PATH_START;
                case NOW -> Theme.ACCENT_TEXT;
                case LATER -> Theme.TRACK;
            };
            g.fillRoundRect(left + step * i, top + px(8), step - px(3), px(3), px(1.5f), theme.color(color));
        }
        top += px(16);
        g.text(action, left, baseline(top, theme.label), theme.label, theme.color(Theme.TEXT));
        top += px(ROW);
        for (int i = 0; i < fitted.size(); i++) {
            Line line = card.lines().get(i);
            if (line.itemId() != null) {
                g.itemIcon(line.itemId(), left, top + px(4), px(16));
            }
            int value = switch (line.kind()) {
                case DONE -> Theme.PATH_START;
                case DETOUR, WORKING -> Theme.ACCENT_TEXT;
                default -> Theme.TEXT;
            };
            pair(g, fitted.get(i), left + px(LEAD), right, top, theme.label,
                    line.kind() == Kind.WORKING ? Theme.TEXT : Theme.TEXT_2, value);
            top += px(ROW);
            if (line.progress() >= 0) {
                bar(g, left + px(LEAD), right, top, line.progress(), Theme.ACCENT_TEXT);
                top += px(BAR);
            }
        }
        g.fillRect(left, top + px(3), px(INNER), 1, theme.color(Theme.HAIRLINE_STRONG));
        top += px(8);
        pair(g, footer, left, right, top, number, Theme.TEXT, Theme.TEXT_2);
        if (build != null) {
            g.text(build, left, baseline(top + px(DEBUG), number), number, theme.color(Theme.TEXT_3));
        }
    }

    private void pair(Canvas g, Pair pair, float x, float right, float top, TextStyle style, int color, int valueColor) {
        g.text(pair.name(), x, baseline(top, style), style, theme.color(color));
        if (!pair.value().isEmpty()) {
            g.text(pair.value(), right - pair.valueWidth(), baseline(top, number), number, theme.color(valueColor));
        }
    }

    private void bar(Canvas g, float left, float right, float top, double fraction, int color) {
        int width = Math.round(right - left);
        g.fillRoundRect(left, top, width, px(3), px(1.5f), theme.color(Theme.TRACK));
        int filled = HudRules.fillWidth(width, fraction);
        if (filled > 0) {
            g.fillRoundRect(left, top, filled, px(3), px(1.5f), theme.color(color));
        }
    }

    private float baseline(float top, TextStyle style) {
        return top + (px(ROW) + theme.measurer.ascent(style) - theme.measurer.descent(style)) / 2f;
    }

    private float px(float design) {
        return theme.pxf(design);
    }
}
