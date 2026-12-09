package adris.altoclef.ui.gui.kit;

import java.util.ArrayList;
import java.util.List;

// draws the radial wheel on any canvas: the game's, or the preview's in a test. no minecraft in here, the screen
// (RadialWheelScreen) owns the input, the animations and what the slices do, and hands this a frame's worth of numbers
public final class WheelPainter {

    // what one slice shows. badge is the little accent dot for a toggle that is on
    public record Item(Icon icon, String label, String subtitle, boolean danger, boolean badge) {
    }

    private WheelPainter() {
    }

    // the whole wheel. pushed is each slice's hover push 0..1, open is the open animation 0..1 (zoom and fade). device px
    public static void paint(Canvas c, Theme theme, WheelArt art, List<Item> slices, int focus, float[] pushed, float cx, float cy, float open) {
        float s = theme.scale;
        float k = 0.86f + 0.14f * open;
        float fade = open;
        boolean dark = theme.dark();
        int panel = Theme.fade(theme.color(Theme.PANEL), dark ? 0.82f : 0.86f);
        int edge = Theme.fade(theme.color(Theme.HAIRLINE_STRONG), 0.5f);
        int shadow = theme.color(Theme.SHADOW);
        int accent = theme.color(Theme.ACCENT);
        int dangerInk = theme.color(Theme.DANGER);
        int dangerHover = dark ? Theme.lerp(theme.color(Theme.DANGER_FILL), dangerInk, 0.55f) : dangerInk;
        int text = theme.color(Theme.TEXT);
        int onAccent = theme.color(Theme.ON_ACCENT);
        int iconPx = theme.px(Theme.ICON_LG);
        float mid = (WheelMath.OUTER + WheelMath.INNER) / 2f * s;
        float badgeR = (WheelMath.OUTER - 15f) * s;
        TextStyle badgeStyle = theme.smallLabel.asTabular();

        // shadows first, all of them, so no slice's shadow lands on a neighbour's glass
        for (int i = 0; i < WheelMath.SLICES; i++) {
            float p = pushed[i];
            float off = p * WheelMath.HOVER_PUSH * s;
            float ox = WheelMath.dirX(i) * off;
            float oy = WheelMath.dirY(i) * off + 3f * s;
            mask(c, art.halo[i], cx + ox, cy + oy, k, Theme.fade(shadow, (dark ? 0.55f : 0.35f) * fade));
        }
        for (int i = 0; i < WheelMath.SLICES; i++) {
            Item sl = slices.get(i);
            float p = pushed[i];
            float off = p * WheelMath.HOVER_PUSH * s;
            float ox = WheelMath.dirX(i) * off;
            float oy = WheelMath.dirY(i) * off;
            int hot = sl.danger() ? dangerHover : accent;
            int glow = sl.danger() ? dangerInk : accent;
            if (p > 0.001f) {
                mask(c, art.halo[i], cx + ox, cy + oy, k, Theme.fade(glow, 0.9f * p * fade));
            }
            int body = Theme.lerp(panel, Theme.alpha(hot, 0.92f), p);
            mask(c, art.fill[i], cx + ox, cy + oy, k, Theme.fade(body, fade));
            int rim = Theme.lerp(edge, Theme.alpha(Theme.lerp(glow, 0xFFFFFFFF, 0.25f), 1f), p);
            mask(c, art.edge[i], cx + ox, cy + oy, k, Theme.fade(rim, fade));

            // the icon rides the slice's middle, the number sits out by the rim
            float ix = cx + (WheelMath.dirX(i) * mid) * k + ox;
            float iy = cy + (WheelMath.dirY(i) * mid) * k + oy;
            int restInk = sl.danger() ? dangerInk : text;
            int ink = Theme.lerp(restInk, onAccent, p);
            c.icon(sl.icon(), Math.round(ix - iconPx / 2f), Math.round(iy - iconPx / 2f), iconPx, Theme.fade(ink, fade));
            if (sl.badge()) {
                // the toggle is on: a small accent dot tucked on the icon's shoulder
                float d = Math.max(4f, 7f * s);
                float bx = ix + iconPx / 2f - d * 0.35f;
                float by = iy - iconPx / 2f - d * 0.65f;
                int dot = p > 0.5f ? onAccent : accent;
                c.icon(Icon.DOT, Math.round(bx), Math.round(by), Math.round(d), Theme.fade(dot, fade));
            }
            String num = Integer.toString(i + 1);
            float bxC = cx + WheelMath.dirX(i) * badgeR * k + ox;
            float byC = cy + WheelMath.dirY(i) * badgeR * k + oy;
            float nw = c.measure(num, badgeStyle);
            float asc = c.ascent(badgeStyle);
            int numInk = Theme.lerp(Theme.fade(theme.color(Theme.TEXT_3), 0.8f), Theme.fade(onAccent, 0.85f), p);
            c.text(num, Math.round(bxC - nw / 2f), Math.round(byC + asc / 2f - 1f), badgeStyle, Theme.fade(numInk, fade));
        }

        // the hub: dark glass with a soft drop, a hairline ring and light along the top
        mask(c, art.hubShadow, cx, cy, k, Theme.fade(shadow, (dark ? 0.9f : 0.6f) * fade));
        mask(c, art.hub, cx, cy, k, Theme.fade(theme.color(Theme.PANEL), (dark ? 0.9f : 0.94f) * fade));
        mask(c, art.hubShine, cx, cy, k, Theme.fade(0xFFFFFFFF, (dark ? 0.10f : 0.55f) * fade));
        int ring = focus >= 0
                ? Theme.lerp(edge, slices.get(focus).danger() ? dangerInk : accent, 0.55f)
                : Theme.fade(theme.color(Theme.HAIRLINE_STRONG), 0.6f);
        mask(c, art.hubRing, cx, cy, k, Theme.fade(ring, fade));
        drawHubText(c, theme, focus >= 0 ? slices.get(focus) : null, cx, cy, k, fade);
    }

    // centred on the wheel and scaled about it, k being the open animation's zoom
    private static void mask(Canvas c, WheelArt.Mask m, float cx, float cy, float k, int tint) {
        if ((tint >>> 24) == 0) {
            return;
        }
        PixelImage img = m.image;
        float x = cx + m.x * k;
        float y = cy + m.y * k;
        c.image(img, x, y, img.width() * k, img.height() * k, tint);
    }

    // the hovered slice's icon, name and what it does, or how to use the wheel while the mouse is in the middle. the
    // text never scales with the open animation (every size would be a new glyph bake), only its position does
    private static void drawHubText(Canvas c, Theme theme, Item focus, float cx, float cy, float k, float fade) {
        float s = theme.scale;
        float hubR = WheelMath.HUB * s * k;
        Icon icon = focus == null ? null : focus.icon();
        String label = focus == null ? "Soprano" : focus.label();
        String sub = focus == null ? "Move to pick\nEsc to cancel" : focus.subtitle();
        int ink = theme.color(Theme.TEXT);
        int ink2 = theme.color(Theme.TEXT_2);
        if (focus != null && focus.danger()) {
            ink = theme.color(Theme.DANGER);
        }
        int iconPx = theme.px(18);
        float labelBase = cy - 6f * s;
        if (icon != null) {
            c.icon(icon, Math.round(cx - iconPx / 2f), Math.round(cy - 40f * s), iconPx, Theme.fade(ink, fade));
        } else {
            labelBase = cy - 10f * s;
        }
        String fitLabel = ellipsize(c, label, theme.label, chord(hubR, labelBase - cy - 10f * s) - 12f * s);
        float lw = c.measure(fitLabel, theme.label);
        c.text(fitLabel, Math.round(cx - lw / 2f), Math.round(labelBase), theme.label, Theme.fade(ink, fade));
        float line = 12.5f * s;
        float base = labelBase + 15f * s;
        // each line gets the hub's width just under its baseline, so the second one tucks in where the circle narrows
        float[] widths = {
                chord(hubR, base - cy + 2f * s) - 6f * s,
                chord(hubR, base + line - cy + 2f * s) - 6f * s
        };
        List<String> lines = wrap(c, sub, theme.small, widths);
        for (String l : lines) {
            float w = c.measure(l, theme.small);
            c.text(l, Math.round(cx - w / 2f), Math.round(base), theme.small, Theme.fade(ink2, fade));
            base += line;
        }
    }

    // how wide the hub is at dy from its centre
    private static float chord(float r, float dy) {
        float h = r * r - dy * dy;
        return h <= 0 ? 0 : 2f * (float) Math.sqrt(h);
    }

    // greedy word wrap, line j no wider than widths[j], as many lines as there are widths. a newline forces a break.
    // whatever still does not fit ends the last line with an ellipsis
    public static List<String> wrap(TextMeasurer c, String text, TextStyle style, float[] widths) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty() || widths.length == 0) {
            return out;
        }
        List<String> words = new ArrayList<>();
        for (String part : text.split("\n", -1)) {
            if (!words.isEmpty()) {
                words.add("\n");
            }
            for (String w : part.split(" ")) {
                if (!w.isEmpty()) {
                    words.add(w);
                }
            }
        }
        StringBuilder cur = new StringBuilder();
        int i = 0;
        while (i < words.size() && out.size() < widths.length - 1) {
            String w = words.get(i);
            if (w.equals("\n")) {
                out.add(cur.toString());
                cur.setLength(0);
                i++;
                continue;
            }
            String trial = cur.length() == 0 ? w : cur + " " + w;
            if (cur.length() == 0 || c.measure(trial, style) <= widths[out.size()]) {
                cur.setLength(0);
                cur.append(trial);
                i++;
                continue;
            }
            out.add(cur.toString());
            cur.setLength(0);
        }
        // the last line takes everything left over
        for (; i < words.size(); i++) {
            String w = words.get(i);
            if (w.equals("\n")) {
                w = "";
            }
            if (w.isEmpty()) {
                continue;
            }
            if (cur.length() > 0) {
                cur.append(' ');
            }
            cur.append(w);
        }
        if (cur.length() > 0) {
            out.add(ellipsize(c, cur.toString(), style, widths[Math.min(out.size(), widths.length - 1)]));
        }
        return out;
    }

    public static String ellipsize(TextMeasurer c, String text, TextStyle style, float maxW) {
        if (c.measure(text, style) <= maxW || text.length() <= 1) {
            return text;
        }
        String dots = "\u2026";
        for (int n = text.length() - 1; n > 0; n--) {
            String t = text.substring(0, n).trim() + dots;
            if (c.measure(t, style) <= maxW) {
                return t;
            }
        }
        return dots;
    }

    // the plain canvas has no pictures and no icons, so the wheel becomes eight labelled tiles in a ring around a
    // labelled hub. still works the same, still reads
    public static void paintPlain(Canvas c, Theme theme, List<Item> slices, int focus, float cx, float cy, float fade) {
        float s = theme.scale;
        float mid = (WheelMath.OUTER + WheelMath.INNER) / 2f * s + 6f * s;
        float tw = 92f * s;
        float th = 34f * s;
        TextStyle st = theme.small;
        for (int i = 0; i < WheelMath.SLICES; i++) {
            Item sl = slices.get(i);
            float x = cx + WheelMath.dirX(i) * mid - tw / 2f;
            float y = cy + WheelMath.dirY(i) * mid - th / 2f;
            boolean hot = i == focus;
            int fill = hot ? theme.color(sl.danger() ? Theme.DANGER : Theme.ACCENT) : Theme.fade(theme.color(Theme.PANEL), 0.86f);
            c.fillRect(x, y, tw, th, Theme.fade(fill, fade));
            c.strokeRoundRect(x, y, tw, th, 0, Theme.fade(theme.color(Theme.HAIRLINE_STRONG), 0.6f * fade));
            String t = (i + 1) + "  " + sl.label();
            String fit = ellipsize(c, t, st, tw - 8f * s);
            float w = c.measure(fit, st);
            int ink = hot ? theme.color(Theme.ON_ACCENT) : theme.color(sl.danger() ? Theme.DANGER : Theme.TEXT);
            c.text(fit, x + (tw - w) / 2f, y + th / 2f + c.ascent(st) / 2f - 1f, st, Theme.fade(ink, fade));
        }
        float hw = 120f * s;
        float hh = 46f * s;
        c.fillRect(cx - hw / 2f, cy - hh / 2f, hw, hh, Theme.fade(theme.color(Theme.PANEL), 0.92f * fade));
        String label = focus >= 0 ? slices.get(focus).label() : "Soprano";
        String sub = focus >= 0 ? slices.get(focus).subtitle() : "Esc to cancel";
        String fl = ellipsize(c, label, theme.label, hw - 8f * s);
        String fs = ellipsize(c, sub, st, hw - 8f * s);
        c.text(fl, cx - c.measure(fl, theme.label) / 2f, cy - 2f * s, theme.label, Theme.fade(theme.color(Theme.TEXT), fade));
        c.text(fs, cx - c.measure(fs, st) / 2f, cy + 14f * s, st, Theme.fade(theme.color(Theme.TEXT_2), fade));
    }
}
