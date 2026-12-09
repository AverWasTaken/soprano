package baritone.utils;

import org.junit.Test;

import static org.junit.Assert.*;

// the spacing maths behind the ribbon's arrows and the ghost's dashes. no game needed, and it must stay that way: the
// class has no minecraft in it at all
public class PathMarksTest {

    @Test
    public void phaseStaysInsideOneSpacing() {
        double sp = PathMarks.CHEVRON_SPACING;
        for (long n : new long[]{0L, 1L, 123_456_789L, 914_285_713L, Long.MAX_VALUE, -5_000_000_000L, Long.MIN_VALUE + 7}) {
            double p = PathMarks.chevronPhase(n, sp, PathMarks.CHEVRON_SPEED);
            assertFalse(Double.isNaN(p));
            assertTrue(n + " -> " + p, p >= 0 && p < sp);
        }
        assertEquals(0, PathMarks.chevronPhase(42, 0, 3.5), 0);
        assertEquals(0, PathMarks.chevronPhase(42, 3.2, 0), 0);
    }

    @Test
    public void phaseMovesForwardAtTheRightSpeed() {
        double sp = PathMarks.CHEVRON_SPACING;
        long quarterSecond = 250_000_000L;
        double a = PathMarks.chevronPhase(0, sp, PathMarks.CHEVRON_SPEED);
        double b = PathMarks.chevronPhase(quarterSecond, sp, PathMarks.CHEVRON_SPEED);
        assertEquals(PathMarks.CHEVRON_SPEED * 0.25, b - a, 1e-6);
    }

    @Test
    public void chevronsAreEvenlySpacedAndStartAtOrAfterFrom() {
        double sp = PathMarks.CHEVRON_SPACING;
        for (double phase : new double[]{0, 0.7, 1.6, 3.19}) {
            for (double from : new double[]{-4.2, 0, 0.6, 3.2, 17.33, 1000.05}) {
                double first = PathMarks.firstChevron(from, sp, phase);
                assertFalse(Double.isNaN(first));
                assertTrue(first >= from - 1e-9);
                assertTrue("not the first one", first - sp < from);
                // lands on the phase grid
                double k = (first - phase) / sp;
                assertEquals(Math.rint(k), k, 1e-6);
                double prev = first;
                for (int i = 0; i < 50; i++) {
                    double next = prev + sp;
                    assertTrue(next > prev);
                    assertEquals(sp, next - prev, 1e-9);
                    prev = next;
                }
            }
        }
        assertTrue(Double.isNaN(PathMarks.firstChevron(1, 0, 0)));
    }

    @Test
    public void dashesCutTheRangeIntoOnAndOff() {
        double on = PathMarks.DASH_ON;
        double off = PathMarks.DASH_OFF;
        double[] out = new double[16];
        // one whole period: one dash at the start
        int n = PathMarks.dashes(0, on + off, on, off, out);
        assertEquals(1, n);
        assertEquals(0, out[0], 1e-12);
        assertEquals(on, out[1], 1e-12);
        // starting inside a gap: nothing until the next dash
        n = PathMarks.dashes(on + 0.1, on + off - 0.01, on, off, out);
        assertEquals(0, n);
        // straddling two dashes
        double p = on + off;
        n = PathMarks.dashes(0.5, p + 0.3, on, off, out);
        assertEquals(2, n);
        assertEquals(0.5, out[0], 1e-12);
        assertEquals(on, out[1], 1e-12);
        assertEquals(p, out[2], 1e-12);
        assertEquals(p + 0.3, out[3], 1e-12);
        // empty and backwards ranges
        assertEquals(0, PathMarks.dashes(2, 2, on, off, out));
        assertEquals(0, PathMarks.dashes(3, 2, on, off, out));
        assertEquals(0, PathMarks.dashes(0, 1, on, off, new double[1]));
    }

    @Test
    public void dashesOverALongPathAreMonotonicAndCoverTheRightShare() {
        double on = PathMarks.DASH_ON;
        double off = PathMarks.DASH_OFF;
        double[] out = new double[16];
        double covered = 0;
        double last = -1;
        // walk it in ribbon sized steps, the way PathRibbon does, with an arc offset like a next path gets
        double start = 37.123;
        double step = 0.37;
        int steps = 4000;
        for (int i = 0; i < steps; i++) {
            double a0 = start + i * step;
            double a1 = a0 + step;
            int n = PathMarks.dashes(a0, a1, on, off, out);
            for (int d = 0; d < n; d++) {
                double s = out[d * 2];
                double e = out[d * 2 + 1];
                assertFalse(Double.isNaN(s) || Double.isNaN(e));
                assertTrue(s >= a0 - 1e-9 && e <= a1 + 1e-9);
                assertTrue(e > s);
                assertTrue("out of order", s >= last - 1e-9);
                last = e;
                covered += e - s;
            }
        }
        double share = covered / (steps * step);
        assertEquals(on / (on + off), share, 0.01);
    }

    @Test
    public void dashesAreAnchoredToThePathNotToTheRange() {
        double on = PathMarks.DASH_ON;
        double off = PathMarks.DASH_OFF;
        double[] a = new double[16];
        double[] b = new double[16];
        // the same stretch, measured as one range or as two halves, cuts at the same places
        int n = PathMarks.dashes(10, 12, on, off, a);
        int n1 = PathMarks.dashes(10, 11, on, off, b);
        double[] c = new double[16];
        int n2 = PathMarks.dashes(11, 12, on, off, c);
        double total = 0;
        for (int i = 0; i < n; i++) {
            total += a[i * 2 + 1] - a[i * 2];
        }
        double halves = 0;
        for (int i = 0; i < n1; i++) {
            halves += b[i * 2 + 1] - b[i * 2];
        }
        for (int i = 0; i < n2; i++) {
            halves += c[i * 2 + 1] - c[i * 2];
        }
        assertEquals(total, halves, 1e-9);
    }
}
