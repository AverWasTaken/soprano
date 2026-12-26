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
        boolean stack = args.length == 3 && args[2].equals("stack");
        if (args.length != 2 && !water && !stack || !(args[0].equals("train") || args[0].equals("test")))
            throw new IllegalArgumentException("steps train <examples.tsv> [water|stack] or steps test <model.bin> [water|stack]");
        boolean train = args[0].equals("train");
        Random random = new Random(train ? 264211 : 264212);
        Path file = Path.of(args[1]);
        CadenceModel.Session actor = null;
        if (!train) {
            try (var data = Files.newInputStream(file)) {
                actor = (stack ? CadenceModel.readStack(data) : water ? CadenceModel.readWaterExit(data)
                        : CadenceModel.readStep(data)).new Session();
            }
        }
        int n = train ? 8192 : 2048, possible = 0, finished = 0, immediate = 0;
        double regret = 0;
        StepPlan plan = new StepPlan();
        WaterExit exit = new WaterExit();
        StackPlan pillar = new StackPlan();
        int improved = 0, early = 0;
        int actions = stack ? StackPlan.ACTIONS : water ? WaterExit.ACTIONS : StepPlan.ACTIONS;
        double saved = 0;
        try (BufferedWriter out = train ? Files.newBufferedWriter(file) : null) {
            for (int row=0; row<n; row++) {
                double d = stack ? 0.3 + 2.7*random.nextDouble() : water ? 0.8 + 0.8*random.nextDouble() : 2.55 + 1.95*random.nextDouble();
                double speed = stack ? 0.32*random.nextDouble() : water ? 0.18 + 0.14*random.nextDouble() : -0.04 + 0.36*random.nextDouble();
                int rise = 3 + row%2;
                int best = -1;
                double score = Double.POSITIVE_INFINITY;
                double baseline = Double.POSITIVE_INFINITY;
                for (int action=0; action<actions; action++) {
                    double cost = stack ? pillar.score(d,speed,rise,action) : water ? exit.score(d,speed,action) : plan.score(d,speed,action);
                    if (StepPlan.offset(action)==1) baseline = Math.min(baseline,cost);
                    if (action == 0 && Double.isFinite(cost)) immediate++;
                    if (cost < score) { score=cost; best=action; }
                }
                if (best == -1) continue;
                possible++;
                if (train) {
                    float[] obs = stack ? StackPlan.observation(d,speed,rise) : water ? WaterExit.observation(d,speed) : StepPlan.observation(d,speed);
                    for (float value : obs) out.write(value+"\t");
                    out.write(best+"\n");
                } else {
                    int action = stack ? pillar.choose(actor,d,speed,rise) : water ? exit.choose(actor,d,speed) : plan.choose(actor,d,speed);
                    if (action < 0) continue;
                    double actual = stack ? pillar.score(d,speed,rise,action) : water ? exit.score(d,speed,action) : plan.score(d,speed,action);
                    if (!stack && !water && StepPlan.offset(action)==2) {
                        early++;
                        if (actual < baseline) improved++;
                    }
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
            if (!stack && !water) {
                System.out.println("floor placements="+early+" beat best wall placement="+improved);
                if (early==finished || improved==0) throw new AssertionError("placement choice collapsed");
            }
            if (finished < possible*0.98 || regret/finished > 0.5) throw new AssertionError("student quality");
        }
    }
}
