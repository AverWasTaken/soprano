/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

/** Sprint over one or two temporary supports. The wall starts at x=0.
 * Actions choose the takeoff tick and the supports. Never release forward. */
public final class StairPlan implements MotionWorld {
    public static final int SCHEMA = 0x53545234, INPUTS = 20, ACTIONS = 96;
    public static final int RECOVERY_SCHEMA = 0x53525231, RECOVERY_ACTIONS = 3*ACTIONS;
    private static final Keys RUN = new Keys(1,0,false,true,false,-90,0);
    private static final Keys JUMP = new Keys(1,0,true,true,false,-90,0);
    private static final Keys LEFT = new Keys(1,1,false,true,false,-90,0);
    private static final Keys RIGHT = new Keys(1,-1,false,true,false,-90,0);
    private final MotionSim sim = new MotionSim(this);
    private Terrain terrain;
    private int first, column, placed;
    private double landing, velocity;

    // Eight takeoff ticks per layout. The first three layouts are two-jump
    // vaults. The others assemble a separate column during the second jump.
    public static int launch(int action) { return action % 8; }
    public static int single(int action) { return action%ACTIONS<24 ? pair(action) : 4 + action%ACTIONS/24; }
    public static int pair(int action) { return 2 + action/8 % 3; }

    // W stays down. A short, balanced strafe reduces forward acceleration
    // without releasing sprint or rotating away from the placement face.
    public static int strafe(int action,int flight,int age) {
        if (flight<1 || flight>action/ACTIONS || age<1 || age>8) return 0;
        return age<=2 || age>=7 ? 1 : -1;
    }

    /** Bit g is occupied g cells before the face. A two-block ledge is in
     * both masks. All eligible layouts spend the same number of blocks. */
    public record Terrain(int rise, int inset, int rocks, int plants, int upper) {
        public Terrain(int rise,int inset,int rocks,int plants) { this(rise,inset,rocks,plants,0); }
        public Terrain(int rise,int inset,int rocks) { this(rise,inset,rocks,0); }
        public boolean rock(int gap) { return (rocks & 1 << gap)!=0; }
        public int height(int gap) { return (upper & 1<<gap)!=0 ? 2 : rock(gap) ? 1 : 0; }
        public int stages() { return rise==1 ? 0 : rise==2 ? 1 : 3; }
        private boolean naturalFirst() { return (rocks & (rise==2 ? 0x1c : 0xe0))!=0; }
        private boolean naturalBase() { return rise==3 && (rocks & 0x1c)!=0; }
        public int needed() {
            return stages()-(naturalFirst()?1:0)-(naturalBase()?1:0)-(upper!=0?1:0);
        }

        public boolean accepts(int action) {
            if (action<0 || action/ACTIONS>rise || action>=ACTIONS+RECOVERY_ACTIONS) return false;
            action%=ACTIONS;
            // Non-colliding grass can be crossed, but never aim a placement
            // through it or silently replace it with a disposable block.
            if ((plants & ((1<<single(action))|(1<<pair(action))))!=0) return false;
            if (rise==1) return action==0 && rocks==0;
            int a=single(action), b=pair(action);
            // A row of adjacent blocks can serve as a launch shelf. Never
            // put a temporary step in front of a usable natural support.
            if ((rocks >>> (a+1))!=0 || rock(a)!=naturalFirst()) return false;
            if (rise==2) return action<24 && upper==0;
            // Each rising sprint flight covers about three cells. Exclude
            // rocks too close together or too close to the landing cell
            // before A* reserves a move the controller cannot execute.
            return action>=24 && a-b>=3 && a+inset>=6 && a+inset<=7
                    && b+inset>=3 && b+inset<=4 && rock(b)==naturalBase()
                    && (upper==0 || height(b)==2 && (upper >>> (b+1))==0);
        }

        // A completed stage can already be present in the unmodified world.
        public int next(int action, int stage) {
            if (stage==0 && rock(single(action))) stage++;
            if (stage==1 && rise==3 && rock(pair(action))) stage++;
            if (stage==2 && height(pair(action))==2) stage++;
            return stage;
        }

        public float[] observation(double distance, double speed) {
            float[] obs=new float[INPUTS];
            obs[0]=(float)(distance+inset-3*rise);
            obs[1]=(float)(speed*6-0.9);
            obs[2]=rise-2;
            obs[3]=inset;
            for (int g=2; g<=7; g++) obs[g+2]=height(g);
            for (int g=2; g<=7; g++) if ((plants & 1<<g)!=0) obs[g+8]=1;
            obs[16]=height(1);
            obs[17]=needed()/3f;
            obs[18]=(float)(distance-3*rise);
            obs[19]=upper!=0 ? 1 : 0;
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
                || x == -column && y < placed-1 || x<0 && x>=-7 && y<terrain.height(-x)))
            return Material.STONE;
        return Material.AIR;
    }

    @Override public boolean hasEffects() { return false; }

    @Override public void boxes(int x, int y, int z, BoxList out) {
        if (at(x,y,z) == Material.STONE) out.add(x,y,z,x+1,y+1,z+1);
    }

    public double score(Terrain lane, double distance, double speed, int action) {
        return score(lane,distance,speed,action,0);
    }

    private double score(Terrain lane,double distance,double speed,int action,int completed) {
        if (!lane.accepts(action)) return Double.POSITIVE_INFINITY;
        terrain=lane;
        double early = trial(distance,speed,action,1,completed);
        return Double.isFinite(early) ? Math.max(early,trial(distance,speed,action,2,completed)) : early;
    }

    // The first block is already fixed. A short landing or a server
    // correction can change the next jump. Recheck from the real touchdown
    // and only change the remaining clicks within the original priced mask.
    public int adjust(Terrain lane,int action,double distance,double speed) {
        if (lane.rise!=3 || !lane.accepts(action) || speed<.1 || speed>.4
                || Math.abs(distance-single(action)+.5)>.75) return action;
        if (Double.isFinite(score(lane,distance,speed,action,1))) return action;
        for (int mode:new int[]{0,2,3}) {
            for (int pair=2;pair<=4;pair++) {
                int next=mode*ACTIONS+(action% ACTIONS)/24*24+8*(pair-2)+launch(action);
                if (Double.isFinite(score(lane,distance,speed,next,1))) return next;
            }
        }
        return action;
    }

    // A second click on the same flight must respect the normal four-tick
    // interval. A stone at the base of the column lets us click its cap early.
    private double trial(double distance, double speed, int action, int delay, int completed) {
        first = single(action);
        column = pair(action);
        placed = terrain.next(action,completed);
        Body b = new Body();
        b.y = completed;
        b.x = -distance;
        b.z = 0.5;
        b.vx = speed;
        b.ground = true;
        sim.reset(b);
        int flight = completed, takeoff = completed==0 ? launch(action) : 0, clicks = 0;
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
                    return t - end*2.5 + error*3 + .24*(action/ACTIONS);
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
            int side=strafe(action,flight,t-takeoff);
            sim.step(jump ? JUMP : side==0 ? RUN : side>0 ? LEFT : RIGHT);
            if (b.horizontal || Math.abs(b.z-.5)>.12 || flight > 0 && (!b.sprint || b.x-x < 0.18)) break;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Run only at the actual handoff, never per pathfinding node. */
    public int choose(CadenceModel.Session actor, Terrain lane, double distance, double speed) {
        return choose(actor,lane,distance,speed,null,0);
    }

    /** Every takeoff and every layout, one after the other. A few hundred short flights, once, is nothing. */
    public int search(Terrain lane,double distance,double speed) {
        int best=-1;
        double record=Double.POSITIVE_INFINITY;
        for (int i=0;i<ACTIONS+RECOVERY_ACTIONS;i++) {
            double s=score(lane,distance,speed,i);
            if (s<record) {
                record=s;
                best=i;
            }
        }
        return best;
    }

    /** Try the same priced layouts with a shorter flight only after a straight miss. */
    public int recover(CadenceModel.Session recovery,Terrain lane,double distance,double speed) {
        double start=distance+lane.inset-3*lane.rise;
        if (start < -1.2 || start > 1.4 || speed < -.04 || speed > .34) return -1;
        float[] scores=recovery.logits(lane.observation(distance,speed));
        for (int n=0;n<8;n++) {
            int best=-1;
            for (int j=0;j<scores.length;j++) {
                if (Float.isFinite(scores[j]) && (best<0 || scores[j]>scores[best])
                        && lane.accepts(ACTIONS+j)) best=j;
            }
            if (best<0) break;
            if (Double.isFinite(score(lane,distance,speed,ACTIONS+best))) return ACTIONS+best;
            scores[best]=Float.NEGATIVE_INFINITY;
        }
        return -1;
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
