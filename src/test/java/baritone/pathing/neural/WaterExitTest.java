/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import org.junit.Test;

import static org.junit.Assert.*;

public class WaterExitTest {
    private final WaterExit exit = new WaterExit();

    private CadenceModel.Session load(String name) throws Exception {
        try (var file = getClass().getResourceAsStream("/assets/soprano/cadence/" + name + ".bin")) {
            return CadenceModel.readWaterExit(file).new Session();
        }
    }

    @Test
    public void straightStreamCarriesMomentumIntoTheNextBlock() throws Exception {
        // streamrise, 20261221-033102. First eligible tick is 80, dry
        // landing at 93, and the first forward block is reached at 96.
        double d = 288 - 286.6946711333298, v = 0.2720863785533142;
        var before = exit.cross(d, v, -1);
        assertNotNull(before);
        assertEquals(13, before.landing());
        assertEquals(.395, before.x(), .001);
        assertEquals(.095, before.speed(), .001);
        assertEquals(16, before.ticks());
        int stroke = exit.chooseStream(load("Cadence-3-Stream"), d, v);
        assertTrue(stroke >= 0);
        var after = exit.cross(d, v, stroke);
        assertNotNull(after);
        assertTrue(after.ticks() < before.ticks());
        assertTrue(after.speed() > before.speed());
    }

    @Test
    public void releaseTheStrokeAfterACorrectionOrStall() {
        assertTrue(WaterExit.atWall(-.3f, 0, .27, 0));
        assertFalse(WaterExit.atWall(-.38, 0, .27, 1));
        assertFalse(WaterExit.atWall(-.3f, -.1, .27, 1));
        assertFalse(WaterExit.atWall(-.3f, 0, 0, 1));
        assertFalse(WaterExit.atWall(-.3f, 0, .27, 7));
    }

    @Test
    public void stayWithOriginalControlsOutsideTheSwimWindow() throws Exception {
        var actor = load("Cadence-3-Stream");
        assertEquals(-1, exit.chooseStream(actor, .79, .25));
        assertEquals(-1, exit.chooseStream(actor, 1.61, .25));
        assertEquals(-1, exit.chooseStream(actor, 1.4, .17));
        assertEquals(-1, exit.chooseStream(actor, 1.4, .33));
        assertEquals(-1, exit.chooseStream(actor, 1.4, -.1));
    }

    @Test
    public void bucketClimbsKeepTheOriginalPickupStroke() throws Exception {
        var bucket = load("Cadence-2-Water");
        for (double[] start : new double[][]{{1.52091, .23760}, {1.57078, .25902}}) {
            int action = exit.choose(bucket, start[0], start[1]);
            assertEquals(19, action);
            assertTrue(Double.isFinite(exit.score(start[0], start[1], action)));
        }
    }
}
