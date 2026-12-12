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

/** Measure several ways past the same obstacles from the same start state. */
public final class LineLab {
    private final GridWorld world=new GridWorld(-21,-3,-8,43,12,74);
    private final MotionSim sim=new MotionSim(world);
    private final Frame frame=new Frame();
    private final LineTime clock=new LineTime();
    private final ByteBuffer row=ByteBuffer.allocate(4*(6+LineTime.INPUTS)).order(ByteOrder.LITTLE_ENDIAN);
    private int records,finished;

    private void field(int length) {
        world.clear();
        for (int x=-20;x<=20;x++) {
            for (int z=-7;z<=length+6;z++) world.put(x,-1,z,STONE);
        }
    }

    private Guide straight(int length) {
        Guide guide=new Guide(length+1);
        guide.start(0.5,0,0.5);
        for (int i=1;i<=length;i++) guide.add(0.5,world.at(0,0,i)==STONE ? 1 : 0,i+0.5);
        return guide;
    }

    private static Body spawn() {
        Body b=new Body();
        b.x=b.z=0.5;
        b.y=0;
        b.vy=-0.0784;
        b.ground=b.vertical=true;
        return b;
    }

    private void run(DataOutputStream out,int lane,int candidate,Body start,Guide line) throws IOException {
        if (line==null) return;
        Body b=start.copy();
        sim.reset(b);
        int cap=(int)Math.ceil(line.length()*8)+50;
        int tick=0,hits=0;
        for (;tick<cap;tick++) {
            line.update(b,world,frame,true);
            if (frame.settled(b)) break;
            Keys keys=Teacher.choose(b,frame,world).keys(frame,b);
            if (!keys.sprint()) b.sprint=false;
            sim.step(keys);
            if (b.horizontal) hits++;
        }
        row.clear();
        row.putFloat(lane).putFloat(candidate);
        for (float x:clock.observe(line,start)) row.putFloat(x);
        row.putFloat((float)LineTime.baseline(line,start)).putFloat(tick).putFloat(hits).putFloat(tick<cap ? 1:0);
        out.write(row.array());
        records++;
        if (tick<cap) finished++;
    }

    private void sample(DataOutputStream out,long seed,int lane) throws IOException {
        SplittableRandom r=new SplittableRandom(seed+0x9E3779B97F4A7C15L*(lane+1L));
        int length=r.nextInt(7,58);
        field(length);
        Body start=spawn();
        start.sprintAllowed=r.nextDouble()<0.88;
        if (r.nextDouble()<0.28) start.walkSpeed=r.nextInt(2)==0 ? 0.12 : r.nextBoolean() ? 0.14 : 0.085;
        if (r.nextDouble()<0.08) start.jumpBoost=r.nextInt(1,3);
        if (r.nextDouble()<0.3) {
            start.vz=r.nextDouble(0.01,0.19);
            start.vx=r.nextDouble(-0.055,0.055);
            start.sprint=start.sprintAllowed;
            start.previousForward=true;
        }
        int width=Math.min(length/3,13);
        int left=r.nextInt(0,width+1),right=r.nextInt(0,width+1);
        if (r.nextDouble()<0.40) right=r.nextInt(2);
        int first=r.nextInt(2,Math.max(3,length/2));
        int last=r.nextInt(first,Math.max(first+1,length-1));
        if (r.nextDouble()<0.60) last=length-r.nextInt(2,Math.max(3,length/4));
        int depth=r.nextDouble()<0.23 ? last-first+1 : r.nextInt(1,6);
        int gap=r.nextInt(1,7);
        boolean flat=r.nextDouble()<0.12;
        if (!flat) {
            for (int j=first;j<=last;j+=depth+gap) {
                int l=r.nextInt(left+1),w=r.nextInt(right+1);
                for (int z=j;z<=Math.min(j+depth-1,last);z++) {
                    for (int x=-l;x<=w;x++) world.put(x,0,z,STONE);
                }
            }
        }
        Guide original=straight(length);
        RacingLine trial=new RacingLine(world,original,length);
        run(out,lane,0,start,original);
        double enter=Math.max(0.5,first-r.nextDouble(1,2));
        double exit=Math.max(0.5,length-last-r.nextDouble(1,2));
        run(out,lane,1,start,trial.trace(right+r.nextDouble(1.1,1.45),enter,exit,false));
        run(out,lane,2,start,trial.trace(-left-r.nextDouble(1.1,1.45),enter,exit,false));
        if (lane%4==0) {
            // A short path can still lose to a cleaner, longer curve.
            run(out,lane,3,start,trial.trace(1+r.nextDouble(width),enter,exit,true));
        }
    }
    private static void require(boolean valid,String why) {
        if (!valid) throw new AssertionError(why);
    }

    private void checks(CadenceModel.Session actor) {
        field(48);
        Guide path=new Guide(11);
        path.start(0.5,0,0.5);
        for (int i=1;i<=10;i++) {
            Material m=switch(i%4) {
                case 0 -> SNOW_1;
                case 1 -> DIRT_PATH;
                case 2 -> CARPET;
                default -> SNOW_2;
            };
            world.put(0,m==DIRT_PATH?-1:0,i,m);
            path.add(0.5,m==DIRT_PATH?-0.0625:m==CARPET?0.0625:m==SNOW_2?0.125:0,i+0.5);
        }
        path.update(spawn(),world,frame,true);
        require(frame.line==10 && !frame.lowLine,"short layers still allow a running line");
        world.put(0,2,6,STONE);
        path.update(spawn(),world,frame,true);
        require(frame.line==10 && frame.lowLine,"low roof over carpet");
        world.put(0,-1,5,FARMLAND);
        path.update(spawn(),world,frame,true);
        require(frame.line==4,"avoid sprint jumps over crops");
        world.put(0,0,2,SNOW_5);
        path.update(spawn(),world,frame,true);
        require(frame.line==1,"deep snow requires a different approach");
        field(48);
        Guide diagonal=new Guide(4);
        diagonal.start(0.5,0,0.5);
        diagonal.add(1.5,0,1.5);
        diagonal.add(1.5,0,2.5);
        require(RacingLine.corners(world,diagonal)==diagonal,"unobstructed diagonal");
        world.put(0,1,1,STONE);
        Guide corner=RacingLine.corners(world,diagonal);
        require(corner.last()==3 && corner.x(1)==1.5 && corner.z(1)==0.5,"head clearance around leaf");
        Body crossing=spawn();
        crossing.x=1.2;
        corner.update(crossing,world,frame,true);
        require(corner.index()==0,"turned before body cleared");
        crossing.x=1.4;
        corner.update(crossing,world,frame,true);
        require(corner.index()==1,"missed clear exit");
        world.put(0,1,1,AIR);
        world.put(0,0,1,STONE);
        world.put(1,-1,0,AIR);
        world.put(1,-2,0,STONE);
        Guide split=RacingLine.corners(world,diagonal);
        require(split.shallow(1) && !diagonal.shallow(1),"separate corner target");
        Flight flight=new Flight(world,diagonal);
        Body enter=spawn();
        enter.x=0.08;
        enter.vx=0.155;
        Flight.Plan arc=new Flight.Plan();
        require(flight.targets(enter,split,false,t -> flight.choose(enter,t,new float[Flight.ACTIONS],true,arc)),
                "cross a supported bank");
        world.put(0,1,1,STONE);
        Guide ledge=RacingLine.corners(world,diagonal);
        require(ledge.last()==3 && ledge.x(1)==1.5 && ledge.z(1)==0.5 && !ledge.shallow(1),
                "round a tall wall above the lower shoulder");
        world.put(1,1,0,STONE);
        require(RacingLine.corners(world,diagonal)==diagonal,"no headroom over the shoulder");
        world.put(1,1,0,AIR);
        world.put(1,-2,0,LAVA);
        require(RacingLine.corners(world,diagonal)==diagonal,"no steering toward a lava shoulder");
        world.put(0,1,1,AIR);
        world.put(0,0,1,AIR);
        world.put(1,-1,0,STONE);
        world.put(1,-2,0,AIR);
        Guide straight=straight(48);
        RacingLine free=new RacingLine(world,straight,straight.last());
        Guide far=free.trace(14.1,5,5,false);
        require(far!=null && far.length()>60,"fourteen-block pass");
        require(free.trace(15.1,5,5,false)==null,"too far");
        require(Math.abs(straight.lateralSquared(14.6,26.5)-14.1*14.1)<1e-8,"polyline distance");
        Body b=spawn();
        b.x=15.5;
        b.z=16.5;
        MotionGuard guard=new MotionGuard(world,true,straight);
        require(guard.clear(b.x,b.y,b.z,b,0),"at limit");
        b.x+=0.01;
        require(!guard.clear(b.x,b.y,b.z,b,0),"beyond limit");
        for (Material m:new Material[]{LAVA,WATER,UNKNOWN,BERRY,COBWEB,POWDER_SNOW,LADDER,FENCE}) {
            world.put(14,0,16,m);
            require(free.trace(14.1,5,5,false)==null,"crossed "+m);
            world.put(14,0,16,AIR);
        }
        world.put(14,-1,16,AIR);
        require(free.trace(14.1,5,5,false)==null,"missing support");
        world.put(14,-1,16,STONE);
        world.put(14,1,16,STONE);
        require(free.trace(14.1,5,5,false)==null,"head collision");
        world.put(14,1,16,AIR);
        world.put(0,-1,20,ICE);
        require(RacingLine.window(straight,world)==19,"stop the search before ice");
        require(RacingLine.nextWindow(straight,world,19)==Integer.MAX_VALUE,"avoid rescoring clear ground");
        world.put(0,0,34,STONE);
        require(RacingLine.nextWindow(straight(48),world,19)==21,"find bank after surface change");
        world.put(0,0,34,AIR);
        world.put(0,-1,20,STONE);
        for (int z=6;z<=36;z+=7) {
            for (int j=0;j<2;j++) for (int x=-5;x<=0;x++) world.put(x,0,z+j,STONE);
        }
        Guide bumps=straight(48);
        RacingLine pass=new RacingLine(world,bumps,48);
        require(pass.trace(0,0,0,true)!=null && pass.trace(0,0,0,false)==null,"rise requires jumping");
        require(pass.trace(1.1,4.0,8.0,false)!=null,"side opening");
        if (actor!=null) {
            Guide choice=pass.choose(spawn(),actor,true);
            require(choice!=bumps && pass.peak()>=0.9 && pass.peak()<3,"choose quicker flat pass");
            require(choice.y(choice.last())==0 && choice.z(choice.last())==48.5,"preserve destination");
            for (int i=1;i<=choice.last();i++) {
                require(choice.y(i)==0 && Math.hypot(choice.x(i)-choice.x(i-1),
                        choice.z(i)-choice.z(i-1))<=1.5,"no phantom gaps");
            }
            // A long three-sided detour can be bypassed well outside the
            // local search depth of the per-tick steering policy.
            field(48);
            Guide around=new Guide(53);
            around.start(0.5,0,0.5);
            for (int x=1;x<=14;x++) around.add(x+0.5,0,0.5);
            for (int z=1;z<=24;z++) around.add(14.5,0,z+0.5);
            for (int x=13;x>=0;x--) around.add(x+0.5,0,24.5);
            RacingLine direct=new RacingLine(world,around,around.last());
            Guide cut=direct.choose(spawn(),actor,true);
            require(cut.length()<=24.01 && direct.peak()>=11.9,"wide shortcut");
            world.put(0,-1,10,LAVA);
            Guide safe=new RacingLine(world,around,around.last()).choose(spawn(),actor,true);
            require(safe.length()>24.01,"cut across lava");
            System.out.printf(Locale.ROOT,"flat pass %.2f blocks, %.2f predicted ticks saved; cut %.2f blocks off the route%n",
                    pass.peak(),pass.savedTicks(),direct.peak());
        }
        field(48);
        for (int z=5;z<=42;z+=4) {
            world.put(0,0,z,STONE);
            world.put(0,0,z+1,STONE);
        }
        Guide tops=RacingLine.crests(straight(48));
        int shallow=0;
        for (int i=1;i<=tops.last();i++) {
            if (!tops.shallow(i)) continue;
            require(tops.y(i)==1 && tops.y(i-1)==1 && tops.z(i)-tops.z(i-1)==3,"bad crest pair");
            shallow++;
        }
        require(shallow==9,"lost a crest");
        System.out.println("Local guide and 15-block safety checks passed");
    }

    private static CadenceModel weights(String file) throws IOException {
        try (InputStream in=Files.newInputStream(Path.of(file))) { return CadenceModel.readLineTime(in); }
    }

    private static void verify(String model,String data) throws IOException {
        CadenceModel network=weights(model);
        CadenceModel.Session actor=network.new Session();
        int n=0;
        double error=0;
        try (BufferedReader file=Files.newBufferedReader(Path.of(data))) {
            for (String line;(line=file.readLine())!=null;) {
                String[] fields=line.split(" ");
                if (fields.length!=LineTime.INPUTS+LineTime.OUTPUTS) throw new AssertionError("verification width");
                float[] input=new float[LineTime.INPUTS];
                for (int i=0;i<input.length;i++) input[i]=Float.parseFloat(fields[i]);
                float[] output=actor.logits(input);
                for (int i=0;i<output.length;i++) {
                    error=Math.max(error,Math.abs(output[i]-Float.parseFloat(fields[input.length+i])));
                }
                n++;
            }
        }
        require(n>0 && error<=0.0001,"line model mismatch "+error);
        System.out.println(n+" line predictions, max error "+error+", parameters "+network.parameters());
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("check")) {
            new LineLab().checks(args.length>1 ? weights(args[1]).new Session() : null);
            return;
        }
        if (args[0].equals("verify")) {
            verify(args[1],args[2]);
            return;
        }
        if (!args[0].equals("sample")) throw new IllegalArgumentException("sample, verify or check");
        Path dir=Path.of(args[1]);
        long seed=Long.parseLong(args[2]);
        int lanes=Integer.parseInt(args[3]),workers=Integer.parseInt(args[4]);
        require(workers>0 && workers<=32 && lanes>=workers,"workers and maps");
        Files.createDirectory(dir);
        ExecutorService pool=Executors.newFixedThreadPool(workers);
        long start=System.nanoTime();
        try {
            List<Future<LineLab>> futures=new ArrayList<>();
            for (int worker=0;worker<workers;worker++) {
                int id=worker;
                futures.add(pool.submit(()->{
                    LineLab lab=new LineLab();
                    try (DataOutputStream out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(
                            dir.resolve("part-"+id+".f32"),StandardOpenOption.CREATE_NEW)))) {
                        for (int lane=id;lane<lanes;lane+=workers) lab.sample(out,seed,lane);
                    }
                    return lab;
                }));
            }
            int records=0,finished=0;
            for (var future:futures) {
                LineLab lab=future.get();
                records+=lab.records;
                finished+=lab.finished;
            }
            System.out.printf(Locale.ROOT,"%d maps, %d/%d finishes, %.2f seconds%n",lanes,finished,records,
                    (System.nanoTime()-start)*1e-9);
        } finally {
            pool.shutdownNow();
        }
    }
}
