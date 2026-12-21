/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;

/** Compare a policy with an exhaustive search on disjoint starts per terrain family. */
public final class StairLab {
    private static final String[] NAMES={"long","short","vault","stone","cap","both",
            "shortStone","shortCap","shortBoth","rock9","grassVault","grassStair","linked"};

    public static void main(String[] args) throws Exception {
        boolean refine=args.length==3 && args[0].equals("refine");
        if (!refine && (args.length!=2 || !(args[0].equals("train") || args[0].equals("test"))))
            throw new IllegalArgumentException("stairs train <examples.tsv>, refine <new.tsv> <model.bin>, or test <model.bin>");
        boolean train=args[0].equals("train");
        Random random=new Random(train ? 264231 : refine ? 264233 : Long.getLong("stairs.seed",264232));
        Path file=Path.of(args[1]);
        CadenceModel.Session actor=null;
        if (!train) {
            try (var data=Files.newInputStream(refine ? Path.of(args[2]) : file)) {
                actor=CadenceModel.readStair(data).new Session();
            }
        }
        int n=train ? 3072 : refine ? 4096 : 768;
        StairPlan plan=new StairPlan();
        boolean failed=false;
        try (var out=train || refine ? Files.newBufferedWriter(file) : null) {
            for (int kind=0; kind<NAMES.length; kind++) {
                // Keep the nine-cell rock combinations for evaluation only.
                if (kind==9 && (train || refine)) continue;
                int possible=0, finished=0, top=0;
                double regret=0;
                var placements=new HashSet<Integer>();
                for (int row=0; row<n; row++) {
                    int rise=kind==2 || kind==10 || kind==12 && row%2==0 ? 2 : 3;
                    int length=switch(kind) {
                        case 1 -> 8+random.nextInt(2);
                        case 6,7,8 -> 8;
                        case 9 -> 9;
                        case 2,10 -> 5+random.nextInt(3);
                        case 12 -> rise==2 ? 7 : 10;
                        default -> 10;
                    };
                    int inset=length<3*rise ? 1 : 0;
                    int rocks=0;
                    if (kind==3 || kind==5 || kind==6 || kind==8) rocks|=1<<(6+random.nextInt(2)-inset);
                    if (kind==4 || kind==5 || kind==7 || kind==8) rocks|=1<<(3+random.nextInt(2)-inset);
                    // On the shortest course the first support is only
                    // three cells away. Include starts from rest and the
                    // full random distribution of run-in speeds above.
                    if (kind==8 && row%2==0) rocks=(1<<5)|(1<<2);
                    if (kind==9) {
                        // Sample a valid layout before masking either support.
                        // Gaps 6 and 4 together are too close for A* to offer.
                        int first=6+random.nextInt(2);
                        int second=first==6 ? 3 : 3+random.nextInt(2);
                        if (row%3!=0) rocks|=1<<first;
                        if (row%3!=1) rocks|=1<<second;
                    }
                    int plants=switch(kind) {
                        case 10 -> 1<<(2+random.nextInt(3));
                        case 11 -> 1<<(3+random.nextInt(5));
                        default -> 0;
                    };
                    var terrain=new StairPlan.Terrain(rise,inset,rocks,plants);
                    double d=length-1.1+1.2*random.nextDouble();
                    double speed=row%5==0 ? 0 : row%5==1 ? 0.15 : 0.32*random.nextDouble();
                    if (kind==12) speed=.27+.045*random.nextDouble();
                    int best=-1;
                    double score=Double.POSITIVE_INFINITY;
                    for (int action=0; action<StairPlan.ACTIONS; action++) {
                        double cost=plan.score(terrain,d,speed,action);
                        if (cost<score) { score=cost; best=action; }
                    }
                    if (best<0) continue;
                    possible++;
                    if (train || refine) {
                        int predicted=refine ? plan.choose(actor,terrain,d,speed) : best;
                        int copies=predicted<0 ? 8 : predicted!=best ? 3 : 1;
                        for (int i=0; i<copies; i++) {
                            for (float value : terrain.observation(d,speed)) out.write(value+"\t");
                            out.write(best+"\n");
                        }
                    } else {
                        int action=plan.choose(actor,terrain,d,speed);
                        if (action<0) continue;
                        double actual=plan.score(terrain,d,speed,action);
                        if (!Double.isFinite(actual)) throw new AssertionError("unverified climb");
                        if (action==best) top++;
                        placements.add(10*StairPlan.single(action)+StairPlan.pair(action));
                        regret+=actual-score;
                        finished++;
                    }
                }
                System.out.printf("%s starts=%d solvable=%d",NAMES[kind],n,possible);
                if (!train && !refine) System.out.printf(" verified=%d optimal=%d gap=%.4f layouts=%s",
                        finished,top,regret/finished,placements);
                System.out.println();
                if (possible<n*0.35 || !train && !refine && (finished<possible*0.97 || regret/finished>0.5)) failed=true;
            }
        }
        if (failed) throw new AssertionError("coverage");
    }
}
