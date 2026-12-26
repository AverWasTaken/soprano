package baritone.pathing.movement.movements;

import baritone.pathing.neural.CatchPolicy;
import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.*;

public class AutoClutchTest {
    @Test
    public void manualDropsAndSafeJumpsStayManual() {
        assertFalse(ClutchForecast.dangerous(3.99, 3, true));
        assertFalse(ClutchForecast.dangerous(5, 20, false));
        assertTrue(ClutchForecast.dangerous(5, 7, false));
        assertTrue(ClutchForecast.dangerous(22, 20, false));
        assertTrue(ClutchForecast.dangerous(6.2, 20, true));
    }

    @Test
    public void diagonalHitsChooseTheSupportAlongTheEdge() {
        double time = ClutchLedge.drift(.5, .27);
        assertEquals(1, Math.round(time * .39 * Math.sin(Math.toRadians(15))));
        assertEquals(-1, Math.round(time * .39 * Math.sin(Math.toRadians(-30))));
        assertEquals(2, Math.round(time * .39 * Math.sin(Math.toRadians(45))));
        assertTrue(ClutchLedge.drift(.1, -.25) < time);
    }

    @Test
    public void slabCanBlockAnOtherwiseSafeReturnToTheLip() {
        // The same jump can reach the full block but misses the slab on top of it.
        var lip = ClutchLedge.braking(.08, .92, .20, .3332);
        assertTrue(lip.overhang() < 0);
        assertEquals(1.7522, lip.apex(), .001);
        assertTrue(ClutchLedge.braking(.08, .42, .20, .3332).overhang() > 0);
        assertTrue(ClutchLedge.braking(.08, .42, .15, .3332).overhang() < 0);
    }

    @Test
    public void bundledPolicyUsesTheMeasuredTwoClickWindow() throws IOException {
        var policy = CatchPolicy.bundled();
        double x = .08, y = .50, vx = .39, vy = .27;
        int built = 0, cooldown = 0;
        boolean aiming = false;
        for (int tick = 0; tick < 16 && y > 0; ++tick) {
            if (aiming) {
                assertEquals(0, cooldown);
                assertTrue(x > built);
                built++;
                cooldown = 4;
            }
            cooldown = Math.max(0, cooldown - 1);
            int action = policy.act(x, y, vx, vy, built, 2 - built, cooldown, x + vx - .02548 > built && y + vy > 0);
            aiming = action == 2;
            vx -= action > 0 ? .02548 : 0;
            x += vx;
            vx *= .91;
            y += vy;
            vy = (vy - .08) * .98;
        }
        assertTrue(y <= 0);
        assertEquals(2, built);
        assertTrue(x < built + .30);
    }

    @Test
    public void lateAimKeepsBrakingWithoutSpendingAnUnusableFirstBlock() throws IOException {
        var policy = CatchPolicy.bundled();
        // Four ticks left above the lip. Aiming eats the first one.
        assertEquals(1, policy.act(.08, .50, .39, .05, 0, 2, 0, true));
        // Five ticks left. Normal clicks still fit exactly, longer spacing misses.
        assertEquals(2, policy.act(.08, .50, .39, .08, 0, 2, 0, true, 4));
        assertEquals(1, policy.act(.08, .50, .39, .08, 0, 2, 0, true, 5));
        // One block is enough here, so spacing between clicks is irrelevant.
        assertEquals(2, policy.act(.08, .50, .27, .05, 0, 1, 0, true, 7));
    }

    @Test
    public void modelCannotAuthorizeMissingAimsOrBlocks() throws IOException {
        var policy = CatchPolicy.bundled();
        assertNotEquals(2, policy.act(.08, .50, .39, .27, 0, 2, 0, false));
        assertNotEquals(2, policy.act(.08, .50, .39, .27, 0, 0, 0, true));
        assertNotEquals(2, policy.act(.08, .50, .39, .27, 0, 2, 1, true));
        assertEquals(0, policy.act(.08, -.1, .39, -.27, 0, 2, 0, true));
    }
}
