package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.hud.WelcomeCard;
import adris.altoclef.ui.gui.kit.AwtFonts;
import adris.altoclef.ui.gui.kit.GlyphAtlas;
import adris.altoclef.ui.gui.kit.Theme;
import adris.altoclef.ui.gui.kit.Widget;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class WelcomeHudTest {

    @Test
    public void instructionsFollowTheCurrentBindAndChatSettings() {
        assertTrue(WelcomeHud.menuHint("Left Alt", "!").contains("Left Alt"));
        assertTrue(WelcomeHud.menuHint(null, "!").contains("!gui"));
        assertTrue(WelcomeHud.menuHint(null, null).contains("Get items"));
        assertTrue(WelcomeHud.commandHint("!").contains("!pause"));
        assertTrue(WelcomeHud.commandHint("!").contains("!stop"));
        assertFalse(WelcomeHud.commandHint(null).contains("#"));
    }

    @Test
    public void onlyClickingAChoiceAppliesIt() throws Exception {
        for (int guiScale : List.of(1, 2, 4)) {
            Theme theme = new Theme(WelcomeHud.scale(1280, 720, guiScale), new GlyphAtlas(AwtFonts.load()));
            List<String> actions = new ArrayList<>();
            WelcomeCard card = new WelcomeCard(theme, () -> actions.add("dismiss"), actions::add,
                    profile -> actions.add(profile.name()));
            card.setBounds(32, 24, theme.px(WelcomeCard.WIDTH), theme.px(WelcomeCard.HEIGHT));
            assertTrue(actions.isEmpty());
            click(card, 1);
            click(card, 2);
            click(card, 3);
            assertEquals(List.of("get", "goto"), actions);
            click(card, 4);
            click(card, 0);
            assertEquals(List.of("get", "goto", "Speedrunner", "dismiss"), actions);
        }
    }

    private static void click(WelcomeCard card, int index) {
        Widget button = card.children().get(index);
        float x = button.x() + button.w() / 2f;
        float y = button.y() + button.h() / 2f;
        assertTrue(card.mouseDown(x, y, 0, 0));
        assertTrue(card.mouseUp(x, y, 0, 0));
    }
}
