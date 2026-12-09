/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

// where the ribbon's marks go along the path, in blocks of arc length from the start of the path. no minecraft in here,
// so the spacing maths runs in a plain unit test. PathRibbon turns these numbers into quads
final class PathMarks {

    // the arrows: one every this many blocks, sliding toward the goal at this many blocks a second
    static final double CHEVRON_SPACING = 3.2;
    static final double CHEVRON_SPEED = 3.5;

    // the ghost behind walls: this much line, then this much gap, over and over. anchored to the start of the path so
    // the dashes stay put on the ground while you walk instead of crawling along with you
    static final double DASH_ON = 0.85;
    static final double DASH_OFF = 0.65;

    private PathMarks() {}

    // how far into one spacing the arrows have slid by now, 0 up to (not including) spacing. wrapped to one cycle, so
    // a week of uptime doesn't turn the doubles crunchy
    static double chevronPhase(long nanos, double spacing, double speed) {
        if (!(spacing > 0) || !(speed > 0)) {
            return 0;
        }
        long cycle = (long) (spacing / speed * 1.0E9);
        if (cycle <= 0) {
            return 0;
        }
        double phase = (double) Math.floorMod(nanos, cycle) / cycle * spacing;
        return phase >= spacing ? 0 : phase;
    }

    // the arrows sit at phase + k * spacing for every whole k. this is the first of those at or after from
    static double firstChevron(double from, double spacing, double phase) {
        if (!(spacing > 0)) {
            return Double.NaN;
        }
        double k = Math.ceil((from - phase) / spacing);
        double at = phase + k * spacing;
        // ceil on a value a hair under a whole number can land one spacing early
        return at < from ? at + spacing : at;
    }

    // the bits of [a0, a1] that fall on a dash, where dash k covers [k * (on + off), k * (on + off) + on). writes them
    // as start, end pairs into out and returns how many pairs it wrote (never more than out holds)
    static int dashes(double a0, double a1, double on, double off, double[] out) {
        double period = on + off;
        if (!(a1 > a0) || !(on > 0) || !(period > 0) || out.length < 2) {
            return 0;
        }
        int n = 0;
        double k = Math.floor(a0 / period);
        for (double start = k * period; start < a1 && n * 2 + 1 < out.length; start += period) {
            double s = Math.max(start, a0);
            double e = Math.min(start + on, a1);
            if (e > s) {
                out[n * 2] = s;
                out[n * 2 + 1] = e;
                n++;
            }
        }
        return n;
    }
}
