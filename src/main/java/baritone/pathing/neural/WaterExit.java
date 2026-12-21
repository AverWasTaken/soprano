/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/**
 * The last part of climbing a confirmed waterfall. The wall starts at x=0
 * and its lip is y=0. By this point water is already falling down the wall.
 * The only decisions here are the timing and angle of the last stroke.
 */
public final class WaterExit implements MotionWorld {
    public static final int SCHEMA = 0x57545231, INPUTS = 2, ACTIONS = 24;
    private final MotionSim sim = new MotionSim(this);

    @Override public Material at(int x,int y,int z) {
        if (y >= 0) return Material.AIR;
        if (x >= 0) return Material.STONE;
        return Math.abs(x+1)+Math.abs(z) <= 1 ? Material.WATER : Material.AIR;
    }

    @Override public int liquidState(int x,int y,int z) {
        return y < -1 ? 8 : x == -1 && z == 0 ? 0 : 1;
    }

    @Override public void boxes(int x,int y,int z,BoxList out) {
        if (at(x,y,z)==Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }

    public static float[] observation(double depth,double speed) {
        return new float[]{(float)((depth-1.2)*2), (float)((speed-0.25)*12)};
    }

    // Action zero is the original full-strength swim. The alternatives
    // angle the last stroke and optionally let go of jump before the lip.
    private static boolean ease(int action,double depth) {
        return action > 0 && depth < 0.2*(1+(action-1)%6);
    }

    public static float pitch(int action,double depth) {
        if (depth <= 0) return 0;
        if (!ease(action,depth)) return -80;
        return switch ((action-1)/6) {
            case 0 -> -25;
            case 1 -> 0;
            case 2 -> 25;
            default -> 55;
        };
    }

    public static boolean jump(int action,double depth) {
        return depth > 0 && (action <= 6 || !ease(action,depth));
    }

    public static boolean forward(double depth,double pastLip) {
        return depth > 0 || pastLip < 0.2;
    }

    public double score(double depth,double speed,int action) {
        Body b = new Body();
        b.x = -(double)0.3f;
        b.y = -depth;
        b.z = 0.5;
        b.vy = speed;
        b.water = b.swim = b.sprint = b.previousForward = true;
        b.height = 0.6f;
        sim.reset(b);
        for (int t=1; t<=20; t++) {
            double remaining = -b.y;
            boolean sprint = remaining>0 && b.water;
            b.sprint = sprint;
            sim.step(new Keys(forward(remaining,b.x) ? 1 : 0,0,jump(action,remaining),sprint,false,
                    -90,pitch(action,remaining)));
            if (b.ground) {
                // The bucket needs a clear ray behind the lip after the
                // player stops. Don't trade a quick landing for a lost source.
                double stop = b.x + b.vx/(1-0.546);
                if (b.y != 0 || b.x < 0.06 || stop > 0.85) return Double.POSITIVE_INFINITY;
                return t + Math.abs(stop-0.45);
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    /** The player must already be swimming against the wall. A missed or
     * uncertain window leaves the normal upward stroke in charge. */
    public int choose(CadenceModel.Session actor,double depth,double speed) {
        if (depth<0.8 || depth>1.6 || speed<0.18 || speed>0.32) return 0;
        float[] logits = actor.logits(observation(depth,speed));
        int choice = 0;
        for (int i=1; i<logits.length; i++) if (logits[i]>logits[choice]) choice=i;
        if (choice==0 || !(score(depth,speed,choice) < score(depth,speed,0))) return 0;
        if (!Double.isFinite(score(depth+0.01,speed-0.003,choice))
                || !Double.isFinite(score(depth-0.01,speed+0.003,choice))) return 0;
        return choice;
    }
}
