/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/** Sprint over one or two temporary supports. The wall starts at x=0.
 * Actions choose the takeoff tick and the supports. Never release forward. */
public final class StairPlan implements MotionWorld {
    public static final int SCHEMA = 0x53545233, INPUTS = 16, ACTIONS = 96;
    private static final Keys RUN = new Keys(1,0,false,true,false,-90,0);
    private static final Keys JUMP = new Keys(1,0,true,true,false,-90,0);
    private final MotionSim sim = new MotionSim(this);
    private Terrain terrain;
    private int first, column, placed;
    private double landing, velocity;

    // Eight takeoff ticks per layout. The first three layouts are two-jump
    // vaults. The others assemble a separate column during the second jump.
    public static int launch(int action) { return action % 8; }
    public static int single(int action) { return action<24 ? pair(action) : 4 + action/24; }
    public static int pair(int action) { return 2 + action/8 % 3; }

    /** Bit g is a natural one-block rise g cells before the face. An inset of
     * one lands in the second cell of the plateau on a short runway. */
    public record Terrain(int rise, int inset, int rocks, int plants) {
        public Terrain(int rise,int inset,int rocks) { this(rise,inset,rocks,0); }
        public boolean rock(int gap) { return (rocks & 1 << gap)!=0; }
        public int stages() { return rise==1 ? 0 : rise==2 ? 1 : 3; }
        public int needed() { return stages()-Integer.bitCount(rocks); }

        public boolean accepts(int action) {
            // Non-colliding grass can be crossed, but never aim a placement
            // through it or silently replace it with a disposable block.
            if ((plants & ((1<<single(action))|(1<<pair(action))))!=0) return false;
            if (rise==1) return action==0 && rocks==0;
            if (rise==2) return action<24 && rocks==0;
            int a=single(action), b=pair(action);
            // Each rising sprint flight covers about three cells. Exclude
            // rocks too close together or too close to the landing cell
            // before A* reserves a move the controller cannot execute.
            return action>=24 && a-b>=3 && a+inset>=6 && a+inset<=7
                    && b+inset>=3 && b+inset<=4 && (rocks & ~((1<<a)|(1<<b)))==0;
        }

        // A completed stage can already be present in the unmodified world.
        public int next(int action, int stage) {
            if (stage==0 && rock(single(action))) stage++;
            if (stage==1 && rise==3 && rock(pair(action))) stage++;
            return stage;
        }

        public float[] observation(double distance, double speed) {
            float[] obs=new float[INPUTS];
            obs[0]=(float)(distance+inset-3*rise);
            obs[1]=(float)(speed*6-0.9);
            obs[2]=rise-2;
            obs[3]=inset;
            for (int g=2; g<=7; g++) if (rock(g)) obs[g+2]=1;
            for (int g=2; g<=7; g++) if ((plants & 1<<g)!=0) obs[g+8]=1;
            return obs;
        }
    }

    /** Ground drag already carries us sideways by v + 0.546v + ... when
     * turning onto the runway. Steer only for the remaining error. */
    public static float turn(double side, double lateral) {
        double remaining=side-lateral/(1-0.546);
        return (float)Math.toDegrees(Math.atan(Math.max(-0.5,Math.min(0.5,1.8*remaining))));
    }

    // Short runways have less than a cell to line up. If one steering
    // tick can get us into the launch corridor, aim out of the turn now.
    public static float shortTurn(double side, double lateral) {
        // A turn at the end of a wall can hit its last corner before
        // Minecraft resolves the sideways part of the stride. Keep the
        // diagonal until the player is inside the runway.
        if (Math.abs(side)>.3 && lateral*Math.signum(side)>.07)
            return Math.copySign(45f,(float)side);
        double across=Math.max(-.06,Math.min(.06,side*.24));
        double impulse=across-lateral;
        if (Math.abs(side-across)<=.3 && Math.abs(impulse)<=.12)
            return (float)Math.toDegrees(Math.asin(impulse/.1274));
        return turn(side,lateral);
    }

    @Override public Material at(int x, int y, int z) {
        if (y < 0 || x >= 0 && y < terrain.rise) return Material.STONE;
        if (z == 0 && (x == -first && y == 0 && placed >= 1
                || x == -column && y < placed-1 || x<0 && x>=-7 && y==0 && terrain.rock(-x)))
            return Material.STONE;
        return Material.AIR;
    }

    @Override public boolean hasEffects() { return false; }

    @Override public void boxes(int x, int y, int z, BoxList out) {
        if (at(x,y,z) == Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }

    public double score(Terrain lane, double distance, double speed, int action) {
        if (!lane.accepts(action)) return Double.POSITIVE_INFINITY;
        terrain=lane;
        double early = trial(distance,speed,action,1);
        return Double.isFinite(early) ? Math.max(early,trial(distance,speed,action,2)) : early;
    }

    // A second click on the same flight must respect the normal four-tick
    // interval. A stone at the base of the column lets us click its cap early.
    private double trial(double distance, double speed, int action, int delay) {
        first = single(action);
        column = pair(action);
        placed = terrain.next(action,0);
        Body b = new Body();
        b.x = -distance;
        b.z = 0.5;
        b.vx = speed;
        b.ground = true;
        sim.reset(b);
        int flight = 0, takeoff = launch(action), clicks = 0;
        double error = 0;
        for (int t=0; t<40; t++) {
            boolean jump = t == takeoff;
            if (t > takeoff && b.ground) {
                if (b.y != flight) break;
                if (flight == terrain.rise) {
                    double end=b.x-terrain.inset;
                    if (end<0.1 || end>0.9 || placed!=terrain.stages()) break;
                    landing=end;
                    velocity=b.vx;
                    return t - end*2.5 + error*3;
                }
                double offset = Math.abs(b.x + (flight == 1 ? first : column)-0.5);
                if (offset > 0.56) break;
                error += offset*offset;
                takeoff = t;
                jump = true;
            }
            if (jump) {
                flight++;
                clicks=0;
            }
            if (placed<terrain.stages() && flight==(placed==0 ? 1 : 2) && t-takeoff==delay+4*clicks) {
                int target = placed == 0 ? first : column;
                int floor = placed == 2 ? 1 : 0;
                double ahead = 0.5-target-b.x;
                if (b.ground || ahead < 0.1 || Math.hypot(ahead,b.y+1.62-floor)>4.45
                        || ahead < 0.81 && b.y < floor+1) break;
                placed=terrain.next(action,placed+1);
                clicks++;
            }
            double x = b.x;
            sim.step(jump ? JUMP : RUN);
            if (b.horizontal || flight > 0 && (!b.sprint || b.x-x < 0.18)) break;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Run only at the actual handoff, never per pathfinding node. */
    public int choose(CadenceModel.Session actor, Terrain lane, double distance, double speed) {
        return choose(actor,lane,distance,speed,null,0);
    }

    // Score with the live incoming speed. Prefer a prediction whose touchdown
    // can launch the following climb as well. Re-plan that second jump from
    // the measured state at touchdown, never from this speculative forecast.
    public int choose(CadenceModel.Session actor, Terrain lane, double distance, double speed, Terrain following, int run) {
        return choose(actor,lane,distance,speed,following,run,0);
    }

    public int choose(CadenceModel.Session actor, Terrain lane, double distance, double speed, Terrain following, int run, int step) {
        double start=distance+lane.inset-3*lane.rise;
        if (start < -1.2 || start > 1.4 || speed < -0.04 || speed > 0.34) return -1;
        float[] logits = actor.logits(lane.observation(distance,speed));
        if (following!=null) logits=logits.clone();
        int fallback=-1;
        for (int i=0; i<(following==null ? 6 : ACTIONS); i++) {
            int best = -1;
            for (int j=0; j<logits.length; j++)
                if (Float.isFinite(logits[j]) && lane.accepts(j) && (best<0 || logits[j]>logits[best])) best=j;
            if (best<0) break;
            if (Double.isFinite(score(lane,distance,speed,best))) {
                if (following==null) return best;
                if (fallback<0) fallback=best;
                // A natural one-block step between runways needs no click.
                // Check its immediate sprint jump and carry the new velocity.
                if ((step==0 || Double.isFinite(score(new Terrain(1,0,0),step-landing,velocity,0)))
                        && choose(actor,following,run-landing,velocity)>=0) return best;
            }
            logits[best]=Float.NEGATIVE_INFINITY;
        }
        return fallback;
    }
}
