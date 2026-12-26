/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/**
 * A two-block wall in local coordinates. The front face is x=0, the player
 * runs along +X and places one block one or two cells before the wall. Use only after
 * checking the real floor, wall, clearance, item, reach and exit.
 */
public final class StepPlan implements MotionWorld {
    public static final int SCHEMA = 0x53545032, INPUTS = 2, ACTIONS = 48;
    private static final Keys RUN = new Keys(1,0,false,true,false,-90,0);
    private static final Keys JUMP = new Keys(1,0,true,true,false,-90,0);
    private static final Keys COAST = new Keys(0,0,false,false,false,-90,0);
    private final MotionSim sim = new MotionSim(this);
    private int support;

    @Override public Material at(int x, int y, int z) {
        return y < 0 || x >= 0 && y < 2 || support > 0 && x == -support && y == 0 && z == 0
                ? Material.STONE : Material.AIR;
    }

    @Override public boolean hasEffects() { return false; }

    @Override public void boxes(int x, int y, int z, BoxList out) {
        if (at(x,y,z) == Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }

    // A score ranks a run-up length and a brief release of forward after launch.
    public static int launch(int action) { return action % 8; }
    public static int offset(int action) { return 1 + action / 24; }
    public static boolean coast(int action, int tick) {
        int air = tick - launch(action);
        return air > 0 && air <= action % 24 / 8;
    }

    public static float[] observation(double distance, double speed) {
        return new float[]{(float)(distance-3.5), (float)(speed*6-0.75)};
    }

    /** Start on the floor. A placement must be reachable after takeoff, clear
     * of the player's box, and present in time to land. Check both early and
     * late clicks, including the landing after the second jump. */
    public double score(double distance, double speed, int action) {
        double first = trial(distance,speed,action,1);
        if (!Double.isFinite(first)) return first;
        return Math.max(first,trial(distance,speed,action,3));
    }

    private double trial(double distance, double speed, int action, int clickDelay) {
        support = 0;
        Body b = new Body();
        b.x = -distance;
        b.z = 0.5;
        b.vx = speed;
        b.ground = true;
        sim.reset(b);
        int takeoff = launch(action);
        boolean second = false;
        int contacts = 0;
        for (int t=0; t<32; t++) {
            if (t == takeoff + clickDelay) {
                int target = offset(action);
                boolean wall = target == 1;
                double reach = wall ? Math.hypot(b.x,b.y+1.4) : Math.hypot(b.x+target-0.5,b.y+1.62);
                if (b.ground || b.x > -target-0.31 && b.y < 1 || reach > 4.45)
                    return Double.POSITIVE_INFINITY;
                support = target;
            }
            boolean jump = t == takeoff;
            if (t > takeoff && b.ground) {
                if (second) {
                    if (b.y != 2 || b.x < 0.05 || b.x > 1.7) return Double.POSITIVE_INFINITY;
                    return t + contacts*0.5 - b.x*2 - b.vx;
                }
                if (support == 0 || b.y != 1 || b.x < -support-0.2 || b.x > -support+1.2)
                    return Double.POSITIVE_INFINITY;
                jump = second = true;
            }
            sim.step(jump ? JUMP : coast(action,t) ? COAST : RUN);
            if (b.horizontal) contacts++;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Reject unsafe predictions even if the network is confident. Bound the
     * per-move cost to at most four candidates, never run this inside A*. */
    public int choose(CadenceModel.Session model, double distance, double speed) {
        return choose(model,distance,speed,true);
    }

    public int choose(CadenceModel.Session model, double distance, double speed, boolean allowFloor) {
        if (distance < 2.55 || distance > 4.5 || speed < -0.04 || speed > 0.32) return -1;
        float[] scores = model.logits(observation(distance,speed));
        for (int i=0; i<4; i++) {
            int best = -1;
            for (int j=0; j<scores.length; j++)
                if ((allowFloor || offset(j)==1) && Float.isFinite(scores[j])
                        && (best < 0 || scores[j] > scores[best])) best = j;
            if (best < 0) break;
            if (Double.isFinite(score(distance,speed,best))) return best;
            scores[best] = Float.NEGATIVE_INFINITY;
        }
        return -1;
    }
}
