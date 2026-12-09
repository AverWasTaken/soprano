package adris.altoclef.ui.gui.kit;

import org.junit.Test;

import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;

import static org.junit.Assert.*;

public class WheelMathTest {

    private static final double DZ = 46;

    @Test
    public void twelveOClockIsSliceZeroAndTheRestGoClockwise() {
        double r = 100;
        // screen y grows down, so "up" is negative y
        assertEquals(0, WheelMath.sliceAt(0, -r, DZ));
        assertEquals(1, WheelMath.sliceAt(r, -r, DZ));
        assertEquals(2, WheelMath.sliceAt(r, 0, DZ));
        assertEquals(3, WheelMath.sliceAt(r, r, DZ));
        assertEquals(4, WheelMath.sliceAt(0, r, DZ));
        assertEquals(5, WheelMath.sliceAt(-r, r, DZ));
        assertEquals(6, WheelMath.sliceAt(-r, 0, DZ));
        assertEquals(7, WheelMath.sliceAt(-r, -r, DZ));
    }

    @Test
    public void sliceZeroWrapsAcrossTwelveOClock() {
        double r = 120;
        for (double deg : new double[]{-22.0, -10.0, -0.1, 0.0, 0.1, 10.0, 22.0}) {
            double a = Math.toRadians(deg - 90);
            assertEquals("at " + deg, 0, WheelMath.sliceAt(Math.cos(a) * r, Math.sin(a) * r, DZ));
        }
        // just past the half slice either side
        double right = Math.toRadians(23 - 90);
        double left = Math.toRadians(-23 - 90);
        assertEquals(1, WheelMath.sliceAt(Math.cos(right) * r, Math.sin(right) * r, DZ));
        assertEquals(7, WheelMath.sliceAt(Math.cos(left) * r, Math.sin(left) * r, DZ));
    }

    @Test
    public void everyAngleLandsOnTheSliceWhoseBisectorIsNearest() {
        for (int deg = 0; deg < 360; deg++) {
            double a = Math.toRadians(deg + 0.5);
            int got = WheelMath.sliceAt(Math.cos(a) * 200, Math.sin(a) * 200, DZ);
            assertTrue(got >= 0 && got < WheelMath.SLICES);
            double diff = Math.abs(Math.IEEEremainder(Math.toDegrees(a) - Math.toDegrees(WheelMath.bisector(got)), 360));
            assertTrue("deg " + deg + " went to " + got, diff <= WheelMath.SLICE_DEG / 2 + 1e-9);
        }
    }

    @Test
    public void deadZoneCancels() {
        assertEquals(-1, WheelMath.sliceAt(0, 0, DZ));
        assertEquals(-1, WheelMath.sliceAt(30, -30, DZ));
        assertEquals(-1, WheelMath.sliceAt(0, -46, DZ));
        assertEquals(0, WheelMath.sliceAt(0, -47, DZ));
        assertEquals(-1, WheelMath.sliceAt(Double.NaN, 5, DZ));
        // far outside the wheel still points at a slice
        assertEquals(2, WheelMath.sliceAt(5000, 1, DZ));
    }

    @Test
    public void digitsOneToEightPickSlicesZeroToSeven() {
        for (int i = 0; i < 8; i++) {
            assertEquals(i, WheelMath.hotkeySlice(49 + i));
            assertEquals(i, WheelMath.hotkeySlice(321 + i));
        }
        assertEquals(-1, WheelMath.hotkeySlice(48)); // 0
        assertEquals(-1, WheelMath.hotkeySlice(57)); // 9
        assertEquals(-1, WheelMath.hotkeySlice(320)); // keypad 0
        assertEquals(-1, WheelMath.hotkeySlice(329)); // keypad 9
        assertEquals(-1, WheelMath.hotkeySlice(Keys.ESCAPE));
        assertEquals(-1, WheelMath.hotkeySlice(-1));
    }

    @Test
    public void bisectorsPointWhereTheSlicesAre() {
        assertEquals(0f, WheelMath.dirX(0), 1e-6f);
        assertEquals(-1f, WheelMath.dirY(0), 1e-6f);
        assertEquals(1f, WheelMath.dirX(2), 1e-6f);
        assertEquals(-1f, WheelMath.dirX(6), 1e-6f);
        for (int i = 0; i < 8; i++) {
            assertEquals(i, WheelMath.sliceAt(WheelMath.dirX(i) * 100, WheelMath.dirY(i) * 100, DZ));
        }
    }

    @Test
    public void wedgesTileTheRingWithoutOverlapping() {
        float outer = 148, inner = 58, gap = 4;
        Area[] w = new Area[8];
        for (int i = 0; i < 8; i++) {
            w[i] = WheelArt.wedge(i, outer, inner, gap);
            assertFalse(w[i].isEmpty());
            // the slice's own middle is inside it
            float mid = (outer + inner) / 2;
            assertTrue("slice " + i, w[i].contains(WheelMath.dirX(i) * mid, WheelMath.dirY(i) * mid));
            // and nothing pokes into the hole or past the rim
            Rectangle2D b = w[i].getBounds2D();
            assertTrue(b.getMinX() >= -outer - 1 && b.getMaxX() <= outer + 1);
        }
        for (int i = 0; i < 8; i++) {
            Area overlap = new Area(w[i]);
            overlap.intersect(w[(i + 1) % 8]);
            assertTrue("slices " + i + " and " + (i + 1) % 8 + " overlap", overlap.isEmpty());
        }
    }

    @Test
    public void bakedMasksHaveInkAndStayWhite() {
        WheelArt art = new WheelArt(1f);
        for (int i = 0; i < 8; i++) {
            for (WheelArt.Mask m : new WheelArt.Mask[]{art.fill[i], art.edge[i], art.halo[i]}) {
                int ink = 0;
                for (int px : m.image.pixels()) {
                    assertEquals(0x00FFFFFF, px & 0x00FFFFFF);
                    if ((px >>> 24) > 128) {
                        ink++;
                    }
                }
                assertTrue("slice " + i + " has no ink", ink > 20);
            }
        }
        assertTrue(art.hub.image.width() >= 104 && art.hub.image.width() <= 112);
        // the hub mask is centred on the wheel
        assertEquals(-art.hub.image.width() / 2.0, art.hub.x, 2.0);
    }
}
