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
        FENCE_DROP, GLASS_SLALOM, WALL_TURN, SLAB_DROP, POST_DESCENT, SWITCHBACK, FALLING_SPIRAL, REBOUND
    }

    // Preserve the lane IDs and seeds of the original training distribution.
    // This second set measures transfer to previously unseen descending jumps.
    private static final Kind[] KINDS=Boolean.getBoolean("flight.descents")
            ? Arrays.copyOfRange(Kind.values(),Kind.FENCE_DROP.ordinal(),Kind.values().length)
            : Arrays.copyOf(Kind.values(),Kind.FENCE_DROP.ordinal());
    private static final boolean EXPLORE=Boolean.getBoolean("flight.explore");
    private static final boolean AUDIT=Boolean.getBoolean("flight.audit");
    private final GridWorld grid=new GridWorld(-21,-5,-6,46,20,46);
    private final Flight flight=new Flight(grid);
    private final Flight.Plan plan=new Flight.Plan();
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

    private Body build(Kind kind, long seed, int lane) {
        grid.clear();
        SplittableRandom r=new SplittableRandom(seed+0x9E3779B97F4A7C15L*(lane+1L));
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

    private static boolean climb(Kind k) {
        return switch(k) {
            case STAIRCASE,TERRACES,SINGLE_RISE,RISING_TURN,LOW_STEP,ASCENT_LINE -> true;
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
        row.putFloat(lane).putFloat(kind.ordinal());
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
        for (int i=1;i<=guide.last();i++) {
            Flight.Target target=Flight.Target.of(guide,i,!climb(kind),grid);
            stats[2]++;
            int best=oracle || data!=null ? labels(b,target) : -1;
            if (data!=null) sample(data,lane,kind,b,target);
            boolean chosen;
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
                    System.arraycopy(model.logits(flight.observe(b,target)),0,scores,0,scores.length);
                } else {
                    // A fixed order without any fitted parameters.
                    for (int p=0;p<scores.length;p++) scores[p]=-p;
                }
                chosen=flight.choose(b,target,scores,true,plan);
            }
            if (!chosen) {
                if (Boolean.getBoolean("flight.failures")) {
                    System.err.printf(Locale.ROOT,"%s lane=%d leg=%d/%d pos=%.3f/%.3f/%.3f v=%.3f/%.3f d=%.3f dy=%.2f sprint=%b speed=%.2f boost=%d%n",
                            kind,lane,i,guide.last(),b.x,b.y,b.z,b.vx,b.vz,target.distance(b),target.y()-b.y,b.canSprint(),b.walkSpeed,b.jumpBoost);
                }
                stats[8]++;
                return false;
            }
            if (plan.rank==0) stats[4]++;
            if (plan.rank<3) stats[5]++;
            if (best>=0 && plan.id==best) stats[11]++;
            stats[6]+=plan.rank+1;
            double floor=b.y;
            for (int j=0;j<plan.length;j++) {
                Keys k=plan.inputs[j];
                if (AUDIT && (!flight.safe(b,plan,j,k,k.yaw(),floor) || plan.difference(j,b)>1e-7)) {
                    throw new AssertionError(kind+" "+lane+" leg="+i+" step="+j+" id="+plan.id);
                }
                if (!k.sprint()) b.sprint=false;
                sim.step(k);
                stats[7]++;
                if (b.horizontal) stats[9]++;
                if (replay!=null) tick(replay,b,k,i,plan,j+1);
            }
            if (!b.ground || Math.abs(b.y-target.y())>0.025 || target.distance(b)>0.67) {
                stats[10]++;
                return false;
            }
            stats[3]++;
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
        out.append("{\"x\":").append(b.x).append(",\"y\":").append(b.y).append(",\"z\":").append(b.z)
                .append(",\"vx\":").append(b.vx).append(",\"vy\":").append(b.vy).append(",\"vz\":").append(b.vz)
                .append(",\"height\":").append(b.height).append(",\"ground\":").append(b.ground).append(",\"sprint\":").append(b.sprint)
                .append(",\"yaw\":").append(k.yaw()).append(",\"pitch\":0,\"action\":\"").append(p==null ? "Start" : key)
                .append(k.jump()?" + Jump":"").append("\",\"index\":").append(i-1).append(",\"target\":").append(i);
        if (p!=null && k.jump()) out.append(",\"event\":\"Jump ").append(i).append(" · choice ").append(p.rank+1).append("\"");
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

    private void check() {
        int checks=0;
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
        for (Material surface:new Material[]{FENCE,WALL,PANE,STONE}) {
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
                if (args.length==4) try (InputStream line=Files.newInputStream(Path.of(args[3]))) {
                    Trajectory.warmup(movement,jumps,CadenceModel.readLineTime(line));
                }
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
        long seed=Long.parseLong(args[2]);
        int lanes=Integer.parseInt(args[3]);
        boolean gallery=args[0].equals("gallery");
        if (replay || gallery) {
            Path path=Path.of(args[4]);
            if (gallery) Files.createDirectory(path);
            FlightLab lab=new FlightLab();
            CadenceModel.Session session=weights==null ? null : weights.new Session();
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
