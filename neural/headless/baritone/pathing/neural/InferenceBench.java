/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;

/** Time single-player Java inference separately from the observation and physics. */
final class InferenceBench {
    public static void main(String[] args) throws IOException {
        int samples = args.length > 1 ? Integer.parseInt(args[1]) : 2000;
        if (samples < 100) throw new IllegalArgumentException("Use at least 100 samples");
        long start = System.nanoTime();
        var policy = Lab.load(args[0]);
        double loadMs = (System.nanoTime() - start) * 1e-6;
        Episode e = new Episode(372091, Course.Split.validation, 0);
        e.reset();
        long[] ns = new long[samples];
        long hash = 0;
        for (int i = -256; i < samples; i++) {
            start = System.nanoTime();
            Action action = policy.apply(e);
            long elapsed = System.nanoTime() - start;
            if (i >= 0) ns[i] = elapsed;
            hash = hash * 31 + action.ordinal();
            e.step(action);
            if (e.code != 0) e.reset();
        }
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT,
                "load %.2f ms, %d single-player decisions, p50 %.3f ms, p95 %.3f ms, p99 %.3f ms, hash %016x%n",
                loadMs, samples, ns[samples/2]*1e-6, ns[samples*95/100]*1e-6, ns[samples*99/100]*1e-6, hash);
    }
}
