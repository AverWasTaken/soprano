/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.*;
import java.nio.file.*;
import java.util.*;

import static baritone.pathing.neural.Material.*;

/** Mirrored single and double neos with different approaches, speeds and exits. */
public final class NeoLab {
    private final GridWorld world=new GridWorld(-10,-5,-10,21,12,21);
    private final Guide line=new Guide(6);
    private final Neo neo=new Neo(world,line);
    private final Flight.Plan plan=new Flight.Plan();
    private int ux,uz,vx,vz,span;

    private void put(int u,int y,int v, Material m) {
        world.put(u*ux+v*vx,y,u*uz+v*vz,m);
    }

    private Body build(int d,int side,int runway,int exit,double u,double v,double du,double dv) {
        world.clear();
        ux=(side&1)==0 ? (side&2)==0 ? 1:-1 : 0;
        uz=ux==0 ? (side&2)==0 ? 1:-1 : 0;
        vx=(side&4)==0 ? uz:-uz; vz=(side&4)==0 ? -ux:ux;
        span=d;
        for (int i=-runway;i<=0;i++) put(i,-1,0,STONE);
        put(d,-1,0,STONE);
        for (int i=1;i<d;i++) for (int h=-1;h<=3;h++) put(i,h,0,STONE);
        line.start(.5-runway*ux,0,.5-runway*uz);
        for (int i=1-runway;i<=0;i++) line.add(.5+i*ux,0,.5+i*uz);
        line.add(.5+d*ux,0,.5+d*uz);
        if (exit!=0) {
            int a=exit==1?d+1:d,c=exit==1?0:-1;
            put(a,-1,c,STONE);
            line.add(.5+a*ux+c*vx,0,.5+a*uz+c*vz);
        }
        Body b=new Body();
        b.x=.5+u*ux+v*vx; b.z=.5+u*uz+v*vz;
        b.ground=b.vertical=true;
        b.vx=du*ux+dv*vx; b.vy=-.08*.98f; b.vz=du*uz+dv*vz;
        b.previousForward=b.sprint=du>.07;
        return b;
    }

    private Body sample(long seed,int lane) {
        SplittableRandom r=new SplittableRandom(seed+(lane+1L)*0x9E3779B97F4A7C15L);
        int kind=lane/2%8;
        int runway=r.nextInt(3);
        double u=r.nextDouble(-.44,.13),v=r.nextDouble(-.35,.35);
        double du=r.nextDouble(-.04,.15),dv=r.nextDouble(-.08,.08);
        if (kind==0) {
            u=r.nextDouble(-.12,.12); v=r.nextDouble(-.15,.15); du=dv=0;
        }
        if (kind==1) du=dv=0;
        if (kind==2 || kind==3) {
            runway=1+r.nextInt(2);
            u=kind==2 ? r.nextDouble(-1.17,-.50):r.nextDouble(-.48,-.25);
            v=r.nextDouble(-.22,.22);
            du=r.nextDouble(.10,.156);
            dv=r.nextDouble(-.025,.025);
        }
        Body b=build(2+lane%2,r.nextInt(8),runway,r.nextInt(3),u,v,du,dv);
        if (kind==4) b.walkSpeed=.12f;
        if (kind==5) b.walkSpeed=.14f;
        if (kind==6) b.walkSpeed=.085f;
        if (kind==7) b.walkSpeed=r.nextDouble(.085,.14);
        if (r.nextBoolean()) put(-1,-1,1,STONE);
        if (r.nextBoolean()) put(span,-1,1,STONE);
        if (r.nextBoolean()) put(span+1,0,1,STONE);
        if (r.nextBoolean()) put(0,-1,1,STONE);
        if (r.nextBoolean() && (v>=-.19 || u<-.81)) {
            for (int j=0;j<=span;j++) for (int y=0;y<=3;y++) if(j!=span || world.at((span*ux-vx),-1,span*uz-vz)==AIR) put(j,y,-1,STONE);
        }
        if (r.nextBoolean()) for (int j=0;j<=span;j++) put(j,4,1,STONE);
        if (kind!=0 && r.nextInt(4)==0) b.jumpDelay=r.nextInt(1,4);
        return b;
    }

    private Neo.Edge edge(Body b) {
        Neo.Edge a=neo.next(b,line,false);
        if (a==null || a.vx()!=vx || a.vz()!=vz) a=neo.next(b,line,true);
        if (a==null || a.vx()!=vx || a.vz()!=vz) throw new AssertionError("no wall");
        return a;
    }

    private static void write(DataOutputStream output,float value) throws IOException {
        output.writeInt(Integer.reverseBytes(Float.floatToRawIntBits(value)));
    }

    private boolean labels(Body b,int lane,DataOutputStream output) throws IOException {
        Neo.Edge e=edge(b);
        write(output,lane);
        write(output,span);
        for (float x:neo.observe(b,e)) write(output,x);
        boolean solved=false;
        for (int id=0;id<Neo.ACTIONS;id++) {
            double cost=neo.evaluate(b,e,id,null);
            write(output,(float)cost);
            if (Double.isFinite(cost)) solved=true;
        }
        return solved;
    }
    private static CadenceModel weights(String path) throws IOException {
        try (var file=Files.newInputStream(Path.of(path))) { return CadenceModel.readNeo(file); }
    }

    private static void verify(String model,String data) throws IOException {
        CadenceModel network=weights(model);
        CadenceModel.Session actor=network.new Session();
        int n=0;
        double error=0;
        try (BufferedReader file=Files.newBufferedReader(Path.of(data))) {
            for (String line;(line=file.readLine())!=null;) {
                String[] fields=line.split(" ");
                if (fields.length!=Neo.INPUTS+Neo.ACTIONS) throw new AssertionError("verification width");
                float[] input=new float[Neo.INPUTS];
                for (int i=0;i<input.length;i++) input[i]=Float.parseFloat(fields[i]);
                float[] output=actor.logits(input);
                for (int i=0;i<output.length;i++) {
                    error=Math.max(error,Math.abs(output[i]-Float.parseFloat(fields[input.length+i])));
                }
                n++;
            }
        }
        if (n==0 || !(error<=0.0003)) throw new AssertionError("neo model mismatch "+error);
        System.out.println(n+" neo predictions, max error "+error+", parameters "+network.parameters());
    }

    private void run(Body b,Neo.Edge e) {
        run(b,e,null);
    }

    private void run(Body b,Neo.Edge e,StringBuilder movie) {
        MotionSim sim=new MotionSim(world);
        sim.reset(b);
        int launches=0;
        for (int j=0;j<plan.length;j++) {
            Keys k=plan.inputs[j];
            if (!neo.safe(b,e,plan,j,k,0)) throw new AssertionError("unsafe at "+j);
            if (k.jump()) launches++;
            sim.step(k,0);
            if (movie!=null) FlightLab.tick(movie,b,k,1,plan,j+1);
            if (b.horizontal || plan.difference(j+1,b)>1e-6) throw new AssertionError("contact or drift");
        }
        if (!b.ground || launches!=1 || b.y!=e.y() || e.goal().distance(b)>.47) throw new AssertionError("missed turn");
    }

    // Approximate the default mouse steps and stochastic aim offsets.
    // In the real client we fork the actual aim processor instead.
    private static Neo.Aim mouse(long seed) {
        SplittableRandom jitter=new SplittableRandom(seed);
        return new Neo.Aim() {
            private float yaw;
            public float turn(float requested) {
                float delta=(float)Math.IEEEremainder(requested-yaw,360);
                double offset=jitter.nextDouble(-1,1);
                if (Math.abs(offset)<.2) offset*=4;
                yaw+=.15f*Math.round((delta+(float)offset)/.15f);
                return yaw;
            }
        };
    }

    private void checks(CadenceModel.Session actor) {
        int count=0;
        for (int side=0;side<8;side++) for (int d=2;d<=3;d++) {
            for (double[] a:new double[][]{{0,0,0,0},{-.22,.14,.12,.02},{-.40,-.22,.108,-.013},{-.94,.10,.153,0}}) {
                Body b=build(d,side,a[0]<-.5 ? 1:0,0,a[0],a[1],a[2],a[3]);
                Neo.Edge e=edge(b);
                if (!neo.choose(b,e,actor==null ? new float[Neo.ACTIONS] : actor.logits(neo.observe(b,e)),plan)) {
                    throw new AssertionError(side+" "+d+" "+Arrays.toString(a));
                }
                for (Material m:new Material[]{LAVA,UNKNOWN,WATER,COBWEB,BERRY,STONE}) {
                    put(1,0,1,m);
                    if (neo.safe(b,e,plan,0,plan.inputs[0],0)) throw new AssertionError("turn into "+m);
                }
                put(1,0,1,AIR);
                put(d,-1,0,AIR);
                if (neo.safe(b,e,plan,0,plan.inputs[0],0)) throw new AssertionError("broken landing");
                put(d,-1,0,STONE);
                b.sprintAllowed=false;
                if (neo.next(b,line,false)!=null || neo.next(b,line,true)!=null) throw new AssertionError("no sprint");
                b.sprintAllowed=true;
                run(b,e);
                count++;
            }
        }
        System.out.println(count+" mirrored neos passed, including hazards and removed ledges");
        int turns=0;
        for (int side=0;side<8;side++) for (int d=2;d<=3;d++) for (int j=0;j<24;j++) {
            long seed=71203L+turns;
            Body b=build(d,side,0,0,0,0,0,0);
            Neo.Edge e=edge(b);
            float[] scores=actor==null ? new float[Neo.ACTIONS] : actor.logits(neo.observe(b,e));
            if (!neo.choose(b,e,scores,plan,()->mouse(seed))) throw new AssertionError("aim seed "+seed);
            Neo.Aim live=mouse(seed);
            for(int t=0;t<plan.length;t++) {
                if(live.turn(neo.requested(t).yaw())!=plan.inputs[t].yaw()) throw new AssertionError("mouse drift");
            }
            run(b,e);
            turns++;
        }
        System.out.println(turns+" wall jumps passed with changing mouse aim");
    }

    private void eval(CadenceModel.Session actor,long seed,int count) {
        int[][] totals=new int[2][8];
        float[] fixed=new float[Neo.ACTIONS];
        for (int i=0;i<count;i++) {
            Body b=sample(seed,i);
            Neo.Edge e=edge(b);
            int[] totalsBySpan=totals[e.span()-2];
            totalsBySpan[0]++;
            float[] scores=actor==null ? fixed : actor.logits(neo.observe(b,e));
            long noise=seed+i;
            boolean chosen=Boolean.getBoolean("neos.mouse") ? neo.choose(b,e,scores,plan,()->mouse(noise))
                    : neo.choose(b,e,scores,plan);
            if (!chosen) continue;
            run(b,e);
            totalsBySpan[1]++;
            if (plan.rank==0) totalsBySpan[2]++;
            if (plan.rank<3) totalsBySpan[3]++;
            if (plan.rank<24) totalsBySpan[4]++;
            totalsBySpan[5]+=plan.rank+1;
            totalsBySpan[6]+=plan.length;
            totalsBySpan[7]=Math.max(totalsBySpan[7],plan.rank+1);
        }
        System.out.println("order\tseed\tspan\tstarts\tcompleted\tfirst\tfirst_three\tfirst_24\tchecks\tticks\tmax_checks\tcontacts\tfalls");
        for (int s=0;s<2;s++) {
            System.out.print((actor==null?"fixed":"neo")+"\t"+seed+"\t"+(s+2));
            for (int n:totals[s]) System.out.print("\t"+n);
            System.out.println("\t0\t0");
        }
    }

    // The viewer races the same approach with every policy. The scene
    // ends at the landing, including the turn back toward the wall.
    private void gallery(String model,long seed,Path folder) throws IOException {
        boolean oracle=model.equals("oracle"), fixed=model.equals("fixed");
        CadenceModel.Session actor=(oracle || fixed) ? null:weights(model).new Session();
        String[] kinds={"SINGLE_NEO","DOUBLE_NEO","RUNNING_NEO","RUNNING_DOUBLE_NEO","SPEED_DOUBLE_NEO","SLOW_DOUBLE_NEO"};
        int[] lanes={0,1,4,5,11,13};
        Files.createDirectory(folder);
        for (int i=0;i<lanes.length;i++) {
            int lane=lanes[i];
            Body b=sample(seed,lane);
            Neo.Edge e=edge(b);
            float[] scores=actor!=null ? actor.logits(neo.observe(b,e)):new float[Neo.ACTIONS];
            if (oracle) for (int j=0;j<scores.length;j++) scores[j]=(float)-neo.evaluate(b,e,j,null);
            StringBuilder out=new StringBuilder();
            Guide arc=new Guide(2);
            arc.start(e.x()+.5,e.y(),e.z()+.5);
            arc.add(e.goal().x(),e.goal().y(),e.goal().z());
            FlightLab.begin(out,world,arc,kinds[i],lane,seed,b,oracle?"Simulated expert":fixed?"Fixed order":"Neo");
            boolean solved=neo.choose(b,e,scores,plan);
            if (solved) run(b,e,out);
            out.append("],\"outcome\":\"").append(solved?"success":"no safe jump").append("\"}");
            Files.writeString(folder.resolve("wall-"+lane+".json"),out,StandardOpenOption.CREATE_NEW);
        }
    }

    public static void main(String[] args) throws Exception {
        NeoLab lab=new NeoLab();
        if (args[0].equals("gallery")) {
            lab.gallery(args[1],Long.parseLong(args[2]),Path.of(args[3]));
            return;
        }
        if (args[0].equals("check")) {
            lab.checks(args[1].equals("fixed") ? null : weights(args[1]).new Session());
            return;
        }
        if (args[0].equals("verify")) {
            verify(args[1],args[2]);
            return;
        }
        if (args[0].equals("eval")) {
            lab.eval(args[1].equals("fixed")?null:weights(args[1]).new Session(),
                    Long.parseLong(args[2]),Integer.parseInt(args[3]));
            return;
        }
        if (!args[0].equals("sample") || args.length!=4) throw new IllegalArgumentException("sample seed count file");
        long seed=Long.parseLong(args[1]);
        int count=Integer.parseInt(args[2]), solved=0;
        try (DataOutputStream output=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(args[3]),
                StandardOpenOption.CREATE_NEW)))) {
            for (int i=0;i<count;i++) if (lab.labels(lab.sample(seed,i),i,output)) solved++;
        }
        System.out.println("seed="+seed+" "+solved+"/"+count+" solvable");
    }
}
