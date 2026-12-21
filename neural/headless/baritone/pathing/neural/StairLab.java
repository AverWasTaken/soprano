/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;

/** Distil the fastest safe running trajectories, with disjoint evaluation starts. */
public final class StairLab {
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !(args[0].equals("train") || args[0].equals("test")))
            throw new IllegalArgumentException("stairs train <examples.tsv> or stairs test <model.bin>");
        boolean train = args[0].equals("train");
        Random random = new Random(train ? 264221 : 264222);
        Path file = Path.of(args[1]);
        CadenceModel.Session actor = null;
        if (!train) {
            try (var data = Files.newInputStream(file)) {
                actor = CadenceModel.readStair(data).new Session();
            }
        }
        int n = train ? 8192 : 2048, possible = 0, finished = 0;
        double regret = 0;
        var placements = new HashSet<Integer>();
        StairPlan plan = new StairPlan();
        try (var out = train ? Files.newBufferedWriter(file) : null) {
            for (int row=0; row<n; row++) {
                double distance = 8.8 + 1.6*random.nextDouble();
                double speed = -0.04 + 0.38*random.nextDouble();
                int best = -1;
                double score = Double.POSITIVE_INFINITY;
                for (int action=0; action<StairPlan.ACTIONS; action++) {
                    double cost = plan.score(distance,speed,action);
                    if (cost < score) { score=cost; best=action; }
                }
                if (best == -1) continue;
                possible++;
                if (train) {
                    for (float value : StairPlan.observation(distance,speed)) out.write(value+"\t");
                    out.write(best+"\n");
                } else {
                    int action = plan.choose(actor,distance,speed);
                    if (action < 0) continue;
                    double actual = plan.score(distance,speed,action);
                    if (!Double.isFinite(actual)) throw new AssertionError("unverified staircase");
                    placements.add(10*StairPlan.single(action)+StairPlan.pair(action));
                    regret += actual-score;
                    finished++;
                }
            }
        }
        System.out.println("starts="+n+" solvable="+possible);
        if (possible < n*0.90) throw new AssertionError("course coverage");
        if (!train) {
            System.out.println("verified="+finished+" mean score gap="+regret/finished+" layouts="+placements);
            if (finished < possible*0.98 || regret/finished > 0.5 || placements.size() < 2)
                throw new AssertionError("student quality");
        }
    }
}
