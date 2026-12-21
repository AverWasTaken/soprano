/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/** Three sprint jumps, two separated supports. The ledge starts at x=0.
 * Actions choose takeoff and both landing cells. Forward is never released. */
public final class StairPlan implements MotionWorld {
    public static final int SCHEMA = 0x53545231, INPUTS = 2, ACTIONS = 48;
    private static final Keys RUN = new Keys(1,0,false,true,false,-90,0);
    private static final Keys JUMP = new Keys(1,0,true,true,false,-90,0);
    private final MotionSim sim = new MotionSim(this);
    private int first, column, placed;

    public static int launch(int action) { return action % 8; }
    public static int single(int action) { return 6 + action / 24; }
    public static int pair(int action) { return 2 + action / 8 % 3; }

    /** Ground drag already carries us sideways by v + 0.546v + ... when
     * turning onto the runway. Steer only for the remaining error. */
    public static float turn(double side, double lateral) {
        double remaining=side-lateral/(1-0.546);
        return (float)Math.toDegrees(Math.atan(Math.max(-0.5,Math.min(0.5,1.8*remaining))));
    }

    @Override public Material at(int x, int y, int z) {
        if (y < 0 || x >= 0 && y < 3) return Material.STONE;
        if (z == 0 && (x == -first && y == 0 && placed >= 1
                || x == -column && y < placed-1)) return Material.STONE;
        return Material.AIR;
    }

    @Override public boolean hasEffects() { return false; }

    @Override public void boxes(int x, int y, int z, BoxList out) {
        if (at(x,y,z) == Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }

    public static float[] observation(double distance, double speed) {
        return new float[]{(float)(distance-9.5), (float)(speed*6-0.9)};
    }

    public double score(double distance, double speed, int action) {
        double early = trial(distance,speed,action,1);
        return Double.isFinite(early) ? Math.max(early,trial(distance,speed,action,2)) : early;
    }

    // Delaying either flight's first click by one tick must still leave room
    // for the normal four-tick use interval and a clear ray to the upper face.
    private double trial(double distance, double speed, int action, int delay) {
        first = single(action);
        column = pair(action);
        placed = 0;
        Body b = new Body();
        b.x = -distance;
        b.z = 0.5;
        b.vx = speed;
        b.ground = true;
        sim.reset(b);
        int flight = 0, takeoff = launch(action);
        double error = 0;
        for (int t=0; t<40; t++) {
            boolean jump = t == takeoff;
            if (t > takeoff && b.ground) {
                if (b.y != flight) break;
                if (flight == 3) {
                    // The next path edge can turn immediately at the lip.
                    // Land inside its start cell, with room for aiming error.
                    if (b.x < 0.1 || b.x > 0.9) break;
                    return t - b.x*2.5 + error*3;
                }
                double offset = Math.abs(b.x + (flight == 1 ? first : column)-0.5);
                if (offset > 0.56) break;
                error += offset*offset;
                takeoff = t;
                jump = true;
            }
            if (jump) flight++;
            int age = t-takeoff;
            if ((flight == 1 || flight == 2) && age == delay || flight == 2 && age == delay+4) {
                int target = placed == 0 ? first : column;
                int floor = placed == 2 ? 1 : 0;
                double ahead = 0.5-target-b.x;
                if (b.ground || ahead < 0.1 || Math.hypot(ahead,b.y+1.62-floor)>4.45
                        || ahead < 0.81 && b.y < floor+1) break;
                placed++;
            }
            double x = b.x;
            sim.step(jump ? JUMP : RUN);
            if (b.horizontal || flight > 0 && (!b.sprint || b.x-x < 0.18)) break;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Run only at the actual handoff, never per pathfinding node. */
    public int choose(CadenceModel.Session actor, double distance, double speed) {
        if (distance < 8.3 || distance > 10.4 || speed < -0.04 || speed > 0.34) return -1;
        float[] logits = actor.logits(observation(distance,speed));
        for (int i=0; i<4; i++) {
            int best = -1;
            for (int j=0; j<logits.length; j++)
                if (Float.isFinite(logits[j]) && (best < 0 || logits[j]>logits[best])) best = j;
            if (best < 0) break;
            if (Double.isFinite(score(distance,speed,best))) return best;
            logits[best] = Float.NEGATIVE_INFINITY;
        }
        return -1;
    }
}
