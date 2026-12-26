/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** Distil straight, dry stream exits and compare the guarded policy to the live controller. */
public final class WaterExitLab {
    private static final double DEPTH = 288 - 286.6946711333298, SPEED = 0.2720863785533142;
    private final WaterExit exit = new WaterExit();

    private void examples(Path path) throws Exception {
        Random random = new Random(264301);
        try (BufferedWriter out = Files.newBufferedWriter(path)) {
            for (int i = 0; i < 8192; i++) {
                double d = 0.8 + random.nextDouble() * 0.8;
                double v = 0.18 + random.nextDouble() * 0.14;
                int best = -1;
                double time = Double.POSITIVE_INFINITY;
                for (int a = 0; a < WaterExit.ACTIONS; a++) {
                    var crossing = exit.cross(d, v, a);
                    if (crossing != null && crossing.time() < time) {
                        best = a;
                        time = crossing.time();
                    }
                }
                if (best < 0) continue;
                float[] obs = WaterExit.observation(d, v);
                out.write(obs[0] + "\t" + obs[1] + "\t" + best + "\n");
            }
        }
    }

    private void test(Path path) throws Exception {
        CadenceModel.Session actor;
        try (var data = Files.newInputStream(path)) {
            actor = CadenceModel.readWaterExit(data).new Session();
        }
        int action = exit.chooseStream(actor, DEPTH, SPEED);
        System.out.println("streamrise tick 80: " + exit.cross(DEPTH, SPEED, -1)
                + " -> " + action + " " + exit.cross(DEPTH, SPEED, action));
        Random random = new Random(264302);
        int count = 4096, faster = 0, safeOld = 0, safeNew = 0, used = 0, saved = 0;
        double vOld = 0, vNew = 0;
        int runSaved = 0, runSafe = 0, slips = 0, slower = 0;
        Random noise = new Random(264303);
        for (int i = 0; i < count; i++) {
            double d = 0.8 + random.nextDouble() * 0.8, v = 0.18 + random.nextDouble() * 0.14;
            var before = exit.cross(d, v, -1);
            int choice = exit.chooseStream(actor, d, v);
            var after = exit.cross(d, v, choice);
            if (before != null) safeOld++;
            if (after != null) safeNew++;
            if (choice >= 0) used++;
            if (before == null) continue;
            if (after == null || after.ticks() > before.ticks()) throw new AssertionError("regression");
            var full = exit.cross(d, v, 0);
            if (full != null) {
                runSafe++;
                runSaved += before.ticks() - full.ticks();
            }
            if (after.ticks() < before.ticks()) faster++;
            saved += before.ticks() - after.ticks();
            vOld += before.speed();
            vNew += after.speed();
            double perturbedD = d + (noise.nextDouble() - 0.5) * 0.04;
            double perturbedV = v + (noise.nextDouble() - 0.5) * 0.008;
            var base = exit.cross(perturbedD, perturbedV, -1);
            var replay = exit.cross(perturbedD, perturbedV, choice);
            if (base != null && replay == null) slips++;
            if (base != null && replay != null && replay.ticks() > base.ticks()) slower++;
        }
        System.out.printf("n=%d safe=%d->%d used=%d faster=%d saved=%d landing vx=%.5f->%.5f%n",
                count, safeOld, safeNew, used, faster, saved, vOld / safeOld, vNew / safeOld);
        System.out.printf("full sprint safe=%d saved=%d perturbed regressions unsafe=%d slower=%d%n",
                runSafe, runSaved, slips, slower);
        if (safeOld != count || safeNew != count || slips > 0 || slower > 0
                || saved <= runSaved || vNew <= vOld) throw new AssertionError("stream exit regression");
    }

    public static void main(String[] args) throws Exception {
        WaterExitLab lab = new WaterExitLab();
        switch (args[0]) {
            case "train" -> lab.examples(Path.of(args[1]));
            case "test" -> lab.test(Path.of(args[1]));
            case "inspect" -> {
                for (int a = -1; a < WaterExit.ACTIONS; a++)
                    System.out.println(a + " " + lab.exit.cross(DEPTH, SPEED, a));
            }
            default -> throw new IllegalArgumentException("train examples.tsv | test actor.bin | inspect");
        }
    }
}
