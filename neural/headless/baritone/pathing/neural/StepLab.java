/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** Search the actual Java physics for supervision, then evaluate the exported student on new starts. */
public final class StepLab {
    public static void main(String[] args) throws Exception {
        boolean water = args.length == 3 && args[2].equals("water");
        if (args.length != 2 && !water || !(args[0].equals("train") || args[0].equals("test")))
            throw new IllegalArgumentException("steps train <examples.tsv> [water] or steps test <model.bin> [water]");
        boolean train = args[0].equals("train");
        Random random = new Random(train ? 264211 : 264212);
        Path file = Path.of(args[1]);
        CadenceModel.Session actor = null;
        if (!train) {
            try (var data = Files.newInputStream(file)) {
                actor = (water ? CadenceModel.readWaterExit(data) : CadenceModel.readStep(data)).new Session();
            }
        }
        int n = train ? 8192 : 2048, possible = 0, finished = 0, immediate = 0;
        double regret = 0;
        StepPlan plan = new StepPlan();
        WaterExit exit = new WaterExit();
        int improved = 0;
        double saved = 0;
        try (BufferedWriter out = train ? Files.newBufferedWriter(file) : null) {
            for (int row=0; row<n; row++) {
                double d = water ? 0.8 + 0.8*random.nextDouble() : 2.55 + 1.95*random.nextDouble();
                double speed = water ? 0.18 + 0.14*random.nextDouble() : -0.04 + 0.36*random.nextDouble();
                int best = -1;
                double score = Double.POSITIVE_INFINITY;
                for (int action=0; action<StepPlan.ACTIONS; action++) {
                    double cost = water ? exit.score(d,speed,action) : plan.score(d,speed,action);
                    if (action == 0 && Double.isFinite(cost)) immediate++;
                    if (cost < score) { score=cost; best=action; }
                }
                if (best == -1) continue;
                possible++;
                if (train) {
                    float[] obs = water ? WaterExit.observation(d,speed) : StepPlan.observation(d,speed);
                    out.write(obs[0]+"\t"+obs[1]+"\t"+best+"\n");
                } else {
                    int action = water ? exit.choose(actor,d,speed) : plan.choose(actor,d,speed);
                    if (action < 0) continue;
                    double actual = water ? exit.score(d,speed,action) : plan.score(d,speed,action);
                    if (water && action != 0) {
                        improved++;
                        saved += exit.score(d,speed,0) - actual;
                    }
                    if (!Double.isFinite(actual)) throw new AssertionError("unverified step");
                    regret += actual-score;
                    finished++;
                }
            }
        }
        System.out.println("starts="+n+" solvable="+possible+" immediate="+immediate);
        if (possible < n*0.75) throw new AssertionError("course coverage");
        if (!train) {
            System.out.println("verified="+finished+" mean score gap="+regret/finished);
            if (water) System.out.println("improved="+improved+" mean score saved="+saved/finished);
            if (water && improved < finished/2) throw new AssertionError("no useful exit improvement");
            if (finished < possible*0.98 || regret/finished > 0.5) throw new AssertionError("student quality");
        }
    }
}
