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
    private CadenceModel.Session earlier,current;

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
        // Different controllers can return the very same guide. Each
        // trial needs its own cursor, even when the geometry is shared.
        line=line.fork();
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
        for (float x:clock.observe(line,start,world)) row.putFloat(x);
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
    private final int[][] elevation=new int[61][41];

    /** Terraced hills and dry dips. Longitudinal changes are always
     * walkable along the center and exposed shoulders vary in width. */
    private void relief(DataOutputStream out,long seed,int lane) throws IOException {
        SplittableRandom r=new SplittableRandom(seed+0x9E3779B97F4A7C15L*(lane+1L));
        int length=r.nextInt(18,58);
        field(length);
        for (int z=0;z<=length;z++) Arrays.fill(elevation[z],0);
        Body start=spawn();
        start.sprintAllowed=r.nextDouble()<.93;
        if (r.nextInt(4)==0) start.walkSpeed=r.nextBoolean()?.12f:r.nextBoolean()?.14f:.085f;
        if (r.nextInt(12)==0) start.jumpBoost=r.nextInt(1,3);
        if (r.nextInt(3)==0) {
            start.vz=r.nextDouble(.01,.16);
            start.vx=r.nextDouble(-.04,.04);
            start.sprint=start.sprintAllowed;
            start.previousForward=true;
        }
        int first=r.nextInt(3,Math.max(4,length/3)), last=first;
        int left=0,right=0;
        int remaining=r.nextInt(1,5);
        for (int from=first;from+4<=length-2 && remaining-->0;) {
            int depth=from==first ? r.nextInt(2,4):r.nextInt(1,4);
            int sign=r.nextDouble()<.32 ? -1:1;
            if (sign<0) depth=Math.min(depth,2);
            int to=Math.min(length-2,from+depth*2+r.nextInt(0,Math.max(2,length/5)));
            int l=r.nextInt(0,Math.min(13,length/3)),w=r.nextInt(0,Math.min(13,length/3));
            if (r.nextInt(3)==0) {
                if (r.nextBoolean()) l=r.nextInt(2);
                else w=r.nextInt(2);
            }
            left=Math.max(left,l); right=Math.max(right,w);
            last=to;
            for (int z=from;z<=to;z++) {
                int top=Math.min(depth,Math.min(z-from+1,to-z+1));
                for (int x=-l-depth+1;x<=w+depth-1;x++) {
                    int h=sign*Math.min(top,Math.min(l+x+depth,w-x+depth));
                    elevation[z][x+20]=h;
                    for(int y=-3;y<h;y++) world.put(x,y,z,STONE);
                    for(int y=h;y<0;y++) world.put(x,y,z,AIR);
                }
            }
            from=to+r.nextInt(2,6);
        }
        Guide main=new Guide(length+1);
        main.start(.5,0,.5);
        for(int i=1;i<=length;i++) main.add(.5,elevation[i][20],i+.5);
        int id=1_000_000+lane;
        RacingLine trial=new RacingLine(world,main,length);
        run(out,id,0,start,main);
        double enter=Math.max(.5,first-r.nextDouble(1,2));
        double exit=Math.max(.5,length-last-r.nextDouble(1,2));
        run(out,id,1,start,trial.trace(Math.min(14.35,right+3.2),enter,exit,false));
        run(out,id,2,start,trial.trace(-Math.min(14.35,left+3.2),enter,exit,false));
        run(out,id,3,start,trial.trace(1.1+r.nextDouble(right+2),enter,exit,true));
        run(out,id,4,start,trial.trace(-1.1-r.nextDouble(left+2),enter,exit,true));
    }

    /** Cross a hill or a hollow while the destination sits on another
     * level. A ridge may reach the center well before either shoulder. */
    private void slope(DataOutputStream out,long seed,int lane) throws IOException {
        SplittableRandom r=new SplittableRandom(seed+0x9E3779B97F4A7C15L*(lane+1L));
        int length=r.nextInt(18,57);
        field(length);
        Body start=spawn();
        start.sprintAllowed=r.nextDouble()<.93;
        if (r.nextInt(4)==0) start.walkSpeed=r.nextBoolean()?.12f:r.nextBoolean()?.14f:.085f;
        if (r.nextInt(10)==0) start.jumpBoost=r.nextInt(1,3);
        if (r.nextBoolean()) {
            start.vz=r.nextDouble(.01,.16);
            start.vx=r.nextDouble(-.055,.055);
            start.sprint=start.sprintAllowed;
            start.previousForward=true;
        }
        int sign=r.nextInt(5)<3 ? 1 : -1;
        int limit=sign==1?3:2, delta=r.nextBoolean()?1:r.nextInt(1,limit+1);
        int spacing=r.nextInt(1,5), lastStart=length-3-spacing*(delta-1);
        int ramp=r.nextInt(3,Math.min(length-7,lastStart+1));
        double tilt=r.nextDouble(-.5,.5);
        int front=r.nextInt(3,length/2), back=r.nextInt(front+4,length-1);
        int left=r.nextInt(1,11),right=r.nextInt(1,11);
        if (r.nextBoolean()) left=r.nextInt(1,4);
        else right=r.nextInt(1,4);
        int peak=r.nextInt(1,limit+1);
        int ledge=r.nextInt(-2,3);
        Guide main=new Guide(length+1);
        main.start(.5,0,.5);
        for (int z=0;z<=length+4;z++) {
            for (int x=-20;x<=20;x++) {
                int begin=Math.max(3,Math.min(lastStart,ramp+(int)Math.round(tilt*x)));
                int level=z>=begin ? Math.min(delta,1+(z-begin)/spacing) : 0;
                int bank=Math.min(Math.min(left+x,right-x),Math.min(z-front+1,back-z+1));
                int h=sign*Math.max(level,Math.min(peak,bank));
                for (int y=-3;y<h;y++) world.put(x,y,z,STONE);
                for (int y=h;y<0;y++) world.put(x,y,z,AIR);
                if (z<=length) elevation[z][x+20]=h;
            }
        }
        for (int i=1;i<=length;i++) {
            int x=Integer.signum(ledge)*Math.min(Math.min(i,length-i),Math.abs(ledge));
            // Keep the guide walkable at a diagonal transition.
            if (Math.abs(elevation[i][x+20]-main.y(i-1))>1) x=0;
            main.add(.5+x,elevation[i][x+20],.5+i);
        }
        require(RacingLine.window(main,world)==length,"incomplete slope at lane "+lane);
        int id=2_000_000+lane;
        if (current!=null) {
            // Before comparing passes between levels, the planner ended
            // its search at the last node on the starting level.
            int prefix=length;
            while (prefix>0 && main.y(prefix)!=main.y(0)) prefix--;
            if (prefix<5) prefix=0;
            run(out,id,0,start,main);
            run(out,id,1,start,new RacingLine(world,main,prefix).choose(start,earlier,true));
            run(out,id,2,start,new RacingLine(world,main,prefix).choose(start,current,true));
            run(out,id,3,start,new RacingLine(world,main,length).choose(start,current,true));
            require(main.index()==0,"a comparison moved the original cursor");
            run(out,id,4,start,main);
            return;
        }
        RacingLine trial=new RacingLine(world,main,length);
        List<Guide> passes=new ArrayList<>();
        if (ledge!=0) passes.add(trial.trace(0,0,0,true));
        trial.slopes(passes::add);
        run(out,id,0,start,main);
        for (int i=0;i<passes.size();i++) run(out,id,i+1,start,passes.get(i));
    }

    private static void require(boolean valid,String why) {
        if (!valid) throw new AssertionError(why);
    }

    private void terraces(CadenceModel.Session actor) {
        field(48);
        LineTime profile=new LineTime();
        Guide straight=straight(48);
        Body start=spawn();
        float[] empty=profile.observe(straight,start,world).clone();
        world.put(1,0,17,STONE);
        float[] left=profile.observe(straight,start,world).clone();
        world.put(1,0,17,AIR);
        world.put(-1,0,17,STONE);
        float[] right=profile.observe(straight,start,world);
        require(Arrays.equals(empty,0,128,left,0,128) && left[128]>empty[128],
                "a block beside the same center line changes clearance only");
        require(Arrays.equals(left,right),"mirror the shoulder features");
        world.put(-1,0,17,AIR);
        require(Arrays.equals(empty,profile.observe(straight,start,world)),"forget the removed shoulder");
        Guide ridge=new Guide(49);
        ridge.start(.5,0,.5);
        for (int i=1;i<=48;i++) {
            int height=i<10 || i>34 ? 0 : Math.min(3,Math.min(i-9,35-i));
            ridge.add(.5,height,i+.5);
            for (int h=0;h<height;h++) {
                for (int x=-10;x<=2-h;x++) world.put(x,h,i,STONE);
            }
        }
        require(RacingLine.window(ridge,world)==48,"recognize a terraced field");
        RacingLine trial=new RacingLine(world,ridge,48);
        Guide over=trial.trace(0,0,0,true);
        require(over!=null && over.y(16)==3 && trial.trace(0,0,0,false)==null,"jump on each terrace");
        require(trial.trace(2.25,7,7,true)!=null && trial.trace(2.25,7,7,false)==null,"one step shoulder");
        require(trial.trace(3.2,7,7,false)!=null,"open outside pass");
        if (actor!=null) {
            Guide choice=trial.choose(spawn(),actor,true);
            require(choice!=ridge && trial.peak()>=1 && trial.peak()<=Guide.MAX_DEVIATION,
                    "compare the low shoulder with three climbs");
            Guide walk=new RacingLine(world,ridge,48).choose(spawn(),actor,false);
            require(walk!=ridge && walk.y(walk.last())==0,"flat pass with jumping disabled");
            for (int i=0;i<=walk.last();i++) require(walk.y(i)==0 && !walk.shallow(i),"unexpected climb");
        }
        world.put(3,-1,20,LAVA);
        require(trial.trace(3.2,7,7,true)==null,"no shoulder over lava");
        world.put(3,-1,20,AIR);
        require(trial.trace(3.2,7,7,true)==null,"no missing support");
        world.put(0,3,23,STONE);
        require(trial.trace(0,0,0,true)==null && RacingLine.window(ridge,world)==9,"fourth block");
        world.put(0,3,23,AIR);
        world.put(0,5,23,STONE);
        require(trial.trace(0,0,0,true)==null,"head clearance above the hill");

        field(48);
        Guide dip=new Guide(49);
        dip.start(.5,0,.5);
        for (int i=1;i<=48;i++) {
            int depth=i<12 || i>30 ? 0 : i==12 || i==30 ? 1 : 2;
            dip.add(.5,-depth,i+.5);
            for (int h=0;h<depth;h++) world.put(0,-1-h,i,AIR);
            world.put(0,-1-depth,i,STONE);
        }
        require(RacingLine.window(dip,world)==48,"recognize a dry channel");
        trial=new RacingLine(world,dip,48);
        Guide channel=trial.trace(0,0,0,true);
        require(channel!=null && channel.y(25)==-2,"follow the dry bottom");
        world.put(0,-2,22,WATER);
        require(trial.trace(0,0,0,true)==null,"water in channel");
        world.put(0,-2,22,AIR);
        world.put(0,-3,22,AIR);
        require(trial.trace(0,0,0,true)==null,"hole in channel");
    }

    private void slopes(CadenceModel.Session actor) {
        for (int delta:new int[]{-2,-1,1,2,3}) {
            int n=28;
            field(n);
            Guide line=new Guide(n+1);
            line.start(.5,0,.5);
            for (int z=0;z<=n;z++) {
                int h=Integer.signum(delta)*Math.min(Math.abs(delta),Math.max(0,z-10));
                for (int x=-19;x<=19;x++) {
                    for (int y=-3;y<h;y++) world.put(x,y,z,STONE);
                    for (int y=h;y<0;y++) world.put(x,y,z,AIR);
                }
                if (z>0) line.add(.5,h,z+.5);
            }
            int end=RacingLine.window(line,world);
            require(end==n,"rejoin at a new height");
            var trial=new RacingLine(world,line,end);
            require(trial.trace(0,0,0,false)==null,"slope needs elevation checks");
            List<Guide> variants=new ArrayList<>();
            trial.slopes(variants::add);
            require(variants.size()>=4,"slope side options");
            for (Guide pass:variants) {
                require(pass.y(pass.last())==delta && pass.x(pass.last())==.5
                        && pass.z(pass.last())==.5+n,"same slope endpoint");
                for (int i=1;i<=pass.last();i++) {
                    require(Math.abs(pass.y(i)-pass.y(i-1))<=1,"too steep");
                    require(line.lateralSquared(pass.x(i),pass.z(i))<=15*15,"outside suggestion limit");
                }
            }
            if (actor!=null) require(trial.choose(spawn(),actor,false)==line,"slope requires jump permission");
            for (Material m:new Material[]{LAVA,WATER,UNKNOWN,AIR}) {
                world.put(0,delta-1,n,m);
                require(trial.trace(2.25,5,5,true)==null,"unsafe slope endpoint "+m);
            }
            world.put(0,delta-1,n,STONE);
            world.put(0,delta+1,n,STONE);
            require(trial.trace(0,0,0,true)==null,"no headroom at new height");
        }
    }

    private void prefix(CadenceModel.Session actor) {
        if (actor==null) return;
        // Same first 48 blocks as the terraces test, then a step down.
        // Disabling jumps must leave that final descent untouched and
        // still allow running around the ridge before it.
        field(58);
        Guide line=new Guide(59);
        line.start(.5,0,.5);
        for (int i=1;i<=58;i++) {
            int height=i>48 ? -1 : i<10 || i>34 ? 0 : Math.min(3,Math.min(i-9,35-i));
            line.add(.5,height,.5+i);
            for (int h=0;h<height;h++) for (int x=-10;x<=2-h;x++) world.put(x,h,i,STONE);
            if (height<0) for (int x=-20;x<=20;x++) {
                world.put(x,-1,i,AIR);
                world.put(x,-2,i,STONE);
            }
        }
        require(RacingLine.window(line,world)==58,"see past the first hill");
        for (boolean jumps:new boolean[]{false,true}) {
            RacingLine trial=new RacingLine(world,line,58);
            Guide pass=trial.choose(spawn(),actor,jumps);
            int end=pass.last();
            require(pass!=line && end>10,"keep the earlier side pass");
            require(pass.z(end)==58.5 && pass.x(end)==.5 && pass.y(end)==-1,"unmodified goal");
            for (int i=0;i<=end;i++) {
                require(line.lateralSquared(pass.x(i),pass.z(i))<=225,"pass leaves guide range");
                if (jumps) continue;
                if (i<=end-10) require(pass.y(i)==0 && !pass.shallow(i),"unexpected climb before descent");
                else require(pass.y(i)==-1 && pass.z(i)==58.5-(end-i) && pass.x(i)==.5,"changed tail");
            }
        }
    }

    private void checks(CadenceModel.Session actor) {
        prefix(actor);
        slopes(actor);
        terraces(actor);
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
        for (int sign:new int[]{-1,1}) {
            field(48);
            Guide down=new Guide(3);
            down.start(0.5,0,0.5);
            down.add(0.5+sign,-1,1.5);
            down.add(0.5+sign,-1,2.5);
            world.put(sign,-1,1,AIR);
            world.put(sign,-2,1,STONE);
            world.put(sign,-1,2,AIR);
            world.put(sign,-2,2,STONE);
            require(RacingLine.corners(world,down)==down,"both high shoulders clear");
            world.put(sign,-1,0,AIR);
            Guide around=RacingLine.corners(world,down);
            require(around.last()==3 && around.x(1)==0.5 && around.z(1)==1.5 && around.y(1)==0
                    && !around.shallow(1) && around.y(2)==-1,"take supported side down");
            Body step=spawn();
            step.z=1.13;
            around.update(step,world,frame,true);
            require(around.index()==0,"keep back foot on shoulder");
            step.z=1.42;
            around.update(step,world,frame,true);
            require(around.index()==1,"turn after clearing hole");
            world.put(sign,1,1,STONE);
            require(RacingLine.corners(world,down)==down,"no headroom above step down");
            world.put(sign,1,1,AIR);
            world.put(0,-1,1,LAVA);
            require(RacingLine.corners(world,down)==down,"no safe upper shoulder");
        }
        field(48);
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
        boolean relief=args[0].equals("relief");
        boolean routes=args[0].equals("routes");
        if (routes && args.length!=7) throw new IllegalArgumentException("routes DIR SEED MAPS WORKERS PREVIOUS CURRENT");
        boolean slopes=routes || args[0].equals("slopes");
        if (!slopes && !relief && !args[0].equals("sample"))
            throw new IllegalArgumentException("sample, relief, slopes, routes, verify or check");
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
                    if (routes) {
                        lab.earlier=weights(args[5]).new Session();
                        lab.current=weights(args[6]).new Session();
                    }
                    try (DataOutputStream out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(
                            dir.resolve("part-"+id+".f32"),StandardOpenOption.CREATE_NEW)))) {
                        for (int lane=id;lane<lanes;lane+=workers) {
                            if (slopes) lab.slope(out,seed,lane);
                            else if (relief) lab.relief(out,seed,lane);
                            else lab.sample(out,seed,lane);
                        }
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
