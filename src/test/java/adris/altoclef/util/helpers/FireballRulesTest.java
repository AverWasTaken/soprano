package adris.altoclef.util.helpers;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FireballRulesTest {

    @Test
    public void hitBackWhenThereIsTime() {
        assertTrue(FireballRules.deflect(true, true, 12, false, false));
        assertTrue(FireballRules.deflect(true, true, FireballRules.TURN_TICKS, false, false));
    }

    @Test
    public void shieldWhenItIsAlreadyTooClose() {
        // first seen a tick out, no time to face the ghast: the old shield
        assertFalse(FireballRules.deflect(true, true, 1, false, false));
    }

    @Test
    public void inReachIsAlwaysASwing() {
        assertTrue(FireballRules.deflect(true, true, 0, true, false));
    }

    @Test
    public void onceChosenItStaysChosen() {
        // the ball got close while we turned, the shield would not be up in time and would block the swing
        assertTrue(FireballRules.deflect(true, true, 1, false, true));
    }

    @Test
    public void anArrowOrBusyHandsGetTheShield() {
        assertFalse(FireballRules.deflect(false, true, 12, false, false));
        assertFalse(FireballRules.deflect(true, false, 12, true, true));
    }
}
