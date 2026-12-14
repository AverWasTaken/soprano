package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.model.CadenceModelCatalog;
import adris.altoclef.ui.gui.model.CadenceModelCatalog.Entry;
import adris.altoclef.ui.gui.model.CadenceModelCatalog.Status;
import baritone.Baritone;
import baritone.api.Settings.CadenceModelChoice;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

// "Movement model: Distilled >" in the vanilla title screen's bottom left, one click from the picker. TitleMenu draws
// its own in the kit's font on our title, this is the one for when that's off or broke. an AbstractButton and not a
// Button so a TitleMenu that comes back later never mistakes it for vanilla's and gives it a dock tile. vanilla font,
// same reason as MenuSwitchWidget: this has to work when the atlases never showed up
public final class CadenceModelChip extends AbstractButton {

    private static final int H = 12;
    private static final int PAD = 4;
    private static final int CHEVRON = 6;
    private static final int FILL = 0x66000000;
    private static final int FILL_LIT = 0x99000000;
    private static final int EDGE = 0x38FFFFFF;
    private static final int YELLOW = 0xFFF2C94C;

    private final Minecraft mc = Minecraft.getInstance();
    private final Font font = mc.font;
    private final String override = override();
    // stat'd once when the title builds this, never per frame. the title rebuilds us on every open and resize, so
    // coming back from the picker or dropping a file in and reopening both get a fresh look
    private final Map<CadenceModelChoice, Status> scan = scan();
    private boolean compact;

    // Start just above the version line and resolve collisions after layout.
    public CadenceModelChip(Screen screen) {
        super(2, screen.height - 10 - 2 - H, 1, H, Component.literal("Movement model"));
        setWidth(widthFor(label()));
    }

    private static Path gameDir() {
        try {
            return Minecraft.getInstance().gameDirectory.toPath();
        } catch (Throwable t) {
            return null;
        }
    }

    // The shortest vanilla title can put Options in the version row.
    // Try a shorter label, then move into the first free space above it.
    public void fitAround(List<? extends GuiEventListener> others) {
        if (clearAt(others, getY())) return;
        compact = true;
        setWidth(widthFor(label()));
        for (int y = getY(); y >= 2; y--) {
            if (clearAt(others, y)) {
                setY(y);
                return;
            }
        }
    }

    private boolean clearAt(List<? extends GuiEventListener> others, int y) {
        for (GuiEventListener other : others) {
            if (other != this && other instanceof AbstractWidget o && o.visible
                    && o.getX() < getRight() + 2 && o.getRight() > getX() - 2
                    && o.getY() < y + getHeight() + 2 && o.getY() + o.getHeight() > y - 2) {
                return false;
            }
        }
        return true;
    }

    private int widthFor(String label) {
        return PAD + font.width(label) + PAD + CHEVRON + PAD;
    }

    private String label() {
        return (compact ? "Model: " : "Movement model: ") + modelPart(scan, override);
    }

    // the part after "Movement model: ", shared with TitleMenu's own chip. setting reads only, fine per frame
    static String modelPart(Map<CadenceModelChoice, Status> scan, String override) {
        if (override != null) {
            return "custom file";
        }
        try {
            if (!Baritone.settings().cadenceMovement.value) {
                return "Cadence off";
            }
            CadenceModelChoice choice = Baritone.settings().cadenceModel.value;
            Entry wanted = CadenceModelCatalog.entryFor(choice);
            Entry real = CadenceModelCatalog.effective(choice, scan);
            // a picked model whose file went away loads Distilled, say so instead of naming the one that isn't there
            return real == wanted ? real.name() : real.name() + " (" + wanted.name() + " missing)";
        } catch (Throwable t) {
            return "Distilled";
        }
    }

    static boolean warn(Map<CadenceModelChoice, Status> scan, String override) {
        try {
            CadenceModelChoice choice = Baritone.settings().cadenceModel.value;
            return override == null && CadenceModelCatalog.effective(choice, scan) != CadenceModelCatalog.entryFor(choice);
        } catch (Throwable t) {
            return false;
        }
    }

    static String override() {
        return CadenceModelCatalog.overrideName(System.getProperty(CadenceModelCatalog.OVERRIDE_PROPERTY));
    }

    static Map<CadenceModelChoice, Status> scan() {
        return CadenceModelCatalog.scan(gameDir());
    }

    // the picker over whatever screen is up, the title screen in practice. back and esc come back to it
    static void open() {
        try {
            Minecraft mc = Minecraft.getInstance();
            mc.gui.setScreen(new CadenceModelScreen(mc.gui.screen()));
        } catch (Throwable t) {
            Safe.report("model picker open", t);
        }
    }

    @Override
    public void onPress(InputWithModifiers input) {
        open();
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
        String label = label();
        int w = widthFor(label);
        if (w != getWidth()) {
            setWidth(w);
        }
        if (!label.equals(getMessage().getString())) {
            setMessage(Component.literal(label));
        }
        boolean lit = isHovered() || isFocused();
        int x = getX();
        int y = getY();
        int r = getRight();
        int b = y + getHeight();
        g.fill(x, y, r, b, Theme.fade(lit ? FILL_LIT : FILL, alpha));
        g.outline(x, y, getWidth(), getHeight(), Theme.fade(isFocused() ? 0xFFFFFFFF : EDGE, alpha));
        int color = Theme.fade(warn(scan, override) ? YELLOW : 0xFFFFFFFF, alpha);
        Component text = lit ? Component.literal(label).withStyle(ChatFormatting.UNDERLINE) : Component.literal(label);
        g.text(font, text, x + PAD, y + 2, color);
        // a little > drawn from pixels, the font's own looks like a less-than sign that lost an argument
        int cx = r - PAD - CHEVRON + 1;
        int cy = y + 3;
        for (int i = 0; i < 3; i++) {
            g.fill(cx + i, cy + i, cx + i + 2, cy + i + 1, color);
            g.fill(cx + i, cy + 5 - i, cx + i + 2, cy + 6 - i, color);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        defaultButtonNarrationText(out);
    }
}
