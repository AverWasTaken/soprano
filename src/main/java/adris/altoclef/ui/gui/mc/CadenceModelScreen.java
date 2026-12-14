package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.facade.Result;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.model.CadenceModelCatalog;
import adris.altoclef.ui.gui.model.CadenceModelCatalog.Entry;
import adris.altoclef.ui.gui.model.CadenceModelCatalog.Status;
import baritone.Baritone;
import baritone.api.Settings.CadenceModelChoice;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// the model picker. a list on the left, one row per model, and a card on the right explaining whichever row the mouse
// or the keyboard is on. a click on a row that can load is the whole decision: saved straight to settings.txt, no
// apply button to forget. vanilla widgets and vanilla's font on purpose, no kit: tab, arrows, enter and the narrator
// all come for free and it can't grey-box when the atlases didn't come up. laid out to fit 320x240, the smallest
// screen the gui scale lets you have
public final class CadenceModelScreen extends Screen {

    private static final int MARGIN = 6;
    private static final int GAP = 6;
    private static final int TOP = 32;
    private static final int ROW_H = 21;
    private static final int HEADER_H = 11;
    private static final int PAD = 6;
    // the bottom: a one line note, then the buttons row
    private static final int NOTE_Y = 38;
    private static final int BUTTONS_Y = 24;

    private static final int WHITE = 0xFFFFFFFF;
    private static final int GREY = 0xFFA8A8A8;
    private static final int DIM = 0xFF7A7A7A;
    private static final int GREEN = 0xFF6BD18A;
    private static final int YELLOW = 0xFFF2C94C;
    private static final int PANEL = 0xA0101012;
    private static final int PANEL_EDGE = 0x30FFFFFF;
    private static final int ROW_HOVER = 0x26FFFFFF;
    private static final int ROW_CURRENT = 0x400A73E8;

    private final Screen parent;
    private final Minecraft mc = Minecraft.getInstance();
    private final McSettings settings = new McSettings();
    private final String override = CadenceModelCatalog.overrideName(System.getProperty(CadenceModelCatalog.OVERRIDE_PROPERTY));
    private final List<Row> rows = new ArrayList<>();
    private Map<CadenceModelChoice, Status> scan;
    private int optionalHeaderY;
    private int detailX;
    private int detailW;
    private int panelBottom;
    // the card's last usable row this frame, block() leaves out what would run past it
    private int cardBottom = Integer.MAX_VALUE;
    private String note;
    private int noteColor = GREY;
    private Button cadenceOn;

    public CadenceModelScreen(Screen parent) {
        super(Component.literal("Movement model"));
        this.parent = parent;
    }

    // a stat per optional file and that's it. here and not per frame, and init runs again on resize which is a fine
    // time to notice a file someone just dropped in
    @Override
    protected void init() {
        rows.clear();
        optionalHeaderY = 0;
        scan = CadenceModelCatalog.scan(gameDir());
        int listW = Math.max(150, Math.min(200, (width - 2 * MARGIN - GAP) * 2 / 5));
        int x = Math.max(MARGIN, (width - Math.min(width - 2 * MARGIN, 460)) / 2);
        detailX = x + listW + GAP;
        detailW = Math.min(width - MARGIN - detailX, 460 - listW - GAP);
        panelBottom = height - NOTE_Y - 4;

        int y = TOP + PAD + HEADER_H;
        Row focus = null;
        Entry current = currentEntry();
        for (Entry e : CadenceModelCatalog.entries()) {
            if (!e.included() && optionalHeaderY == 0) {
                y += 4;
                optionalHeaderY = y;
                y += HEADER_H;
            }
            Row r = new Row(e, x + PAD / 2, y, listW - PAD);
            rows.add(r);
            addRenderableWidget(r);
            if (e == current) {
                focus = r;
            }
            y += ROW_H;
        }

        // sized to their words: all four side by side are ~270 wide, so they fit on a 320 screen. getting the files is
        // on the left with where they go, leaving is on the right
        int by = height - BUTTONS_Y;
        int bx = MARGIN;
        bx += 4 + addRenderableWidget(button("Get models", this::getModels, bx, by, false)).getWidth();
        addRenderableWidget(button("Open folder", this::openFolder, bx, by, false));
        Button done = addRenderableWidget(button("Done", this::onClose, width - MARGIN, by, true));
        if (!cadenceOn()) {
            cadenceOn = addRenderableWidget(button("Turn Cadence on", this::turnOn, done.getX() - 4, by, true));
        } else {
            cadenceOn = null;
        }
        if (focus != null) {
            setInitialFocus(focus);
        }
    }

    @Override
    public void onClose() {
        mc.gui.setScreen(parent);
    }

    // right aligned ones grow to the left of x
    private Button button(String label, Runnable action, int x, int y, boolean right) {
        int w = Math.max(44, font.width(label) + 16);
        return Button.builder(Component.literal(label), b -> Safe.run("model picker " + label, action))
                .bounds(right ? x - w : x, y, w, 20).build();
    }

    // vanilla's "are you sure you want to open this link" first, then the browser. the game stays where it is
    private void getModels() {
        ConfirmLinkScreen.confirmLinkNow(this, URI.create(CadenceModelCatalog.DOWNLOADS), true);
    }

    // made first so there is something to open, and so people can see exactly where the files go
    private void openFolder() {
        Path dir = gameDir();
        if (dir == null) {
            say("Could not find the game folder.", YELLOW);
            return;
        }
        try {
            Path folder = dir.resolve(CadenceModelCatalog.FOLDER);
            Files.createDirectories(folder);
            Util.getPlatform().openPath(folder);
            say("Put the .bin files in this folder, then reopen this menu.", GREY);
        } catch (Exception e) {
            say("Could not open " + CadenceModelCatalog.FOLDER + " in your game folder.", YELLOW);
        }
    }

    // ----- state

    private static Path gameDir() {
        try {
            return Minecraft.getInstance().gameDirectory.toPath();
        } catch (Throwable t) {
            return null;
        }
    }

    private static CadenceModelChoice setting() {
        try {
            return Baritone.settings().cadenceModel.value;
        } catch (Throwable t) {
            return CadenceModelChoice.BUNDLED;
        }
    }

    private static boolean cadenceOn() {
        try {
            return Baritone.settings().cadenceMovement.value;
        } catch (Throwable t) {
            return true;
        }
    }

    private Entry currentEntry() {
        return CadenceModelCatalog.entryFor(setting());
    }

    private void pick(Row row) {
        Entry e = row.entry;
        Status s = scan.get(e.choice());
        if (override != null) {
            say("A launch option is choosing the model, so this list is off.", YELLOW);
            return;
        }
        if (!CadenceModelCatalog.usable(s)) {
            say("To install " + e.name() + ", use Get models and Open folder.", YELLOW);
            return;
        }
        if (e == currentEntry() && setting() != CadenceModelChoice.DISTILLED) {
            say((cadenceOn() ? "Already using " : "Already selected ") + e.name() + ".", GREY);
            return;
        }
        Result r = settings.set("cadenceModel", e.choice().name());
        if (!r.ok()) {
            say(r.message(), YELLOW);
            return;
        }
        if (!cadenceOn()) {
            say("Saved " + e.name() + ". Turn on Cadence to use it.", GREEN);
        } else if (e.load() == CadenceModelCatalog.Load.HEAVY) {
            say("Now using " + e.name() + ". If the game stutters, go back to Distilled.", GREEN);
        } else {
            say("Now using " + e.name() + ". Saved.", GREEN);
        }
    }

    private void turnOn() {
        Result r = settings.set("cadenceMovement", "true");
        if (r.ok()) {
            say("Cadence is on, using the model marked In use.", GREEN);
            if (cadenceOn != null) {
                removeWidget(cadenceOn);
                cadenceOn = null;
            }
        } else {
            say(r.message(), YELLOW);
        }
    }

    private void say(String text, int color) {
        note = text;
        noteColor = color;
    }

    private Row shown() {
        for (Row r : rows) {
            if (r.isHovered()) {
                return r;
            }
        }
        for (Row r : rows) {
            if (r.isFocused()) {
                return r;
            }
        }
        return null;
    }

    // ----- drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        try {
            drawFrame(g);
        } catch (Throwable t) {
            Safe.report("model picker frame", t);
        }
        super.extractRenderState(g, mouseX, mouseY, partial);
        try {
            drawDetail(g);
            drawNote(g);
        } catch (Throwable t) {
            Safe.report("model picker detail", t);
        }
    }

    private void drawFrame(GuiGraphicsExtractor g) {
        g.centeredText(font, title, width / 2, 8, WHITE);
        String sub = override != null ? "A launch option is choosing the model: " + override
                : "Cadence is the AI that steers your player. Pick its model.";
        g.centeredText(font, fit(sub, width - 2 * MARGIN), width / 2, 19, override != null ? YELLOW : GREY);

        int listX = rows.isEmpty() ? MARGIN : rows.get(0).getX() - PAD / 2;
        int listW = rows.isEmpty() ? 0 : rows.get(0).getWidth() + PAD;
        panel(g, listX, TOP, listW, panelBottom - TOP);
        panel(g, detailX, TOP, detailW, panelBottom - TOP);
        g.text(font, "BUILT IN", listX + PAD, TOP + PAD, DIM, false);
        if (optionalHeaderY > 0) {
            g.text(font, "OPTIONAL FILES", listX + PAD, optionalHeaderY, DIM, false);
        }
    }

    private static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, PANEL);
        g.outline(x, y, w, h, PANEL_EDGE);
    }

    // the card. whatever row is under the mouse or the keyboard, otherwise the one in use
    private void drawDetail(GuiGraphicsExtractor g) {
        int x = detailX + PAD;
        int w = detailW - 2 * PAD;
        int y = TOP + PAD;
        int bottom = panelBottom - PAD;
        cardBottom = bottom;
        g.enableScissor(detailX + 1, TOP + 1, detailX + detailW - 1, panelBottom - 1);
        try {
            Row row = shown();
            if (row == null && override != null) {
                y = line(g, "Custom file", x, y, WHITE);
                y = wrap(g, "Set by the launch option -D" + CadenceModelCatalog.OVERRIDE_PROPERTY + ". Cadence loads "
                        + override + " and ignores this list. Remove the option and restart to choose here.", x, y + 3, w, GREY);
                return;
            }
            Entry e = row != null ? row.entry : currentEntry();
            Status s = scan.get(e.choice());
            g.text(font, e.name(), x, y, WHITE);
            if (e.recommended()) {
                String tag = "Recommended";
                g.text(font, tag, x + w - font.width(tag), y, GREEN);
            }
            y += font.lineHeight + 1;
            // on a 320 wide screen the card is ~140 wide and everything wraps four times. the tagline, speed and
            // memory go there, the row right next to it already says "Heavy · 391 MB". most important first, and a
            // block that doesn't fit whole is left out instead of cut in half by the scissor
            boolean compact = w < 200;
            if (!compact) {
                y = wrap(g, e.tagline(), x, y, w, DIM);
            }
            y = wrap(g, e.about(), x, y + 4, w, GREY);
            y = wrap(g, status(e, s), x, y + 3, w, statusColor(s)) + 4;
            if (!compact) {
                y = fact(g, "Speed", e.loadWord() + ", " + e.timing() + " per decision", x, y, w);
            }
            y = fact(g, "Needs", e.needs(), x, y, w);
            if (!compact) {
                y = fact(g, "Memory", e.memory() + " plus 46 MB shared", x, y, w);
            }
            // where the numbers come from, pinned to the bottom of the card. left out when it doesn't fit whole
            List<FormattedCharSequence> source = font.split(Component.literal(CadenceModelCatalog.MEASURED_ON), Math.max(20, w));
            int sy = bottom - source.size() * (font.lineHeight + 1);
            if (sy >= y + 4) {
                for (FormattedCharSequence l : source) {
                    g.text(font, l, x, sy, DIM);
                    sy += font.lineHeight + 1;
                }
            }
        } finally {
            g.disableScissor();
        }
    }

    private String status(Entry e, Status s) {
        if (override != null) {
            return "A launch option is in use, so this list is off until you remove it.";
        }
        boolean inUse = e == currentEntry();
        if (s == Status.MISSING) {
            // the buttons are right there under the card, so this only has to name the file and the folder
            String where = "Use Get models, then put " + e.file() + " in " + CadenceModelCatalog.FOLDER + ".";
            return inUse ? "File missing, so Cadence uses Distilled. " + where : "Not installed. " + where;
        }
        if (s == Status.ODD_SIZE) {
            return "This file is not the size we released. If it fails to load, Soprano tells you and uses Distilled.";
        }
        if (inUse) {
            return cadenceOn() ? "In use." : "Selected. Used once Cadence is on.";
        }
        return e.included() ? "Click or press Enter to use it." : "Installed. Click or press Enter to use it.";
    }

    private static int statusColor(Status s) {
        return switch (s) {
            case MISSING, ODD_SIZE -> YELLOW;
            default -> GREEN;
        };
    }

    // "Speed: about 2-3 ms per decision", label white and the rest grey, wrapped as one sentence
    private int fact(GuiGraphicsExtractor g, String label, String value, int x, int y, int w) {
        Component c = Component.literal(label + ": ").withColor(WHITE & 0xFFFFFF)
                .append(Component.literal(value).withColor(GREY & 0xFFFFFF));
        return block(g, font.split(c, Math.max(20, w)), x, y, WHITE) + 2;
    }

    // all of it or none of it. once one block is skipped the rest are too, so the card never reads out of order
    private int block(GuiGraphicsExtractor g, List<FormattedCharSequence> lines, int x, int y, int color) {
        if (y + lines.size() * (font.lineHeight + 1) - 1 > cardBottom) {
            return cardBottom + 1;
        }
        for (FormattedCharSequence l : lines) {
            g.text(font, l, x, y, color);
            y += font.lineHeight + 1;
        }
        return y;
    }

    private int line(GuiGraphicsExtractor g, String text, int x, int y, int color) {
        g.text(font, text, x, y, color);
        return y + font.lineHeight + 1;
    }

    private int wrap(GuiGraphicsExtractor g, String text, int x, int y, int w, int color) {
        return block(g, font.split(Component.literal(text), Math.max(20, w)), x, y, color);
    }

    private void drawNote(GuiGraphicsExtractor g) {
        String text = note;
        int color = noteColor;
        if (text == null) {
            text = cadenceOn() ? "Click a model to select it. Your choice is saved."
                    : "Cadence is off right now, so no model is in use.";
            color = cadenceOn() ? DIM : YELLOW;
        }
        g.text(font, fit(text, width - 2 * MARGIN), MARGIN, height - NOTE_Y + 1, color);
    }

    private String fit(String s, int w) {
        if (font.width(s) <= w) {
            return s;
        }
        return font.plainSubstrByWidth(s, Math.max(0, w - font.width("..."))) + "...";
    }

    // ----- rows

    private final class Row extends AbstractButton {

        final Entry entry;

        Row(Entry entry, int x, int y, int w) {
            super(x, y, w, ROW_H - 1, Component.literal(entry.name()));
            this.entry = entry;
        }

        @Override
        public void onPress(InputWithModifiers input) {
            Safe.run("model picker pick", () -> pick(this));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
            Status s = scan.get(entry.choice());
            boolean usable = override == null && CadenceModelCatalog.usable(s);
            boolean current = override == null && entry == currentEntry();
            boolean lit = isHovered() || isFocused();
            int x = getX();
            int y = getY();
            int r = getRight();
            int b = y + getHeight();
            if (current) {
                g.fill(x, y, r, b, ROW_CURRENT);
                g.fill(x, y, x + 2, b, Theme.ACCENT);
            }
            if (lit) {
                g.fill(x, y, r, b, ROW_HOVER);
            }
            if (isFocused()) {
                g.outline(x, y, getWidth(), getHeight(), WHITE);
            }
            String tag;
            int tagColor;
            if (current) {
                tag = s == Status.MISSING ? "Missing" : cadenceOn() ? "In use" : "Selected";
                tagColor = s == Status.MISSING ? YELLOW : 0xFF8AB8FF;
            } else if (s == Status.MISSING) {
                tag = "Not installed";
                tagColor = DIM;
            } else if (s == Status.ODD_SIZE) {
                tag = "Check file";
                tagColor = YELLOW;
            } else if (entry.recommended()) {
                tag = "Built in";
                tagColor = GREY;
            } else {
                tag = "Installed";
                tagColor = GREY;
            }
            int tw = font.width(tag);
            int nameMax = getWidth() - 8 - tw - 6;
            g.text(font, fit(entry.name(), nameMax), x + 6, y + 2, usable ? WHITE : GREY);
            g.text(font, tag, r - 4 - tw, y + 2, tagColor);
            // "Recommended · Light · 15 MB" is wider than the row on a 320 screen, and recommended already means light
            String sub = entry.recommended() ? entry.memory() : entry.loadWord() + " · " + entry.memory();
            int sx = x + 6;
            if (entry.recommended()) {
                String rec = "Recommended · ";
                g.text(font, rec, sx, y + 11, GREEN, false);
                sx += font.width(rec);
            }
            g.text(font, sub, sx, y + 11, usable ? GREY : DIM, false);
        }

        // the narrator reads the row like the card would, short
        @Override
        protected void updateWidgetNarration(NarrationElementOutput out) {
            defaultButtonNarrationText(out);
        }

        @Override
        protected net.minecraft.network.chat.MutableComponent createNarrationMessage() {
            Status s = scan.get(entry.choice());
            String state = override != null ? "set by launch option"
                    : entry == currentEntry() ? (cadenceOn() ? "in use" : "selected, Cadence is off")
                    : CadenceModelCatalog.usable(s) ? "available" : "not installed";
            return Component.literal(entry.name() + ", " + entry.loadWord().toLowerCase(Locale.ROOT) + ", "
                    + entry.memory() + ", " + state + (entry.recommended() ? ", recommended" : ""));
        }
    }
}
