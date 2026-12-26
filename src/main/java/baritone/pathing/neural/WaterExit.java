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

    private Body start(double depth,double speed) {
        Body b = new Body();
        b.x = -(double)0.3f;
        b.y = -depth;
        b.z = 0.5;
        b.vy = speed;
        b.water = b.swim = b.sprint = b.previousForward = true;
        b.height = 0.6f;
        sim.reset(b);
        return b;
    }

    public double score(double depth,double speed,int action) {
        Body b = start(depth,speed);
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

    // A straight dry continuation has no bucket to recover. Measure when
    // we reach the next block on foot, including the cost of a high arc
    // and of accelerating again after landing. -1 is the old waterfall.
    record Crossing(int landing, double x, double speed, int ticks, double time) {}

    public static boolean atWall(double pastLip, double forwardSpeed, double upwardSpeed, int elapsed) {
        return elapsed < 7 && upwardSpeed > 0 && Math.abs(pastLip + 0.3) <= 0.005
                && Math.abs(forwardSpeed) <= 0.005;
    }

    Crossing cross(double depth, double speed, int action) {
        Body b = start(depth, speed);
        int landed = 0;
        double x = 0, vx = 0;
        for (int tick = 1; tick <= 22; tick++) {
            double left = -b.y;
            if (action >= 0 && left > 0 && (!b.swim || !b.water || !atWall(b.x, b.vx, b.vy, tick - 1)))
                return null;
            boolean run = landed != 0 || left > 0 || action >= 0 && b.x < 0.7;
            boolean move = landed != 0 || b.x < (action >= 0 ? 1.1 : 0.25);
            int stroke = Math.max(0, action);
            double previous = b.x;
            if (b.water) b.sprint = run;
            sim.step(new Keys(move ? 1 : 0, 0, b.water && jump(stroke, left), run, false,
                    -90, pitch(stroke, left)));
            if (b.ground && landed == 0) {
                if (b.y != 0 || b.x < 0.06 || b.x > 0.85 || b.vx <= 0
                        || b.x + b.vx / (1 - 0.546) > 1.5) return null;
                landed = tick;
                x = b.x;
                vx = b.vx;
            }
            if (b.ground && b.x >= 1)
                return new Crossing(landed, x, vx, tick, tick - (b.x - 1) / (b.x - previous));
        }
        return null;
    }

    /** Only for a confirmed source beside the top block and a straight dry path. */
    public int chooseStream(CadenceModel.Session actor, double depth, double speed) {
        if (!(depth >= 0.8 && depth <= 1.6 && speed >= 0.18 && speed <= 0.32)) return -1;
        float[] logits = actor.logits(observation(depth, speed));
        int choice = 0;
        for (int i = 1; i < logits.length; i++) if (logits[i] > logits[choice]) choice = i;
        Crossing old = cross(depth, speed, -1);
        Crossing next = cross(depth, speed, choice);
        if (old == null || next == null || next.time() >= old.time() || next.ticks > old.ticks) return -1;
        for (double d : new double[]{depth - .02, depth + .02}) {
            for (double v : new double[]{speed - .004, speed + .004}) {
                if (cross(d, v, choice) == null) return -1;
            }
        }
        return choice;
    }
}
