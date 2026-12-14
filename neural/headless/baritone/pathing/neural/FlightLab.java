/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static baritone.pathing.neural.Material.*;

/** Independent course generation, simulated action labels and closed-loop jump trials. */
public final class FlightLab {
    enum Kind {
        FENCE_LINE, WALL_TOPS, PANE_RUN, FENCE_BENDS, MIXED_POSTS,
        SLAB_HOPS, ISLANDS, ZIGZAG, CORNER, LOW_BEAM,
        STAIRCASE, TERRACES, SINGLE_RISE, RISING_TURN,
        POST_SWITCH, PANE_DIAGONAL, WIDE_GAPS, BENT_LEDGE, SKY_STEPS, LOW_STEP, ASCENT_LINE, FLAT_BEND,
        FENCE_DROP, GLASS_SLALOM, WALL_TURN, SLAB_DROP, POST_DESCENT, SWITCHBACK, FALLING_SPIRAL, REBOUND,
        ICE_LONG, ICE_STEP, ICE_RISE, ICE_SLANT, ICE_FENCE, ICE_PANE, ICE_LANDING, BLUE_LANDING,
        ICE_CHAIN, ICE_WEAVE, ICE_BENDS, ICE_RAIL, ICE_CREST, ICE_LEDGE
    }

    // Preserve the lane IDs and seeds of the original training distribution.
    // Rush starts within 0.2 blocks of a full step with momentum.
    private static final boolean TUNNELS=Boolean.getBoolean("flight.tunnels");
    private static final boolean BENDS=TUNNELS || Boolean.getBoolean("flight.bends");
    private static final boolean COVERED=Boolean.getBoolean("flight.covered");
    private static final boolean RUSH=Boolean.getBoolean("flight.rush");
    private static final boolean DRY=RUSH || Boolean.getBoolean("flight.dry");
    private static final boolean BRAKE=Boolean.getBoolean("flight.brake");
    // Only the .f32 row identifier changes when combining two datasets.
    private static final int SAMPLE_OFFSET=Integer.getInteger("flight.sampleOffset",0);
    private static final Kind[] KINDS=Boolean.getBoolean("flight.climbs")
            ? new Kind[]{Kind.STAIRCASE,Kind.TERRACES,Kind.RISING_TURN,Kind.LOW_STEP,Kind.ASCENT_LINE}
            : COVERED ? new Kind[]{Kind.LOW_STEP}
            : BENDS ? new Kind[]{Kind.RISING_TURN}
            : DRY ? new Kind[]{Kind.SINGLE_RISE} : BRAKE ? new Kind[]{Kind.ICE_STEP} : Boolean.getBoolean("flight.ice")
            ? Arrays.copyOfRange(Kind.values(),Kind.ICE_LONG.ordinal(),Kind.values().length)
            : Boolean.getBoolean("flight.descents")
            ? Arrays.copyOfRange(Kind.values(),Kind.FENCE_DROP.ordinal(),Kind.ICE_LONG.ordinal())
            : Arrays.copyOf(Kind.values(),Kind.FENCE_DROP.ordinal());
    private static final boolean EXPLORE=Boolean.getBoolean("flight.explore");
    private static final boolean AUDIT=Boolean.getBoolean("flight.audit");
    private static final float MOUSE=Float.parseFloat(System.getProperty("flight.mouse","0"));
    private final GridWorld grid=new GridWorld(-21,-5,-6,46,20,46);
    private final Flight flight=new Flight(grid);
    private final Flight.Plan plan=new Flight.Plan();
    private final ArrayList<Flight.Target> aims=new ArrayList<>(4);
    private CadenceModel.Session approach,walking;
    private final MotionSim sim=new MotionSim(grid);
    private final Guide guide=new Guide(20);
    private final float[] scores=new float[Flight.ACTIONS];
    private final double[] cost=new double[Flight.ACTIONS];
    private final ByteBuffer row=ByteBuffer.allocate(4*(Flight.INPUTS+Flight.ACTIONS+2)).order(ByteOrder.LITTLE_ENDIAN);
    private final int[] stats=new int[12];

    private static int base(Material m) { return m==FENCE || m==WALL ? 1 : 0; }

    private void post(int x,int y,int z,Material m) {
        grid.put(x,y-1,z,m);
        guide.add(x+0.5,y+(m==SLAB ? -0.5 : base(m)*0.5),z+0.5);
    }

    /** One transfer from a runway, varying release speed, alignment and
     * surface independently. Some starts are already past the last viable
     * launch. Count refusals separately from an actual fall. */
    private Body ice(Kind kind,SplittableRandom r) {
        if (kind.ordinal()>=Kind.ICE_CHAIN.ordinal()) return iceChain(kind,r);
        Material ice=switch(r.nextInt(3)) {
            case 0 -> ICE;
            case 1 -> PACKED_ICE;
            default -> BLUE_ICE;
        };
        boolean catchIce=kind==Kind.ICE_LANDING || kind==Kind.BLUE_LANDING;
        Material from=catchIce ? STONE : ice;
        Material to=switch(kind) {
            case ICE_LANDING -> ICE;
            case BLUE_LANDING -> BLUE_ICE;
            case ICE_FENCE -> FENCE;
            case ICE_PANE -> PANE;
            default -> STONE;
        };
        int side=kind==Kind.ICE_SLANT ? (r.nextBoolean() ? 1:-1) : 0;
        int span=switch(kind) {
            case ICE_LONG -> 4;
            case ICE_STEP -> 1;
            case ICE_RISE -> 2;
            default -> r.nextInt(2,4);
        };
        int high=kind==Kind.ICE_RISE || kind==Kind.ICE_STEP ? 1:0;
        for (int i=-1;i<=1;i++) for (int j=-4;j<=0;j++) grid.put(i,-1,j,from);
        guide.start(0.5,0,0.5);
        post(side,high,span,to);
        Body b=new Body();
        b.x=r.nextDouble(0.38,0.62);
        b.z=kind==Kind.ICE_STEP ? r.nextDouble(-1.45,0.35) : r.nextDouble(-0.32,0.77);
        b.ground=b.vertical=true;
        b.vy=-0.08*0.98f;
        b.vx=r.nextDouble(-0.04,0.04);
        b.vz=r.nextDouble(0.02,catchIce ? 0.16:0.31);
        if (BRAKE) {
            // A separate stress split. Include rushed and
            // easier approaches so a sharp turn is not always desirable.
            b.z=r.nextDouble(.08,.43);
            b.vz=r.nextDouble(.16,.33);
        }
        b.previousForward=b.sprint=true;
        if (r.nextInt(5)==0) b.walkSpeed=0.14f;
        if (r.nextInt(9)==0) b.jumpBoost=1;
        return b;
    }

    /** Chained examples keep the exact residual speed of the previous
     * landing. Each jump starts or ends on a slippery surface. */
    private Body iceChain(Kind kind,SplittableRandom r) {
        Material pad=r.nextBoolean() ? PACKED_ICE:BLUE_ICE;
        int x=0,z=0,sign=r.nextBoolean()?1:-1;
        grid.put(0,-1,0,pad);
        guide.start(0.5,0,0.5);
        int count=r.nextInt(4,8);
        for (int i=1;i<=count;i++) {
            int dx=0,dz=r.nextInt(2,4),rise=0;
            Material m=switch(r.nextInt(3)) { case 0 -> ICE; case 1 -> PACKED_ICE; default -> BLUE_ICE; };
            switch(kind) {
                case ICE_WEAVE -> {
                    dx=(i%2==0?-sign:sign)*r.nextInt(1,3);
                    dz=2;
                }
                case ICE_BENDS -> {
                    if (i%3==2) { dx=sign*dz; dz=0; }
                    if (i%2==1) m=STONE;
                }
                case ICE_RAIL -> {
                    if (i%2==1) m=switch(r.nextInt(3)) { case 0 -> FENCE; case 1 -> PANE; default -> WALL; };
                    dz=2;
                }
                case ICE_CREST -> {
                    if (i%2==1) { m=STONE; rise=1; }
                    dz=2;
                }
                case ICE_LEDGE -> {
                    if (i%2==1) m=SLAB;
                    dx=r.nextInt(-1,2);
                }
                default -> {}
            }
            x+=dx;
            z+=dz;
            post(x,rise,z,m);
        }
        Body b=new Body();
        b.x=r.nextDouble(.38,.62); b.z=r.nextDouble(.3,.7);
        b.ground=b.vertical=true;
        b.vy=-0.08*0.98f;
        if (r.nextInt(4)!=0) {
            b.vx=r.nextDouble(-.05,.05);
            b.vz=r.nextDouble(-.02,.13);
            b.sprint=b.previousForward=true;
        }
        if (r.nextInt(5)==0) b.walkSpeed=r.nextFloat(.088f,.14f);
        if (r.nextInt(7)==0) b.jumpBoost=1;
        return b;
    }

    // Deliberately short approaches to a single dry ledge. These samples also vary the double-tap sprint state.
    private Body lateRise(SplittableRandom r) {
        for (int x=-1;x<=1;x++) for (int z=-2;z<=0;z++) grid.put(x,-1,z,STONE);
        guide.start(.5,0,.5);
        post(0,1,1,STONE);
        Body b=new Body();
        b.x=r.nextDouble(.35,.65);
        b.z=r.nextDouble(RUSH ? .5 : -.15,.675);
        b.vx=r.nextDouble(-.055,.055);
        b.vz=r.nextDouble(RUSH ? .13 : .08,.31);
        b.vertical=b.ground=true;
        b.vy=-.08*.98f;
        b.sprint=b.previousForward=r.nextInt(5)!=0;
        if (!b.previousForward && r.nextBoolean()) b.sprintTriggerTime=r.nextInt(2,7);
        if (r.nextInt(6)==0) b.walkSpeed=.14f;
        if (r.nextInt(6)==0) b.jumpBoost=r.nextInt(1,3);
        return b;
    }

    // Enter an inside corner and turn onto a block one level higher.
    // Aiming straight at the landing can put the player into the wall.
    private Body bend(SplittableRandom r) {
        boolean swap=r.nextBoolean();
        int side=r.nextBoolean()?1:-1, walk=r.nextBoolean()?1:-1;
        int ux=swap?walk:0,uz=swap?0:walk,vx=swap?0:side,vz=swap?side:0;
        boolean low=TUNNELS ? r.nextInt(4)!=0 : r.nextInt(3)==0;
        int ceiling=low ? 3 : r.nextBoolean()?4:6;
        for (int u=-4;u<=1;u++) for (int v=-1;v<=(TUNNELS ? 3:2);v++) {
            int x=u*ux+v*vx,z=u*uz+v*vz;
            grid.put(x,-1,z,STONE);
            if (TUNNELS) {
                if (u==1 || v==-1 || u<0 && v>0) {
                    for (int y=0;y<ceiling;y++) grid.put(x,y,z,STONE);
                } else if (u==0 && v>0) grid.put(x,0,z,STONE);
                grid.put(x,ceiling,z,STONE);
                continue;
            }
            if (u<0 && v>0) {
                grid.put(x,0,z,STONE);
                grid.put(x,1,z,STONE);
            }
            if (u==0 && v>0) grid.put(x,0,z,STONE);
            if (ceiling<6) grid.put(x,ceiling,z,STONE);
        }
        guide.start(.5-ux,0,.5-uz);
        guide.add(.5,0,.5);
        guide.add(.5+vx,1,.5+vz);
        if (TUNNELS && r.nextBoolean()) guide.add(.5+2*vx,1,.5+2*vz);
        double lead=r.nextDouble(.53,1.44),cross=r.nextDouble(-.145,.145);
        double speed=r.nextDouble(.045,.195),drift=r.nextDouble(-.035,.035);
        Body b=new Body();
        b.x=.5-ux*lead+vx*cross;
        b.z=.5-uz*lead+vz*cross;
        b.vx=ux*speed+vx*drift;
        b.vz=uz*speed+vz*drift;
        b.vy=-.08*.98f;
        b.ground=b.vertical=true;
        if (TUNNELS) {
            switch(r.nextInt(8)) {
                case 0 -> b.food=6;
                case 1 -> b.walkSpeed=.085f;
                case 2,3 -> b.walkSpeed=.14f;
                case 4,5 -> b.jumpBoost=2;
                case 6 -> b.jumpBoost=1;
            }
            b.previousForward=r.nextBoolean();
            b.sprint=b.previousForward && b.canSprint();
            return b;
        }
        b.sprintAllowed=r.nextInt(6)!=0;
        b.previousForward=r.nextInt(5)!=0;
        b.sprint=b.previousForward && b.sprintAllowed;
        if (r.nextInt(5)==0) b.walkSpeed=r.nextBoolean() ? .14f : .085f;
        if (r.nextInt(6)==0) b.jumpBoost=r.nextInt(1,3);
        return b;
    }

    /** Short flight under a ceiling. Vary the run-up, previous clearance,
     * tread depth and the next lip independently of the direction of travel. */
    private Body covered(SplittableRandom r) {
        int depth=r.nextInt(2,5);
        boolean more=r.nextInt(4)!=0, previous=r.nextBoolean();
        int sign=r.nextBoolean()?1:-1, ux=r.nextBoolean()?sign:0, uz=ux==0?sign:0;
        for (int u=-4;u<=5;u++) for (int side=-2;side<=2;side++) {
            int x=ux*u-uz*side,z=uz*u+ux*side;
            grid.put(x,-1,z,STONE);
            if (u>=1) grid.put(x,0,z,STONE);
            if (more && u>depth) grid.put(x,1,z,STONE);
            int ceiling=previous && u==1-depth ? 2 : u<=1 ? 3 : 4;
            grid.put(x,ceiling,z,STONE);
        }
        Body b=new Body();
        int profile=r.nextInt(12);
        double max=profile==0 ? 2.04 : 3.19;
        double distance=r.nextDouble(.85,previous ? Math.min(max,depth+.38) : max);
        double cross=r.nextDouble(-.16,.16);
        b.x=.5+ux*(1-distance)-uz*cross;
        b.z=.5+uz*(1-distance)+ux*cross;
        double approach=r.nextDouble(.04,.27),drift=r.nextDouble(-.035,.035);
        b.vx=ux*approach-uz*drift;
        b.vz=uz*approach+ux*drift;
        b.vy=-.08*.98f;
        b.ground=b.vertical=true;
        b.previousForward=r.nextInt(5)!=0;
        switch (profile) {
            case 0 -> b.sprintAllowed=false;
            case 1 -> b.walkSpeed=.085f;
            case 2,3 -> b.walkSpeed=.14f;
            case 4 -> b.jumpBoost=1;
            case 5 -> b.jumpBoost=2;
        }
        b.sprint=b.previousForward && b.canSprint();
        guide.start(.5,0,.5);
        for (int u=1;u<=depth;u++) guide.add(.5+ux*u,1,.5+uz*u);
        if (more) guide.add(.5+ux*(depth+1),2,.5+uz*(depth+1));
        return b;
    }

    private Body build(Kind kind, long seed, int lane) {
        grid.clear();
        SplittableRandom r=new SplittableRandom(seed+0x9E3779B97F4A7C15L*(lane+1L));
        if (BENDS) return bend(r);
        if (COVERED) return covered(r);
        if (DRY) return lateRise(r);
        if (kind.ordinal()>=Kind.ICE_LONG.ordinal()) return ice(kind,r);
        int n=r.nextInt(4,9);
        Material post=switch(kind) {
            case FENCE_LINE,FENCE_BENDS,FENCE_DROP,POST_DESCENT -> FENCE;
            case WALL_TOPS,WALL_TURN -> WALL;
            case PANE_RUN,PANE_DIAGONAL,GLASS_SLALOM -> PANE;
            case SLAB_HOPS -> SLAB;
            default -> STONE;
        };
        int sign=r.nextBoolean()?1:-1;
        boolean climb=climb(kind);
        int x=0,z=0;
        grid.put(0,-1,0,post);
        guide.start(0.5,post==SLAB ? -0.5 : base(post)*0.5,0.5);
        if (climb) {
            for (int i=-2;i<=2;i++) for (int j=-3;j<=0;j++) grid.put(i,-1,j,STONE);
            if (kind==Kind.SINGLE_RISE) n=1;
            for (int i=1;i<=n;i++) {
                int depth=switch(kind) {
                    case TERRACES -> i>1 ? r.nextInt(1,4) : 1;
                    case LOW_STEP -> 3;
                    case ASCENT_LINE -> r.nextInt(1,4);
                    default -> 1;
                };
                boolean turn=kind==Kind.RISING_TURN && i>1 && i%3!=0;
                for (int j=1;j<depth;j++) {
                    z++;
                    for (int w=-1;w<=1;w++) grid.put(x+w,i-2,z,STONE);
                }
                if (turn) x+=sign;
                else z++;
                if (kind==Kind.LOW_STEP) {
                    for (int v=0;v<depth;v++) grid.put(x,i+2,z-v,STONE);
                }
                for (int h=-1;h<i;h++) {
                    for (int w=-1;w<=1;w++) {
                        if (kind==Kind.RISING_TURN && w!=0) continue;
                        grid.put(x+w,h,z,STONE);
                    }
                }
                guide.add(x+0.5,i,z+0.5);
            }
        } else {
            for (int i=1;i<=n;i++) {
                int dx=0, dz=r.nextInt(2,4), y=0;
                switch(kind) {
                    case FENCE_DROP -> y=-(i+1)/2;
                    case GLASS_SLALOM -> {
                        y=-i/2;
                        dz=2;
                        dx=(i%2==0?sign:-sign)*r.nextInt(1,3);
                    }
                    case WALL_TURN -> {
                        if (i%3==2) { dx=sign*dz; dz=0; }
                        y=-(i+1)/2;
                    }
                    case SLAB_DROP -> {
                        y=-i/2;
                        post=i%2==1?SLAB:STONE;
                        dx=r.nextInt(-1,2);
                    }
                    case POST_DESCENT -> {
                        post=switch(i%4) { case 1 -> SLAB; case 2 -> PANE; case 3 -> STONE; default -> WALL; };
                        y=-i/4-(i%4>=2?1:0);
                        dx=r.nextInt(-1,2);
                        dz=2;
                    }
                    case SWITCHBACK -> {
                        if (i%2==1) { dx=(i%4==1?sign:-sign)*dz; dz=0; }
                        y=-i/2;
                    }
                    case FALLING_SPIRAL -> {
                        // Complete the turn four blocks below the takeoff,
                        // then run out from underneath it to the open side.
                        if (i==1) { dx=sign*3; dz=0; }
                        else if (i==2) dz=3;
                        else if (i==3) { dx=-sign*3; dz=0; }
                        else if (i==4) dz=-3;
                        else { dx=-sign*dz; dz=0; }
                        y=-Math.min(i,4);
                    }
                    case REBOUND -> {
                        y=i%2==1?-1:0;
                        post=i%2==0?PANE:STONE;
                        dz=2;
                        dx=r.nextInt(-1,2);
                    }
                    case POST_SWITCH -> {
                        dx=r.nextInt(-1,2);
                        dz=2;
                        post=switch(i%4) { case 1 -> FENCE; case 2 -> PANE; case 3 -> WALL; default -> STONE; };
                    }
                    case PANE_DIAGONAL -> { dx=(i%2==0?sign:-sign)*r.nextInt(1,3); dz=2; }
                    case WIDE_GAPS -> { dz=i%3==2 ? 3 : 4; }
                    case BENT_LEDGE -> {
                        dx=(i%2==0?sign:-sign)*r.nextInt(1,3);
                        dz=dx*dx==4 ? 2 : 3;
                    }
                    case SKY_STEPS -> { y=i/2; dz=2; dx=r.nextBoolean()?sign:0; }
                    case FLAT_BEND -> { dx=(i%3==0?2*sign:0); dz=(i%3==0?0:3); }
                    case FENCE_BENDS -> { dx=sign*r.nextInt(-1,2); dz=2; }
                    case MIXED_POSTS -> {
                        dx=(i%2==0?sign:-sign)*r.nextInt(2);
                        dz=2;
                        post=switch(r.nextInt(4)) { case 0 -> FENCE; case 1 -> WALL; case 2 -> PANE; default -> STONE; };
                    }
                    case ZIGZAG -> { dx=(i%2==0?sign:-sign)*r.nextInt(1,3); dz=2; }
                    case CORNER -> { if (i%3==0) { dx=sign*2; dz=0; } else dz=2; }
                    case SLAB_HOPS -> { dz=2; post=i%2==0?SLAB:STONE; }
                    case LOW_BEAM -> {
                        dz=2;
                        for (int j=0;j<=2;j++) grid.put(x,3,z+j,STONE);
                    }
                    default -> {}
                }
                x+=dx;
                z+=dz;
                post(x,y,z,post);
                if (kind==Kind.FLAT_BEND) grid.put(x-sign,y-1,z,STONE);
            }
        }
        Body b=new Body();
        b.x=r.nextDouble(0.37,0.63);
        b.y=guide.y(0);
        b.z=climb ? r.nextDouble(-0.98,0.68) : r.nextDouble(0.32,0.67);
        if (kind==Kind.ASCENT_LINE || kind==Kind.LOW_STEP) b.z=r.nextDouble(0.3,0.64);
        b.ground=b.vertical=true;
        b.vy=-0.08*0.98f;
        if (r.nextInt(3)!=0) {
            b.vx=r.nextDouble(-0.055,0.055);
            b.vz=r.nextDouble(-0.015,climb?0.285:0.115);
            b.previousForward=b.sprint=true;
        }
        if (r.nextInt(6)==0) b.walkSpeed=0.14f;
        if (climb && r.nextInt(6)==0) b.sprintAllowed=b.sprint=false;
        if (kind==Kind.SINGLE_RISE && r.nextInt(4)==0) b.jumpBoost=1;
        if (kind.ordinal()>=Kind.POST_SWITCH.ordinal() && kind!=Kind.LOW_STEP) {
            if (r.nextInt(8)==0) b.jumpBoost=r.nextInt(1,3);
            if (r.nextInt(4)==0) b.walkSpeed=r.nextFloat(0.09f,0.131f);
            if (r.nextInt(4)==0) b.sprintTriggerTime=r.nextInt(1,8);
        }
        return b;
    }

    /** Let the desktop player and the ghost use identical geometry and
     * equipment. Random velocities used for training are deliberately reset. */
    static Episode practice(Kind kind,long seed,int lane,Trials.Loadout kit) {
        FlightLab lab=new FlightLab();
        lab.build(kind,seed,lane);
        Episode e=new Episode(seed,Course.Split.validation,lane);
        lab.grid.visit(e.course.world::put);
        e.course.kind=Course.Kind.FLAT;
        e.course.kit=kit;
        e.course.low=lab.guide.y(0);
        e.course.limit=300+lab.guide.last()*60;
        e.guide.start(lab.guide.x(0),lab.guide.y(0),lab.guide.z(0));
        for (int i=1;i<=lab.guide.last();i++) {
            e.guide.add(lab.guide.x(i),lab.guide.y(i),lab.guide.z(i));
            e.course.low=Math.min(e.course.low,lab.guide.y(i));
        }
        Body b=new Body();
        b.x=e.guide.x(0);
        b.y=e.guide.y(0);
        b.z=e.guide.z(0);
        b.vy=-b.gravity*b.airDrag(0.98f);
        b.ground=b.vertical=true;
        Loadouts.apply(b,kit);
        e.start(b);
        return e;
    }

    static boolean climb(Kind k) {
        return switch(k) {
            case STAIRCASE,TERRACES,SINGLE_RISE,RISING_TURN,LOW_STEP,ASCENT_LINE,ICE_STEP -> true;
            default -> false;
        };
    }

    private static final String COLUMNS="kind\tmaps\tfinished\tproposals\tlandings\ttop_valid\tfirst_three\tchecks\tticks\tunsolved\tcontacts\tfalls\ttop_optimal";

    /** Every label evaluates every alternative at the identical observed state. */
    private int labels(Body b, Flight.Target target) {
        int best=-1;
        for (int id=0;id<cost.length;id++) {
            double value=flight.evaluate(b,target,id,null);
            cost[id]=value;
            if (Double.isFinite(value) && (best<0 || cost[best]>value)) best=id;
        }
        return best;
    }

    private void sample(DataOutputStream data, int lane, Kind kind, Body b, Flight.Target target) throws IOException {
        row.clear();
        row.putFloat(lane+SAMPLE_OFFSET).putFloat(kind.ordinal());
        for (float x:flight.observe(b,target)) row.putFloat(x);
        for (double c:cost) row.putFloat((float)c);
        data.write(row.array());
    }

    private boolean map(long seed,int lane,CadenceModel.Session model,boolean oracle,DataOutputStream data, StringBuilder replay) throws IOException {
        Kind kind=KINDS[lane%KINDS.length];
        Body b=build(kind,seed,lane);
        sim.reset(b);
        stats[0]++;
        if (replay!=null) begin(replay,grid,guide,kind.name(),lane,seed,b,
                oracle ? "Simulated expert" : model==null ? "Fixed order" : "Cadence-1 Flight");
        // An optional exit waypoint describes the desired momentum at touchdown.
        int end=TUNNELS ? 2 : COVERED ? 1 : guide.last();
        int shownTarget=end;
        for (int i=BENDS ? 2:1;i<=end;i++) {
            Flight.Target initial=Flight.Target.of(guide,i,!climb(kind),grid);
            if (BENDS && !Boolean.getBoolean("flight.straight")) initial=initial.bend(guide,i,grid);
            Flight.Target target=initial;
            if (COVERED) {
                // Try the same runouts in the same order as the live controller.
                // A distant aim can be impossible under a two-block ceiling
                // even though a shorter jump lands cleanly on the first tread.
                aims.clear();
                flight.targets(b,guide,false,t -> {
                    aims.add(t);
                    return false;
                });
                if (aims.isEmpty()) throw new IllegalStateException("Missing covered step at lane "+lane);
            }
            stats[2]++;
            int best=-1;
            boolean chosen=false;
            long noise=41*seed+101L*lane+17L*i;
            Flight.Aim live=!oracle && MOUSE>0 ? mouse(noise,MOUSE) : null;
            for (int aim=0;aim<(COVERED ? aims.size() : 1);aim++) {
                if (COVERED) target=aims.get(aim);
                best=oracle || data!=null ? labels(b,target) : -1;
                if (oracle) {
                    // During training, also collect observations after valid but
                    // imperfect jumps. Never perturb a validation or test rollout.
                    int id=best;
                    if (data!=null && EXPLORE && best>=0) {
                        SplittableRandom rng=new SplittableRandom(seed*113+lane*991L+i);
                        if (rng.nextDouble()<0.4) {
                            int seen=0;
                            for (int a=0;a<cost.length;a++) {
                                if (cost[a]<cost[best]+2.75 && rng.nextInt(++seen)==0) id=a;
                            }
                        }
                    }
                    chosen=best>=0 && Double.isFinite(flight.evaluate(b,target,id,plan));
                    plan.rank=0;
                } else {
                    if (model!=null) {
                        float[] prediction=approach==null ? model.logits(flight.observe(b,target))
                                : flight.scores(b,target,model,approach);
                        System.arraycopy(prediction,0,scores,0,scores.length);
                    } else {
                        // A fixed order without any fitted parameters.
                        for (int p=0;p<scores.length;p++) scores[p]=-p;
                    }
                    chosen=flight.choose(b,target,scores,true,plan,live==null ? null : ()->mouse(noise,MOUSE));
                }
                if (chosen) break;
            }
            if (!chosen && walking!=null) {
                // The last attempt used the nearest tread. The walk and jump
                // rankings are both computed at the original player position.
                Frame frame=new Frame();
                guide.update(b,grid,frame,true);
                chosen=flight.setup(b,target,frame,walking.logits(frame.vector),scores,true,plan,
                        live==null ? null : ()->mouse(noise,MOUSE));
            }
            if (data!=null) sample(data,lane,kind,b,target);
            if (!chosen) {
                if (Boolean.getBoolean("flight.failures")) {
                    System.err.printf(Locale.ROOT,"%s lane=%d leg=%d/%d pos=%.3f/%.3f/%.3f v=%.3f/%.3f d=%.3f dy=%.2f sprint=%b speed=%.2f boost=%d%n",
                            kind,lane,i,guide.last(),b.x,b.y,b.z,b.vx,b.vz,target.distance(b),target.y()-b.y,b.canSprint(),b.walkSpeed,b.jumpBoost);
                }
                stats[8]++;
                return false;
            }
            if (plan.setupSteps()==0 && plan.rank==0) stats[4]++;
            if (plan.setupSteps()==0 && plan.rank<3) stats[5]++;
            if (best>=0 && plan.id==best) stats[11]++;
            stats[6]+=plan.setupSteps()==0 ? plan.rank+1 : Flight.ACTIONS+plan.setupChecks;
            double floor=b.y;
            if (replay!=null) {
                shownTarget=i;
                if (COVERED) {
                    // An offset within this tread can be the chosen aim.
                    // Points beyond it only specify the exit direction.
                    for (int p=1;p<=guide.last();p++) {
                        if (guide.y(p)==target.y() && Math.hypot(guide.x(p)-target.x(),guide.z(p)-target.z())<.5) {
                            shownTarget=p;
                            break;
                        }
                    }
                }
            }
            for (int j=0;j<plan.length;j++) {
                Keys k=plan.inputs[j];
                if (live!=null && live.turn(plan.requested[j])!=k.yaw()) throw new AssertionError("mouse drift");
                if (AUDIT && (!flight.safe(b,plan,j,k,k.yaw(),floor) || plan.difference(j,b)>1e-7)) {
                    throw new AssertionError(kind+" "+lane+" leg="+i+" step="+j+" id="+plan.id);
                }
                if (!k.sprint()) b.sprint=false;
                sim.step(k);
                stats[7]++;
                if (b.horizontal) stats[9]++;
                if (replay!=null) tick(replay,b,k,shownTarget,plan,j+1);
            }
            if (!b.ground || Math.abs(b.y-target.y())>0.025 || target.distance(b)>0.67) {
                stats[10]++;
                return false;
            }
            stats[3]++;
        }
        // Keep the slide after landing visible in the late-step gallery.
        // Evaluation measures through touchdown for every policy.
        if (replay!=null && (BRAKE || DRY || BENDS || COVERED)) {
            for (int i=0;i<18;i++) {
                b.sprint=false;
                sim.step(Keys.NONE);
                tick(replay,b,Keys.NONE,shownTarget,plan,plan.length+i+1);
            }
        }
        stats[1]++;
        return true;
    }

    static void begin(StringBuilder out,GridWorld grid,Guide guide,String kind,int lane,long seed,Body b,String policy) {
        out.append("{\"version\":1,\"course\":\"").append(kind)
                .append("\",\"policy\":\"").append(policy).append("\",\"source\":\"simulator\",\"split\":\"parkour\"")
                .append(",\"lane\":").append(lane).append(",\"seed\":\"").append(seed).append("\",\"tps\":20,\"boxes\":[");
        var box=new baritone.pathing.sim.BoxList();
        grid.visit((x,y,z,m)->{
            box.clear();
            grid.boxes(x,y,z,box);
            for (int i=0;i<box.size();i++) {
                if (out.charAt(out.length()-1)==']') out.append(',');
                out.append('[');
                for (int j=0;j<6;j++) out.append(box.get(i,j)).append(',');
                out.append('"').append(m).append("\"]");
            }
        });
        out.append("],\"route\":[");
        for (int i=0;i<=guide.last();i++) {
            if (i!=0) out.append(',');
            out.append('[').append(guide.x(i)).append(',').append(guide.y(i)).append(',').append(guide.z(i)).append(']');
        }
        out.append("],\"ticks\":[");
        tick(out,b,Keys.NONE,1,null,0);
    }

    static void tick(StringBuilder out,Body b,Keys k,int i,Flight.Plan p,int at) {
        if (p!=null) out.append(',');
        String key=k.forward()==0 ? "Coast" : k.forward()<0 ? "Brake" : k.sprint()?"Sprint":"Walk";
        if (k.left()!=0) key+=k.left()>0 ? " + Left":" + Right";
        out.append("{\"x\":").append(b.x).append(",\"y\":").append(b.y).append(",\"z\":").append(b.z)
                .append(",\"vx\":").append(b.vx).append(",\"vy\":").append(b.vy).append(",\"vz\":").append(b.vz)
                .append(",\"height\":").append(b.height).append(",\"ground\":").append(b.ground).append(",\"sprint\":").append(b.sprint)
                .append(",\"yaw\":").append(k.yaw()).append(",\"pitch\":0,\"action\":\"").append(p==null ? "Start" : key)
                .append(k.jump()?" + Jump":"").append("\",\"index\":").append(i-1).append(",\"target\":").append(i);
        if (p==null) out.append(",\"contactsRecorded\":true");
        else {
            if (b.horizontal) out.append(",\"contact\":\"").append(b.minor?"minor":"wall").append("\"");
            if (COVERED) out.append(",\"aim\":[").append(p.target.x()).append(',')
                    .append(p.target.y()).append(',').append(p.target.z()).append(']');
            if (at>0 && at<=p.setupSteps()) out.append(",\"event\":\"Setup stride ").append(at).append("\"");
            if (k.jump()) out.append(",\"event\":\"Jump ").append(BENDS || COVERED ? 1 : i)
                    .append(" · choice ").append(p.rank+1).append("\"");
        }
        if (p!=null && at<p.length) {
            // Only points in the committed maneuver are known before touchdown.
            out.append(",\"preview\":[");
            for (int t=at+1;t<=p.length;t++) {
                if (t>at+1) out.append(',');
                out.append(Math.round((p.x[t]-b.x)*256)).append(',')
                        .append(Math.round((p.y[t]-b.y)*256)).append(',')
                        .append(Math.round((p.z[t]-b.z)*256));
            }
            out.append(']');
        }
        out.append('}');
    }

    private static void print(String kind,int[] counts) {
        StringBuilder s=new StringBuilder(kind);
        for (int n:counts) s.append('\t').append(n);
        System.out.println(s);
    }

    private static CadenceModel read(String path) throws IOException {
        try (InputStream in=Files.newInputStream(Path.of(path))) { return CadenceModel.readFlight(in); }
    }

    private static void verify(String modelPath,String path) throws IOException {
        CadenceModel model=read(modelPath);
        CadenceModel.Session session=model.new Session();
        int n=0;
        double max=0;
        try (BufferedReader input=Files.newBufferedReader(Path.of(path))) {
            String line;
            while ((line=input.readLine())!=null) {
                String[] fields=line.split(" ");
                if (fields.length!=Flight.INPUTS+Flight.ACTIONS) throw new AssertionError("Row width");
                float[] obs=new float[Flight.INPUTS];
                for (int i=0;i<obs.length;i++) obs[i]=Float.parseFloat(fields[i]);
                float[] scores=session.logits(obs);
                int got=0,want=0;
                for (int i=0;i<scores.length;i++) {
                    float ref=Float.parseFloat(fields[obs.length+i]);
                    max=Math.max(max,Math.abs(ref-scores[i]));
                    if (scores[i]>scores[got]) got=i;
                    if (ref>Float.parseFloat(fields[obs.length+want])) want=i;
                }
                if (got!=want) throw new AssertionError("Top prediction mismatch on row "+n);
                n++;
            }
        }
        if (n==0 || !(max<0.001)) throw new AssertionError("Invalid reference error "+max);
        System.out.println(n+" matching Flight predictions, max error "+max+", parameters "+model.parameters());
    }

    private void checkOblique(CadenceModel.Session actor) {
        for (int side=0;side<8;side++) {
            int dx=((side&1)==0 ? 1:-1)*((side&4)==0 ? 3:1);
            int dz=((side&2)==0 ? 1:-1)*((side&4)==0 ? 1:3);
            grid.clear();
            grid.put(0,-1,0,STONE);
            grid.put(dx,0,dz,STONE);
            Body b=new Body();
            b.x=b.z=.5;
            b.ground=b.vertical=true;
            b.vy=-.08*.98f;
            guide.start(.5,0,.5);
            guide.add(.5+dx,1,.5+dz);
            Flight.Target target=Flight.Target.of(guide,1,true,grid);
            float[] rank=actor.logits(flight.observe(b,target));
            if (flight.targets(b,guide,false,t -> true)
                    || !flight.targets(b,guide,true,t -> t.precise() && flight.choose(b,t,rank,true,plan))) {
                throw new AssertionError("Oblique takeoff "+side);
            }
            grid.put(dx,0,dz,AIR);
            if (flight.safe(b,plan,0,plan.inputs[0],0,0)) throw new AssertionError("Gone before takeoff");
            grid.put(dx,0,dz,STONE);
            sim.reset(b);
            for (int i=0;i<plan.length;i++) {
                Keys k=plan.inputs[i];
                if (!flight.safe(b,plan,i,k,0,0)) throw new AssertionError("Unsafe diagonal "+side+" tick "+i);
                if (!k.sprint()) b.sprint=false;
                sim.step(k,0);
                if (b.horizontal) throw new AssertionError("Clipped diagonal "+side);
            }
            if (!b.ground || b.y!=1 || Math.floor(b.x)!=dx || Math.floor(b.z)!=dz) {
                throw new AssertionError("Missed diagonal "+side);
            }
        }
        System.out.println("8 mirrored uphill 3-by-1 jumps and landing removal checks passed");
    }

    private void checkHillside(CadenceModel jumps) {
        // Hollow, first 26.4 client landing at tick 111 of the recorded
        // route through (304,69,264). The inside corner is a block high
        // and the outside shoulder is one below the intended landing.
        grid.clear();
        String[] heights={"113220000","123222000","233222000","234322222","234333222","234433333","234444444"};
        for (int z=0;z<heights.length;z++) {
            for (int x=0;x<heights[z].length();x++) {
                for (int y=0;y<heights[z].charAt(x)-'0';y++) grid.put(x-2,y-3,z-2,STONE);
            }
        }
        guide.start(0.5,0,0.5);
        guide.add(1.5,0,1.5);
        guide.add(2.5,0,2.5);
        guide.add(3.5,0,2.5);
        guide.add(4.5,0,3.5);
        guide.add(5.5,0,3.5);
        Guide turn=RacingLine.corners(grid,guide);
        Body b=new Body();
        b.x=0.08499073523194;
        b.z=0.5218422484015;
        b.ground=b.vertical=b.sprint=b.previousForward=true;
        b.vx=0.25542581586134605;
        b.vy=-0.0784000015258789;
        b.vz=-5.396127231793073E-4;
        turn.update(b,grid,new Frame(),false);
        var actor=jumps.new Session();
        var bank=new Flight(grid,guide);
        if (!bank.targets(b,turn,false,t -> bank.choose(b,t,actor.logits(bank.observe(b,t)),true,plan))) {
            throw new AssertionError("No takeoff around the hillside");
        }
        sim.reset(b);
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            if (!bank.safe(b,plan,i,k,-76,0)) throw new AssertionError("Rejected hillside tick "+i);
            if (!k.sprint()) b.sprint=false;
            sim.step(k,-76);
            if (b.horizontal) throw new AssertionError("Caught hillside at "+i);
        }
        if (!b.ground || b.y!=0 || b.x<1 || b.z<1) throw new AssertionError("Missed hillside");
        System.out.println("Hollow corner cleared in "+plan.length+" ticks without wall contact");
    }

    private void checkPreview(CadenceModel movement,CadenceModel jumps) {
        checkHillside(jumps);
        checkDropPreview(movement,jumps);
        Trajectory view=new Trajectory(grid,guide,movement,jumps);
        var actor=jumps.new Session();
        for (Material m:new Material[]{FENCE,WALL,PANE,STONE}) {
            grid.clear();
            Body b=new Body();
            b.x=b.z=0.5;
            b.y=base(m)*0.5;
            b.vy=-0.0784;
            b.vertical=b.ground=true;
            guide.start(b.x,b.y,b.z);
            grid.put(0,-1,0,m);
            grid.put(0,-1,3,m);
            grid.put(0,-1,5,m);
            guide.add(b.x,b.y,3.5);
            guide.add(b.x,b.y,5.5);
            if (flight.targets(b,guide,false,t -> true)) throw new AssertionError("disabled parkour");
            if (!flight.targets(b,guide,true,t -> flight.choose(b,t,actor.logits(flight.observe(b,t)),true,plan))) {
                throw new AssertionError("missing launch "+m);
            }
            sim.reset(b);
            for (int i=0;i<plan.length;i++) {
                Keys input=plan.inputs[i];
                double speed=b.vz;
                view.predict(b,input,0,guide.y(0),guide,true,plan,i,true,true,true);
                if (view.size()<plan.length-i+1 || view.z(0)!=b.z || guide.index()!=0 || speed!=b.vz) {
                    throw new AssertionError("forecast disturbed playback "+m+" "+i);
                }
                if (i==plan.length-1) {
                    if (view.z(view.size()-1)<5) throw new AssertionError("invisible second jump "+m);
                    grid.put(0,-1,4,LAVA);
                    view.predict(b,input,0,guide.y(0),guide,true,plan,i,true,true,true);
                    if (view.z(view.size()-1)>4) throw new AssertionError("stale second jump "+m);
                    grid.put(0,-1,4,AIR);
                }
                if (!input.sprint()) b.sprint=false;
                sim.step(input,0);
                if (b.x!=view.x(1) || b.y!=view.y(1) || b.z!=view.z(1)) throw new AssertionError("wrong first point");
            }
        }
        System.out.println("Two-maneuver previews follow all four landings, respect new hazards and leave control state unchanged");
    }

    private void checkDropPreview(CadenceModel movement,CadenceModel jumps) {
        for (int depth=2;depth<=3;depth++) {
            grid.clear();
            guide.start(0.5,0,0.5);
            grid.put(0,-1,0,STONE);
            for (int i=1;i<=12;i++) {
                grid.put(0,-1-depth,i,STONE);
                guide.add(0.5,-depth,i+0.5);
            }
            Body b=new Body();
            b.ground=true;
            b.x=0.5;
            b.z=0.99;
            b.vz=0.153;
            b.vy=-0.0784;
            Keys step=new Keys(1,0,false,true,false,0,0);
            MotionGuard allowed=new MotionGuard(grid,true,guide,depth);
            Trajectory view=new Trajectory(grid,guide,movement,jumps,allowed);
            view.predict(b,step,0,0,guide,true,plan,-1,true,true,true);
            if (view.size()<3 || view.y(view.size()-1)!=-depth) throw new AssertionError("lost descent "+depth);
            grid.put(0,-depth-1,1,LAVA);
            view.predict(b,step,0,0,guide,true,plan,-1,true,true,true);
            if (view.size()>1) throw new AssertionError("preview reached changed ledge");
        }
    }

    // A reproducible stress test with up to one degree of look offset.
    // The game supplies an exact fork of LookBehavior's processor instead.
    static Flight.Aim mouse(long seed,float units) {
        SplittableRandom jitter=new SplittableRandom(seed);
        return new Flight.Aim() {
            private float yaw;

            public float turn(Keys k) {
                float goal=k.forward()==0 ? yaw : k.yaw();
                float delta=(float)Math.IEEEremainder(goal-yaw,360);
                double offset=jitter.nextDouble(-1,1);
                if (Math.abs(offset)<.2) offset*=4;
                yaw+=units*Math.round((delta+(float)offset)/units);
                return yaw;
            }
        };
    }

    private int checkSlipperyApproach() {
        int checks=0;
        for (Material ice:new Material[]{ICE,PACKED_ICE,BLUE_ICE}) {
            // A low shelf in the gap can catch a short jump and leave
            // the player's toes against the far bank. A long jump needs
            // to arrive at the upper height and retain a safe runout.
            grid.clear();
            guide.start(.5,0,-1.5);
            for (int z=-2;z<=0;z++) {
                grid.put(0,-1,z,ice);
                if (z>-2) guide.add(.5,0,z+.5);
            }
            grid.put(0,-2,3,STONE);
            for (int z=4;z<=6;z++) {
                grid.put(0,-1,z,STONE);
                guide.add(.5,0,z+.5);
            }
            Body b=new Body();
            b.x=.64;
            b.z=-.285;
            b.vx=-.003;
            b.vz=.147;
            b.vy=-.0784;
            b.ground=b.vertical=true;
            guide.update(b,grid,new Frame(),false);
            Flight takeoff=new Flight(grid,guide);
            if (takeoff.targets(b,guide,false,t->true)) throw new AssertionError("Unpermitted ice gap");
            if (!takeoff.targets(b,guide,true,t->takeoff.choose(b,t,scores,true,plan))
                    || plan.target.z()!=4.5 || !plan.target.precise()) {
                throw new AssertionError("No jump from "+ice);
            }
            sim.reset(b);
            for (int i=0;i<plan.length;i++) {
                Keys k=plan.inputs[i];
                if (!takeoff.safe(b,plan,i,k,k.yaw(),0)) throw new AssertionError("Icy lip "+ice);
                if (!k.sprint()) b.sprint=false;
                sim.step(k);
                if (b.horizontal) throw new AssertionError("Clipped dry bank from "+ice);
            }
            if (!b.ground || b.y!=0 || Math.floor(b.z)!=4) throw new AssertionError("Landed low from "+ice);
            checks+=3;
        }
        return checks;
    }

    private int checkIceStep() {
        int checks=0;
        for (Material ice:new Material[]{ICE,PACKED_ICE,BLUE_ICE}) {
            grid.clear();
            guide.start(.5,0,.5);
            for (int z=-3;z<=0;z++) grid.put(0,-1,z,ice);
            grid.put(0,0,1,STONE);
            guide.add(.5,1,1.5);
            Body initial=new Body();
            initial.x=.5;
            initial.z=.31;
            initial.vz=.285;
            initial.vy=-.08*.98f;
            initial.sprint=initial.previousForward=initial.vertical=initial.ground=true;
            Flight.Target target=Flight.Target.of(guide,1,false,grid);
            // Both conventional takeoffs touch the front face in the client.
            if (Double.isFinite(flight.evaluate(initial,target,0,plan))
                    || Double.isFinite(flight.evaluate(initial,target,24,plan))) {
                throw new AssertionError("Unbraked approach reached the step on "+ice);
            }
            for (int seed:new int[]{11,37,199}) {
                Body b=initial.copy();
                Flight.Aim live=mouse(seed,.15f);
                if (!flight.choose(b,target,scores,true,plan,()->mouse(seed,.15f))
                        || !plan.sprintJump || Math.abs(plan.inputs[0].yaw())<100) {
                    throw new AssertionError("Missing counter impulse on "+ice);
                }
                sim.reset(b);
                for (int i=0;i<plan.length;i++) {
                    Keys k=plan.inputs[i];
                    if (k.yaw()!=live.turn(plan.requested[i]) || !flight.safe(b,plan,i,k,k.yaw(),0)) {
                        throw new AssertionError("Mouse turn changed the takeoff on "+ice);
                    }
                    if (!k.sprint()) b.sprint=false;
                    sim.step(k);
                    if (b.horizontal) throw new AssertionError("Foot contact on "+ice);
                }
                if (!b.ground || b.y!=1) throw new AssertionError("Missed step from "+ice);
                checks++;
            }
            initial.sprintAllowed=initial.sprint=false;
            if (flight.choose(initial,target,scores,true,plan) && plan.sprintJump) {
                throw new AssertionError("Disallowed sprint takeoff on "+ice);
            }
            checks++;
        }
        return checks;
    }

    private int checkDryBrake() {
        grid.clear();
        grid.put(0,-1,0,STONE);
        grid.put(0,0,1,STONE);
        Flight.Target goal=new Flight.Target(.5,1,1.5,.5,1,1.5,false,STONE);
        for (int side:new int[]{-1,1}) {
            Body b=new Body();
            b.x=.5+.06*side;
            b.z=.634;
            b.vx=-.008*side;
            b.vz=.18;
            b.vy=-.08*.98f;
            b.ground=b.vertical=true;
            if (Double.isFinite(flight.evaluate(b,goal,24,plan))) {
                throw new AssertionError("Plain backward jump should press into the step");
            }
            float[] order=new float[Flight.ACTIONS];
            order[side<0 ? 152:153]=1;
            if (!flight.choose(b,goal,order,true,plan,()->mouse(62,.15f))
                    || plan.approach()!=1 || plan.inputs[0].jump() || !plan.inputs[0].sprint()
                    || !plan.inputs[1].jump() || plan.inputs[1].sprint()) {
                throw new AssertionError("Missed the ground brake on a short dry approach");
            }
            Body blocked=b.copy();
            grid.put(0,2,1,STONE);
            if (flight.safe(blocked,plan,0,plan.inputs[0],0,0)) {
                throw new AssertionError("Retained a brake after the ceiling changed");
            }
            grid.put(0,2,1,AIR);
            sim.reset(b);
            for (int i=0;i<plan.length;i++) {
                Keys k=plan.inputs[i];
                if (!flight.safe(b,plan,i,k,k.yaw(),0)) throw new AssertionError("Unstable dry arc at "+i);
                if (!k.sprint()) b.sprint=false;
                sim.step(k);
                if (b.horizontal) throw new AssertionError("Clipped the dry step");
            }
            if (!b.ground || b.y!=1) throw new AssertionError("Missed the dry step");
        }
        return 2;
    }

    private int checkBends() {
        // Exercise the same discovery path as the client, including
        // detecting the inside wall and rechecking a committed landing.
        SplittableRandom random=new SplittableRandom(3557819);
        Set<Integer> bearings=new HashSet<>();
        int clean=0,walking=0;
        for (int lane=0;lane<256;lane++) {
            grid.clear();
            Body b=bend(random);
            Guide route=RacingLine.corners(grid,guide);
            long noise=13007L*lane;
            if (!flight.targets(b,route,false,t->t.bent()
                    && flight.choose(b,t,scores,true,plan,()->mouse(noise,.15f)))) continue;
            int lead=plan.approach();
            if (lead<1 || lead>8 || !plan.target.bent() || !plan.inputs[lead].jump()) {
                throw new AssertionError("Invalid rising turn at lane "+lane);
            }
            int x=(int)Math.floor(route.x(2)),z=(int)Math.floor(route.z(2));
            int fromX=(int)Math.floor(route.x(0)),fromZ=(int)Math.floor(route.z(0));
            bearings.add(27*fromX+9*fromZ+3*x+z);
            if (!b.sprintAllowed) walking++;
            grid.put(x,2,z,STONE);
            if (flight.safe(b,plan,0,plan.inputs[0],0,0)) {
                throw new AssertionError("Obstructed exit at lane "+lane);
            }
            grid.put(x,2,z,AIR);
            sim.reset(b);
            for (int i=0;i<plan.length;i++) {
                Keys k=plan.inputs[i];
                if (!b.sprintAllowed && k.sprint() || !flight.safe(b,plan,i,k,k.yaw(),0)) {
                    throw new AssertionError("Unsafe rising turn at lane "+lane+" tick "+i);
                }
                if (!k.sprint()) b.sprint=false;
                sim.step(k);
                if (b.horizontal || plan.difference(i+1,b)>1e-7) throw new AssertionError("Corner contact or drift");
            }
            if (!b.ground || b.y!=1) throw new AssertionError("Missed raised tunnel");
            clean++;
        }
        if (bearings.size()!=8 || clean<240 || walking<16) {
            throw new AssertionError("Too few clean turns "+clean+" bearings "+bearings.size()+" walking "+walking);
        }
        return clean;
    }

    // Use the same neural selection and mouse quantization as a live
    // departure. A previously safe choice must expire if its tread changes.
    private void checkCovered(CadenceModel.Session general,CadenceModel.Session specialist,CadenceModel.Session walking) {
        SplittableRandom random=new SplittableRandom(6192807);
        Set<Integer> bearings=new HashSet<>();
        int clean=0,rolling=0,slow=0,boosted=0,extra=0,declined=0;
        Frame frame=new Frame();
        for (int lane=0;lane<512;lane++) {
            grid.clear();
            Body b=covered(random);
            // Keep the original coverage and add more boosted launches at a low roof.
            if (lane>=256) b.jumpBoost=1;
            long noise=17341L*lane;
            if (!flight.targets(b,guide,false,t -> flight.choose(b,t,
                    flight.scores(b,t,general,specialist),true,plan,()->mouse(noise,.15f)))) {
                declined++;
                var goal=Flight.Target.of(guide,1,false,grid);
                guide.update(b,grid,frame,true);
                float[] actions=walking.logits(frame.vector);
                float[] jumps=specialist.logits(flight.observe(b,goal));
                float[] original=actions.clone(),order=jumps.clone();
                boolean ok=flight.setup(b,goal,frame,actions,jumps,true,plan,()->mouse(noise,.15f));
                if (!Arrays.equals(actions,original) || !Arrays.equals(jumps,order)) {
                    throw new AssertionError("Stride search consumed a network output");
                }
                if (!ok) continue;
                if (plan.setupSteps()<1 || plan.setupSteps()>2 || plan.setupSteps()>plan.approach()) {
                    throw new AssertionError("Missing preparation strides at "+lane);
                }
                extra++;
            } else if (plan.setupSteps()!=0) throw new AssertionError("Stale stride count");
            Flight.Aim aim=mouse(noise,.15f);
            for (int i=0;i<plan.length;i++) {
                if (aim.turn(plan.requested[i])!=plan.inputs[i].yaw()
                        || i<plan.approach() && plan.inputs[i].jump()) {
                    throw new AssertionError("Incorrect climb input at "+lane+"/"+i);
                }
            }
            if (plan.target.y()!=1 || plan.target.bent() || !plan.inputs[plan.approach()].jump()) {
                throw new AssertionError("Incorrect covered target at "+lane);
            }
            int x=(int)Math.floor(guide.x(1)),z=(int)Math.floor(guide.z(1));
            bearings.add(3*x+z);
            if (!b.canSprint()) slow++;
            if (b.jumpBoost>0) boosted++;
            if (!plan.target.terminal()) rolling++;
            sim.reset(b);
            for (int i=0;i<plan.length;i++) {
                Keys k=plan.inputs[i];
                if (!b.canSprint() && k.sprint() || !flight.safe(b,plan,i,k,k.yaw(),0)) {
                    throw new AssertionError("Unsafe covered climb at "+lane+" tick "+i);
                }
                if (i==0 || i==plan.approach()+1) {
                    // A closing gate immediately after takeoff and a missing
                    // landing before committing must both invalidate the jump.
                    int u=(int)Math.floor(plan.x[plan.length]),v=(int)Math.floor(plan.z[plan.length]);
                    if (i==0) {
                        for (int j=1;j<=4;j++) grid.put(j*x,0,j*z,AIR);
                    } else grid.put(u,1,v,STONE);
                    if (flight.safe(b,plan,i,k,k.yaw(),0)) {
                        throw new AssertionError("Stale covered climb at "+lane+" tick "+i);
                    }
                    if (i==0) {
                        for (int j=1;j<=4;j++) grid.put(j*x,0,j*z,STONE);
                    } else grid.put(u,1,v,AIR);
                }
                if (!k.sprint()) b.sprint=false;
                sim.step(k);
                if (b.horizontal || plan.difference(i+1,b)>1e-7) throw new AssertionError("Covered climb contact or drift");
            }
            if (!b.ground || b.y!=1) throw new AssertionError("Missed covered tread");
            clean++;
        }
        if (bearings.size()!=4 || clean<450 || slow<15 || boosted<200 || rolling<165 || extra<1) {
            throw new AssertionError("Covered climbs "+clean+" directions "+bearings.size()
                    +" walking "+slow+" boosted "+boosted+" continuing "+rolling+" extra "+extra);
        }
        System.out.println(clean+" low-ceiling climbs ("+extra+" extra of "+declined+" declines),"
                +" with missing landings and newly blocked exits rejected");
    }

    private void check() {
        int checks=checkSlipperyApproach()+checkIceStep()+checkDryBrake()+checkBends();
        Body boosted=build(Kind.FENCE_DROP,4380571,8);
        Flight.Target lower=Flight.Target.of(guide,1,true,grid);
        boosted.safeFallDistance=5;
        if (boosted.jumpBoost!=2 || lower.y()!=boosted.y-1 || !flight.choose(boosted,lower,scores,true,plan)
                || !flight.safe(boosted,plan,0,plan.inputs[0],0,boosted.y)) {
            throw new AssertionError("Jump Boost II should clear a one-block drop");
        }
        boosted.jumpBoostTicks=plan.length;
        if (flight.safe(boosted,plan,0,plan.inputs[0],0,boosted.y)) throw new AssertionError("expiring Jump Boost");
        boosted.jumpBoostTicks=200;
        boosted.safeFallDistance=3;
        if (flight.choose(boosted,lower,scores,true,plan)) throw new AssertionError("reduced safe fall attribute");
        checks+=3;
        for (Material surface:new Material[]{FENCE,WALL,PANE,STONE,ICE,PACKED_ICE,BLUE_ICE}) {
            grid.clear();
            grid.put(0,-1,0,surface);
            grid.put(0,-1,3,surface);
            double height=base(surface)*0.5;
            Body b=new Body();
            b.x=b.z=0.5;
            b.y=height;
            b.vy=-0.0784;
            b.vertical=b.ground=true;
            guide.start(b.x,b.y,b.z);
            guide.add(0.5,height,3.5);
            Flight.Target post=Flight.Target.of(guide,1,true,grid);
            if (post.surface()!=surface || !flight.choose(b,post,scores,true,plan)
                    || !flight.safe(b,plan,0,plan.inputs[0],0,height)) throw new AssertionError("Open post "+surface);
            checks++;
            if (flight.choose(b,Flight.Target.of(guide,1,false,grid),scores,true,new Flight.Plan())) {
                throw new AssertionError("Gap without permission "+surface);
            }
            checks++;
            for (Material m:new Material[]{LAVA, WATER, UNKNOWN, COBWEB, BERRY, POWDER_SNOW}) {
                grid.put(0,-1,1,m);
                if (flight.safe(b,plan,0,plan.inputs[0],0,height)
                        || flight.choose(b,post,scores,true,new Flight.Plan())) throw new AssertionError("Hazard "+surface+" "+m);
                grid.put(0,-1,1,AIR);
                checks++;
            }
            if (surface==STONE) {
                Flight approved=new Flight(grid,guide);
                for (int i=1;i<=2;i++) {
                    grid.put(0,-2,i,STONE);
                    grid.put(0,-1,i,WATER,2+i);
                }
                if (flight.safe(b,plan,0,plan.inputs[0],0,height)
                        || !approved.safe(b,plan,0,plan.inputs[0],0,height)
                        || !approved.choose(b,post,scores,true,new Flight.Plan())) {
                    throw new AssertionError("A ford jump requires both dry banks on the guide");
                }
                checks+=3;
                for (Material m:new Material[]{AIR,LAVA,WATER,UNKNOWN}) {
                    grid.put(0,-2,1,m);
                    if (approved.safe(b,plan,0,plan.inputs[0],0,height)) throw new AssertionError("Missing stream bed "+m);
                    checks++;
                }
                grid.put(0,-2,1,STONE);
                for (int level:new int[]{0,8,MotionWorld.BUBBLE_UP,MotionWorld.BUBBLE_DOWN}) {
                    grid.put(0,-1,1,WATER,level);
                    if (approved.safe(b,plan,0,plan.inputs[0],0,height)) throw new AssertionError("Unsafe water "+level);
                    checks++;
                }
                for (int i=1;i<=2;i++) {
                    grid.put(0,-2,i,AIR);
                    grid.put(0,-1,i,AIR);
                }
            }
            grid.put(0,-1,3,AIR);
            if (flight.safe(b,plan,0,plan.inputs[0],0,height)
                    || flight.choose(b,post,scores,true,new Flight.Plan())) throw new AssertionError("Missing landing "+surface);
            checks++;
            grid.put(0,-1,3,surface);
            grid.put(0,2,1,STONE);
            if (flight.safe(b,plan,0,plan.inputs[0],0,height)) throw new AssertionError("Blocked takeoff "+surface);
            checks++;
        }
        for (double speed:new double[]{0,0.154,0.261}) {
            grid.clear();
            for (int z=-3;z<=9;z++) {
                for (int h=-1;h<Math.min(z,8);h++) grid.put(0,h,z,STONE);
            }
            for (int z=-3;z<0;z++) grid.put(0,-1,z,STONE);
            guide.start(0.5,0,0.5);
            for (int i=1;i<=8;i++) guide.add(0.5,i,i+0.5);
            Body b=new Body();
            b.x=0.5;
            b.z=speed==0 ? 0.5 : speed==0.154 ? -0.43 : 0.228;
            b.vz=speed;
            b.sprint=b.previousForward=speed>0;
            b.ground=b.vertical=true;
            b.vy=-0.0784;
            sim.reset(b);
            for (int i=1;i<=8;i++) {
                Flight.Target rise=Flight.Target.of(guide,i,false,grid);
                int id=labels(b,rise);
                if (id<0 || !Double.isFinite(flight.evaluate(b,rise,id,plan))) throw new AssertionError("Ascent "+speed+" leg "+i);
                double floor=b.y;
                for (int t=0;t<plan.length;t++) {
                    Keys k=plan.inputs[t];
                    if (!flight.safe(b,plan,t,k,k.yaw(),floor)) throw new AssertionError("Recheck "+i+" tick "+t);
                    if (!k.sprint()) b.sprint=false;
                    sim.step(k);
                    if (b.horizontal) throw new AssertionError("Toe scrape "+i);
                }
                if (!b.ground || b.y!=i) throw new AssertionError("Missed stair "+i);
                checks++;
            }
        }
        System.out.println(checks+" parkour, moving obstacle and full-block climb checks passed");
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("check")) {
            FlightLab lab=new FlightLab();
            lab.check();
            if (args.length>=3) try (InputStream input=Files.newInputStream(Path.of(args[1]))) {
                CadenceModel movement=CadenceModel.read(input);
                CadenceModel jumps=read(args[2]);
                lab.checkOblique(jumps.new Session());
                new GapCheck(jumps.new Session()).check();
                if (args.length>=4) try (InputStream line=Files.newInputStream(Path.of(args[3]))) {
                    Trajectory.warmup(movement,jumps,CadenceModel.readLineTime(line));
                }
                if (args.length>=5) lab.checkCovered(jumps.new Session(),read(args[4]).new Session(),movement.new Session());
                lab.checkPreview(movement,jumps);
                PassageCheck.check(movement);
            }
            return;
        }
        if (args[0].equals("verify")) {
            verify(args[1],args[2]);
            return;
        }
        boolean sample=args[0].equals("sample"),replay=args[0].equals("replay");
        boolean oracle=sample || args[1].equals("oracle");
        CadenceModel weights=oracle || args[1].equals("fixed") ? null : read(args[1]);
        String specialist=System.getProperty("flight.approach");
        CadenceModel partner=specialist==null || weights==null ? null : read(specialist);
        CadenceModel walker=null;
        String extra=System.getProperty("flight.setup");
        if (extra!=null) {
            if (weights==null) throw new IllegalArgumentException("Use setup with learned jumps");
            try (var stream=Files.newInputStream(Path.of(extra))) {
                walker=CadenceModel.read(stream);
            }
        }
        final CadenceModel assist=walker;
        long seed=Long.parseLong(args[2]);
        int lanes=Integer.parseInt(args[3]);
        boolean gallery=args[0].equals("gallery");
        if (replay || gallery) {
            Path path=Path.of(args[4]);
            if (gallery) Files.createDirectory(path);
            FlightLab lab=new FlightLab();
            CadenceModel.Session session=weights==null ? null : weights.new Session();
            if (partner!=null) lab.approach=partner.new Session();
            if (assist!=null) lab.walking=assist.new Session();
            for (int i=0;i<(gallery ? KINDS.length : 1);i++) {
                int lane=lanes+i;
                StringBuilder out=new StringBuilder();
                boolean ok=lab.map(seed,lane,session,oracle,null,out);
                out.append("],\"outcome\":\"").append(ok?"success":"no safe jump").append("\"}");
                Path file=gallery ? path.resolve("parkour-"+lane+".json") : path;
                Files.writeString(file,out,StandardOpenOption.CREATE_NEW);
            }
            return;
        }
        if (!sample && !args[0].equals("eval")) throw new IllegalArgumentException("sample, eval, replay, gallery or verify");
        int workers=args.length>4 ? Math.min(32,Integer.parseInt(args[4])) : 1;
        if (workers<=0 || lanes<=0) throw new IllegalArgumentException("Positive workers and lanes required");
        if (sample) Files.createDirectory(Path.of(args[1]));
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        List<Future<int[][]>> results=new ArrayList<>();
        long start=System.nanoTime();
        try {
            for (int w=0;w<workers;w++) {
                int index=w;
                results.add(pool.submit(()-> {
                    var task=new FlightLab();
                    if (partner!=null) task.approach=partner.new Session();
                    if (assist!=null) task.walking=assist.new Session();
                    var session=weights==null ? null : weights.new Session();
                    int[][] counts=new int[KINDS.length][task.stats.length];
                    try (var data=sample ? new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(
                            Path.of(args[1],"part-"+index+".f32"),StandardOpenOption.CREATE_NEW))) : null) {
                        for (int lane=index;lane<lanes;lane+=workers) {
                            Arrays.fill(task.stats,0);
                            task.map(seed,lane,session,oracle,data,null);
                            int[] total=counts[lane%counts.length];
                            for (int i=0;i<total.length;i++) total[i]+=task.stats[i];
                        }
                    }
                    return counts;
                }));
            }
            int[][] counts=new int[KINDS.length][12];
            for (var future:results) {
                int[][] other=future.get();
                for (int j=0;j<counts.length;j++) for (int i=0;i<counts[j].length;i++) counts[j][i]+=other[j][i];
            }
            int[] totals=new int[12];
            System.out.println(COLUMNS);
            for (int j=0;j<counts.length;j++) {
                print(KINDS[j].name(),counts[j]);
                for (int i=0;i<totals.length;i++) totals[i]+=counts[j][i];
            }
            print("ALL",totals);
            System.err.printf(Locale.ROOT,"%d decisions in %.3fs (%.1f/s)%n",totals[2],(System.nanoTime()-start)/1e9,
                    1e9*totals[2]/(System.nanoTime()-start));
        } finally {
            pool.shutdownNow();
        }
    }
}
