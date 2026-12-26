/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/** Jump onto the last floor cell, build upward in it and carry speed over the lip. */
public final class StackPlan implements MotionWorld {
    public static final int SCHEMA = 0x53544b32, INPUTS = 3, ACTIONS = 24;
    private final MotionSim sim = new MotionSim(this);
    private int height, blocks;

    @Override public Material at(int x,int y,int z) {
        return y < 0 || x >= 0 && y < height || x == -1 && z == 0 && y < blocks
                ? Material.STONE : Material.AIR;
    }

    @Override public boolean hasEffects() { return false; }

    @Override public void boxes(int x,int y,int z,BoxList out) {
        if (at(x,y,z)==Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }

    public static float[] observation(double distance,double speed,int rise) {
        return new float[]{(float)(distance-1.5), (float)((speed-0.12)*6), rise-3.5f};
    }

    // The first jump can brake, step forward or sprint into the wall.
    // On the last jump, start pushing between two ticks before takeoff
    // and one tick after it. This changes how much speed survives contact.
    public static int launch(int action) { return action % 2; }
    public static boolean push(int action,int tick,int untilExit) {
        int approach = action / 2 % 3;
        return tick<8 && approach != 0 || untilExit <= 2-action/6;
    }
    public static boolean sprint(int action,int tick,int untilExit) {
        return push(action,tick,untilExit) && (tick>=8 || action / 2 % 3 == 2);
    }

    public double score(double distance,double speed,int rise,int action) {
        height = rise;
        blocks = 0;
        Body body = new Body();
        body.x = -distance;
        body.z = 0.5;
        body.vx = speed;
        body.ground = true;
        sim.reset(body);
        int launch = launch(action), jumps = 0, bumps = 0;
        for (int tick=0; tick<=42; tick++) {
            if (jumps>blocks && jumps<height && body.y>=blocks+1) {
                // One full cube must fit under the airborne body, with the
                // top of the previous cube directly beneath the crosshair.
                if (body.x >= -0.95 && body.x <= -0.05) blocks++;
                else if (body.vy < -0.22) return Double.POSITIVE_INFINITY;
            }
            boolean jump = body.ground && tick>=launch;
            if (jump) {
                if (jumps==height) {
                    if (body.y!=height || body.x<0.03 || body.x>1.7) return Double.POSITIVE_INFINITY;
                    return tick - body.x*2 - body.vx + bumps*0.05;
                }
                if (body.y!=jumps || blocks!=jumps) return Double.POSITIVE_INFINITY;
                jumps++;
            }
            int remaining = launch + 9*(height-1) - tick;
            sim.step(new Keys(push(action,tick,remaining) ? 1 : 0,0,jump,sprint(action,tick,remaining),false,
                    -90, remaining>2 ? 90 : 0));
            if (body.horizontal) bumps++;
        }
        return Double.POSITIVE_INFINITY;
    }

    public int choose(CadenceModel.Session actor,double distance,double speed,int rise) {
        if (distance < 0.299 || distance > 3.05 || speed < -0.02 || speed > 0.32 || rise<3 || rise>4) return -1;
        float[] logits = actor.logits(observation(distance,speed,rise));
        for (int i=0; i<4; i++) {
            int best = -1;
            for (int j=0; j<logits.length; j++)
                if (Float.isFinite(logits[j]) && (best<0 || logits[j]>logits[best])) best = j;
            if (best<0) break;
            if (Double.isFinite(score(distance,speed,rise,best))) return best;
            logits[best] = Float.NEGATIVE_INFINITY;
        }
        return -1;
    }
}
