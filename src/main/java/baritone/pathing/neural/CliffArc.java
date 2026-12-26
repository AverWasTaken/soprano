/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/** Cardinal sprint launch from an ordinary flat lip. Distances start at the lip, not the runway. */
public record CliffArc(int landing, int ticks) {
    public static final int MIN = 5, MAX = 18;
    private static final Keys RUN = new Keys(1,0,false,true,false,0,0);
    private static final Keys JUMP = new Keys(1,0,true,true,false,0,0);
    private static final CliffArc[] ARCS = new CliffArc[MAX+1];

    private record Cliff(int depth) implements MotionWorld {
        @Override public Material at(int x, int y, int z) {
            return y < (z < 0 ? 0 : -depth) ? Material.STONE : Material.AIR;
        }
        @Override public void boxes(int x, int y, int z, BoxList out) {
            if (at(x,y,z)==Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
        }
    }

    static {
        // Build once, never simulate each A* node. Leave half a block
        // of reach in reserve for launch phase and the final aim change.
        for (int h=MIN; h<=MAX; h++) {
            MotionSim sim = new MotionSim(new Cliff(h));
            Body b = launch(-0.15,0.153);
            sim.reset(b);
            sim.step(JUMP);
            int ticks = 1;
            while (!b.ground && ticks < 40) {
                sim.step(RUN);
                ticks++;
            }
            if (b.ground && b.y == -h) ARCS[h] = new CliffArc((int)Math.floor(b.z-0.5), ticks);
        }
    }

    public static CliffArc forDrop(int depth) {
        return depth < MIN || depth > MAX ? null : ARCS[depth];
    }

    private static Body launch(double start, double speed) {
        Body b = new Body();
        b.ground = b.sprint = b.previousForward = true;
        b.x = 0.5;
        b.z = start;
        b.vz = speed;
        b.vy = -0.0784;
        return b;
    }

    /**
     * Recheck at takeoff. Coast into the pour, allowing a real change of view without steering away.
     * Returns the tick to let go of the keys, or -1 if no choice lands on the block with time to pour.
     */
    public int release(int depth, double start, double speed) {
        MotionSim sim = new MotionSim(new Cliff(depth));
        int best = -1;
        double bestMiss = 0.34;
        for (int release=ticks-3; release>=ticks-13; release--) {
            Body b = launch(start,speed);
            sim.reset(b);
            sim.step(JUMP);
            int pourTicks = 0;
            for (int t=1; t<ticks; t++) {
                if (b.vy<0 && Math.hypot(landing+0.5-b.z, b.y+depth+1.62)<4.45) pourTicks++;
                sim.step(t<release ? RUN : Keys.NONE);
            }
            double miss = b.z-landing-0.5;
            if (b.ground && b.y == -depth && pourTicks >= 2 && Math.abs(miss)<bestMiss) {
                bestMiss = Math.abs(miss);
                best = release;
            }
            if (miss<0) break; // letting go even earlier only lands shorter
        }
        return best;
    }
}
