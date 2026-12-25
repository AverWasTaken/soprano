/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.IntStream;

import static baritone.pathing.neural.Material.*;

/**
 * The rest of the lab asks if the player arrives. This one asks how it looked.
 * Ordinary overworld shaped ground, a plain A* route, and the live driver's
 * decision order. Counts the ticks spent jogging where a player would be hopping.
 */
final class FlowLab {
    static final int SIZE=112, BASE=20;
    static final String[] KINDS={"flat","plains","hills","forest","rough","lanes","caves","village"};

    /** One column height per cell. Trunks and walls are just tall columns. */
    static final class Land {
        final GridWorld world=new GridWorld(0,0,0,SIZE,64,SIZE);
        final int[] h=new int[SIZE*SIZE];
        // air under the ceiling. only the caves have one
        final int[] room=new int[SIZE*SIZE];
        // feet height, where it isn't simply the block's top
        final double[] top=new double[SIZE*SIZE];
        double top(int x,int z) { return x<0 || z<0 || x>=SIZE || z>=SIZE ? 60 : top[x*SIZE+z]; }
        boolean fits(int x,int z,int from,int to) { return h(x,z)+room[x*SIZE+z]>=Math.max(from,to)+2; }
        final Guide route;
        int h(int x,int z) { return x<0 || z<0 || x>=SIZE || z>=SIZE ? 60 : h[x*SIZE+z]; }

        private static double noise(long seed,double x,double z) {
            int ix=(int)Math.floor(x),iz=(int)Math.floor(z);
            double u=x-ix,v=z-iz;
            u=u*u*(3-2*u); v=v*v*(3-2*v);
            return (1-u)*((1-v)*at(seed,ix,iz)+v*at(seed,ix,iz+1))+u*((1-v)*at(seed,ix+1,iz)+v*at(seed,ix+1,iz+1));
        }
        private static double at(long seed,int x,int z) {
            return new SplittableRandom(seed^x*0x9E3779B97F4A7C15L^z*0xD1B54A32D192ED03L).nextDouble()*2-1;
        }

        Land(int kind,long seed) {
            Guide found=null;
            for (int attempt=0;found==null;attempt++) {
                if (attempt>200) throw new IllegalStateException("No route on "+KINDS[kind]);
                SplittableRandom r=new SplittableRandom(seed*31+kind*1009L+attempt*7919L);
                long n=r.nextLong();
                double amp=new double[]{0,1.6,9,1.4,4.5,0,6,2.6}[kind],wave=new double[]{1,17,27,19,11,1,19,15}[kind];
                for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE;z++) {
                    double y=amp*noise(n,x/wave,z/wave)+(kind==0||kind==5 ? 0 : amp*.3*noise(n+1,x/wave*2.3,z/wave*2.3));
                    h[x*SIZE+z]=BASE+(int)Math.round(y);
                    room[x*SIZE+z]=kind==6 ? Math.max(0,(int)Math.round(3.4+4*noise(n+2,x/6.,z/6.))) : 40;
                }
                if (kind==4) for (int i=0;i<260;i++) h[r.nextInt(SIZE*SIZE)]+=1+r.nextInt(3)/2;
                if (kind==3) for (int i=0;i<330;i++) h[r.nextInt(SIZE*SIZE)]+=5;
                if (kind==5) lanes(r);
                world.clear();
                for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE;z++) for (int y=Math.max(0,h(x,z)-6);y<h(x,z);y++) world.put(x,y,z,STONE);
                if (kind==6) for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE;z++) for (int y=h(x,z)+room[x*SIZE+z];y<h(x,z)+room[x*SIZE+z]+6;y++) world.put(x,y,z,STONE);
                for (int i=0;i<h.length;i++) top[i]=h[i];
                if (kind==7) village(r);
                int sx=8+r.nextInt(8),sz=8+r.nextInt(8);
                int gx=r.nextBoolean() ? SIZE-10-r.nextInt(8) : 12+r.nextInt(SIZE-24), gz=SIZE-10-r.nextInt(8);
                if (kind==5) { sx=2+sx/6*6; sz=2+sz/6*6; gx=2+gx/6*6; gz=2+gz/6*6; }
                found=path(sx,sz,gx,gz);
            }
            route=found;
            // full blocks the flow won't touch, so somebody else has to take over at a run
            if (Boolean.getBoolean("strips")) for (int x=0;x<SIZE;x++) for (int z=30;z<SIZE;z++) if ((z-30)%24<WIDE) world.put(x,h(x,z)-1,z,STRIP);
        }

        // caves and towns. four wide rooms, four wide doors in some of the walls, right angles everywhere
        private void lanes(SplittableRandom r) {
            long gate=r.nextLong();
            for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE;z++) {
                boolean wx=x%6==5 || x%6==0,wz=z%6==5 || z%6==0;
                boolean open=!wx && !wz;
                if (wx && !wz) open=at(gate,x/6+(x%6==5 ? 1 : 0),z/6)>-.2;
                else if (wz && !wx) open=at(gate+1,x/6,z/6+(z%6==5 ? 1 : 0))>-.2;
                if (!open) h[x*SIZE+z]=BASE+4;
            }
        }

        // same shape of route as the real planner. sprint costs, a diagonal needs one open shoulder
        // roads, plots, slab floors, a rug here and there, and fences around things for no reason
        private void village(SplittableRandom r) {
            for (int i=0;i<70;i++) {
                int x0=r.nextInt(SIZE),z0=r.nextInt(SIZE),kind=r.nextInt(6),wide=kind==0 ? 3 : 3+r.nextInt(7),len=kind==0 ? 12+r.nextInt(25) : 3+r.nextInt(7);
                boolean turn=r.nextBoolean();
                for (int a=0;a<len;a++) for (int b=0;b<wide;b++) {
                    int x=x0+(turn ? a : b),z=z0+(turn ? b : a);
                    if (x>=SIZE || z>=SIZE) continue;
                    int y=h(x,z),c=x*SIZE+z;
                    world.put(x,y,z,AIR);
                    world.put(x,y-1,z,STONE);
                    top[c]=y;
                    switch (kind) {
                        case 0 -> { world.put(x,y-1,z,DIRT_PATH); top[c]=y-1/16.; }
                        case 1 -> { world.put(x,y-1,z,FARMLAND); top[c]=y-1/16.; }
                        case 2 -> { world.put(x,y,z,SLAB); top[c]=y+.5; }
                        case 3 -> { world.put(x,y,z,CARPET); top[c]=y+1/16.; }
                        case 4 -> { if (a==0 || b==0 || a==len-1 && b!=wide/2) { world.put(x,y,z,FENCE); top[c]=y+1.5; } }
                        case 5 -> { if (a%2==0) { world.put(x,y,z,SLAB); top[c]=y+.5; } }
                    }
                }
            }
            // stairs only face one way in here, so they go where the ground does
            for (int x=0;x<SIZE;x++) for (int z=0;z<SIZE-1;z++) {
                if (top(x,z)==h(x,z) && h(x,z+1)==h(x,z)+1 && r.nextInt(3)>0) { world.put(x,h(x,z),z,STAIRS); top[x*SIZE+z]=h(x,z)+1; }
            }
        }

        private Guide path(int sx,int sz,int gx,int gz) {
            double[] cost=new double[SIZE*SIZE];
            int[] from=new int[SIZE*SIZE];
            Arrays.fill(cost,Double.POSITIVE_INFINITY);
            PriorityQueue<double[]> open=new PriorityQueue<>(Comparator.comparingDouble(a->a[0]));
            int start=sx*SIZE+sz,goal=gx*SIZE+gz;
            if (h[goal]>BASE+12 || h[start]>BASE+12 || top[goal]!=h[goal] || top[start]!=h[start]) return null;
            cost[start]=0; from[start]=-1;
            open.add(new double[]{0,start,0});
            while (!open.isEmpty()) {
                double[] top=open.poll();
                int c=(int)top[1],x=c/SIZE,z=c%SIZE;
                if (top[2]>cost[c]) continue;
                if (c==goal) break;
                for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) {
                    if (dx==0 && dz==0) continue;
                    int tx=x+dx,tz=z+dz;
                    double up=top(tx,tz)-top(x,z);
                    if (tx<4 || tz<4 || tx>=SIZE-4 || tz>=SIZE-4 || up>1.1251 || up<-3
                            || !fits(tx,tz,h(x,z),h(tx,tz)) || !fits(x,z,h(x,z),h(tx,tz))) continue;
                    double step;
                    if (dx!=0 && dz!=0) {
                        boolean a=top(tx,z)<=top(x,z)+.1 && fits(tx,z,h(x,z),h(x,z)),b=top(x,tz)<=top(x,z)+.1 && fits(x,tz,h(x,z),h(x,z));
                        if (Math.abs(up)>.1 || !a && !b) continue;
                        step=a && b ? 3.564*Math.sqrt(2) : 4.633*Math.sqrt(2);
                    } else step=up>.6 ? 8.1 : up>-.6 ? 3.564 : up>=-1.1 ? 7.6 : 9+3*-up;
                    int t=tx*SIZE+tz;
                    if (cost[c]+step<cost[t]-1e-9) {
                        cost[t]=cost[c]+step;
                        from[t]=c;
                        int ax=Math.abs(tx-gx),az=Math.abs(tz-gz);
                        open.add(new double[]{cost[t]+3.564*(Math.max(ax,az)+.4142*Math.min(ax,az)),t,cost[t]});
                    }
                }
            }
            if (!Double.isFinite(cost[goal]) || goal==start) return null;
            ArrayList<Integer> cells=new ArrayList<>();
            for (int c=goal;c>=0;c=from[c]) cells.add(c);
            Collections.reverse(cells);
            if (cells.size()<45) return null;
            Guide g=new Guide(cells.size());
            for (int i=0;i<cells.size();i++) {
                int x=cells.get(i)/SIZE,z=cells.get(i)%SIZE;
                if (i==0) g.start(x+.5,top(x,z),z+.5); else g.add(x+.5,top(x,z),z+.5);
            }
            return g;
        }

        Body start() {
            Body b=new Body();
            b.x=route.x(0); b.y=route.y(0); b.z=route.z(0);
            b.vy=-.0784; b.ground=b.vertical=true; b.safeFallDistance=3;
            return b;
        }
    }

    static volatile int lost;
    static final java.util.Map<String,Integer> whys=new java.util.concurrent.ConcurrentSkipListMap<>();

    static final class Models {
        final CadenceModel actor,flight,approach,corner,line;
        interface Reader { CadenceModel read(InputStream in) throws IOException; }
        static CadenceModel load(Path dir,String name,Reader r) throws IOException {
            try (var in=new BufferedInputStream(Files.newInputStream(dir.resolve(name)))) { return r.read(in); }
        }
        Models(Path dir) throws IOException {
            String own=System.getProperty("actor");
            if (own==null) actor=load(dir,"Cadence-1.bin",CadenceModel::read);
            else try (var in=new BufferedInputStream(Files.newInputStream(Path.of(own)))) { actor=CadenceModel.read(in); }
            flight=load(dir,"Cadence-1-Flight.bin",CadenceModel::readFlight);
            approach=load(dir,"Cadence-1-Approach.bin",CadenceModel::readFlight);
            corner=load(dir,"Cadence-1-Corner.bin",CadenceModel::readCorner);
            line=load(dir,"Cadence-1-Line.bin",CadenceModel::readLineTime);
        }
    }

    /** What happened on one tick, with the reason if a hop was turned down. */
    record Row(double x,double y,double z,double speed,boolean ground,boolean sprint,boolean jump,boolean hit,float yaw,String act,String want,String veto) {}

    interface Player { Keys next(Body b,float camera); String act(); String want(); String veto(); }

    /** CadenceDriver.next() without the game around it. Keep the order identical. */
    static final class Driver implements Player {
        private static final int WINDOW=72;
        final MotionWorld world;
        final Guide whole;
        final Models m;
        int from,last,adviceIndex,jumpTick,reconsider;
        Guide advice,route;
        MotionGuard guard;
        Flight jump;
        Corner corner;
        Corner.Turn turn;
        final CadenceModel.Session actor,ja,aa,ca;
        final Flight.Plan plan=new Flight.Plan();
        final Frame frame=new Frame();
        final float[] choices=new float[Action.ALL.length];
        double lastFloor,takeoffFloor;
        float yaw;
        MotionGuard.Exit exit=MotionGuard.Exit.RELEASE;
        Keys sent=Keys.NONE;
        Flight.Target retry;
        float[] ranks;
        String act="",want="",veto="";
        Flow flow;
        static final boolean FLOW=Boolean.getBoolean("flow");

        Driver(MotionWorld world,Guide whole,Models m,Body b) {
            this.world=world; this.whole=whole; this.m=m;
            actor=m.actor.new Session(); ja=m.flight.new Session(); aa=m.approach.new Session(); ca=m.corner.new Session();
            begin(0,b);
            if (FLOW) flow=new Flow(world,Runnable::run,.15f);
        }
        public String act() { return act; }
        public String want() { return want; }
        public String veto() { return veto; }

        void begin(int at,Body b) {
            from=at;
            int n=Math.min(WINDOW,whole.last()-at);
            advice=new Guide(n+1);
            advice.start(whole.x(at),whole.y(at),whole.z(at));
            for (int i=1;i<=n;i++) advice.add(whole.x(at+i),whole.y(at+i),whole.z(at+i));
            int w=RacingLine.window(advice,world);
            reconsider=RacingLine.nextWindow(advice,world,w);
            Guide chosen=w>0 ? new RacingLine(world,advice,w).choose(b,m.line.new Session(),true) : advice;
            route=RacingLine.corners(world,chosen);
            guard=new MotionGuard(world,true,advice,3,new Passages(world,advice));
            jump=new Flight(world,advice);
            corner=new Corner(world,advice);
            jumpTick=-1; turn=null;
            lastFloor=b.y;
            exit=MotionGuard.Exit.RELEASE;
        }

        int tick;
        // randomLooking113 is two degrees of noise by default, and it's the same noise for the fork
        static final double SHAKE=Double.parseDouble(System.getProperty("shake","2"));
        static float shaky(float cur,float want,int t) {
            double r=new SplittableRandom(t*77L).nextDouble()-.5;
            if (Math.abs(r)<.1) r*=4;
            return mouse(cur,want+(float)(r*SHAKE));
        }
        static float mouse(float cur,float want) {
            double d=Math.IEEEremainder(want-cur,360);
            return cur+(float)(Math.rint(d/.15)*.15);
        }
        private java.util.function.Supplier<Flight.Aim> aim() {
            return () -> {
                float[] y={yaw};
                int[] t={tick};
                return k -> { if (k.forward()!=0) y[0]=shaky(y[0],k.yaw(),t[0]++); return y[0]; };
            };
        }

        private boolean apply(Body b,Keys k,String name) {
            Keys e=new Keys(k.forward(),k.left(),k.jump(),k.sprint(),k.sneak(),k.forward()==0 ? yaw : shaky(yaw,k.yaw(),tick),0);
            if (jumpTick>=0 && (name.equals("FLIGHT") || name.equals("CORNER"))) {
                if (!(turn!=null ? corner.safe(b,turn,plan,jumpTick,e,yaw) : jump.safe(b,plan,jumpTick,e,yaw,takeoffFloor))) return false;
                exit=MotionGuard.Exit.RELEASE;
                return send(e,name);
            }
            MotionGuard.Exit p=guard.assess(b,e,yaw,lastFloor,route);
            if (guard.clippedJump() && !rises(4,b.y+.05)) { if (k.jump()) veto+="clip "; return false; }
            if (p==MotionGuard.Exit.REJECT) { if (k.jump()) veto+="guard "; return false; }
            exit=p;
            return send(e,name);
        }
        private boolean send(Keys k,String name) { sent=k; act=name; return true; }
        private boolean rises(int n,double above) {
            for (int i=route.index()+1;i<=Math.min(route.last(),route.index()+n);i++) if (route.y(i)>above) return true;
            return false;
        }
        private boolean carry(Body b) {
            if (jumpTick<0 || jumpTick>=plan.length) return false;
            if (!apply(b,plan.requested[jumpTick],turn!=null ? "CORNER" : "FLIGHT")) return false;
            jumpTick++;
            return true;
        }
        private boolean launch(Body b,Flight.Target t) {
            float[] s=jump.scores(b,t,ja,aa);
            for (int i=0;i<3 && jump.choose(b,t,s,true,plan,aim());i++) {
                jumpTick=0; takeoffFloor=b.y;
                if (carry(b)) return true;
                s[plan.id]=Float.NEGATIVE_INFINITY;
            }
            jumpTick=-1; retry=t; ranks=s;
            return false;
        }
        private boolean choice(Body b,boolean first) {
            Action a=Action.take(choices);
            if (a==null) return false;
            if (first) want=a.name();
            Keys k=a.keys(frame,b);
            if (!a.usable(b,k,false)) return false;
            if (k.jump() && corner.approach(b,route)) { veto+="approach "; return false; }
            if (k.jump() && !rises(2,b.y+b.step) && corner.hopsBeside(b,k,advice,adviceIndex,yaw)) { veto+="purple "; return false; }
            if (first) {
                Keys s=guard.steadyRun(b,frame,route,lastFloor,a,yaw);
                if (s!=null && apply(b,s,"steady-run")) return true;
            }
            return apply(b,k,a.name());
        }

        @Override
        public Keys next(Body b,float camera) {
            tick++; yaw=camera; want=veto=""; act="";
            if (b.ground) lastFloor=b.y;
            if (flow!=null && flow.flying()) {
                Keys k=flow.next(b,yaw,Float.NaN,advice,from+advice.last()==whole.last(),guard,aim());
                if (k!=null) { if (k.jump()) whys.merge(corner.hopsBeside(b,k,advice,adviceIndex,yaw) ? "hop purple" : "hop",1,Integer::sum); exit=MotionGuard.Exit.CARRY; send(new Keys(k.forward(),0,k.jump(),k.sprint(),false,k.forward()==0 ? yaw : shaky(yaw,k.yaw(),tick),0),"FLOW"); return sent; }
                lost++;
                whys.merge(flow.why(),1,Integer::sum);
            }
            if (jumpTick>=0) {
                if (jumpTick<plan.length && carry(b)) return sent;
                jumpTick=-1; turn=null;
            }
            route.update(b,world,frame,from+advice.last()==whole.last());
            boolean flowed=flow!=null && flow.active();
            adviceIndex=route==advice && !flowed ? route.index() : advice.nearestNode(b);
            boolean on=b.ground && (int)Math.floor(b.x)==(int)Math.floor(advice.x(adviceIndex))
                    && (int)Math.floor(b.z)==(int)Math.floor(advice.z(adviceIndex)) && Math.abs(b.y-advice.y(adviceIndex))<.1;
            if (flow!=null && flow.active() && b.ground) on=true;
            if (on && adviceIndex>0 && (from+advice.last()<whole.last() && adviceIndex>=WINDOW/2
                    || adviceIndex>=reconsider && adviceIndex+5<=advice.last())) {
                begin(from+adviceIndex,b);
                route.update(b,world,frame,from+advice.last()==whole.last());
                adviceIndex=0;
            }
            if (flow!=null && b.ground) {
                Keys k=flow.next(b,yaw,Float.NaN,advice,from+advice.last()==whole.last(),guard,aim());
                if (k!=null) { if (k.jump()) whys.merge(corner.hopsBeside(b,k,advice,adviceIndex,yaw) ? "hop purple" : "hop",1,Integer::sum); exit=MotionGuard.Exit.CARRY; send(new Keys(k.forward(),0,k.jump(),k.sprint(),false,k.forward()==0 ? yaw : shaky(yaw,k.yaw(),tick),0),"FLOW"); return sent; }
                whys.merge(flow.why(),1,Integer::sum);
                if (flowed && adviceIndex>0 && adviceIndex<advice.last()) {
                    begin(from+adviceIndex,b);
                    return next(b,camera);
                }
            }
            turn=corner.next(b,route);
            if (turn!=null) {
                float[] s=ca.logits(corner.observe(b,turn));
                for (int i=0;i<3 && corner.choose(b,turn,s,plan,aim());i++) {
                    jumpTick=0; takeoffFloor=b.y;
                    if (carry(b)) return sent;
                    s[plan.id]=Float.NEGATIVE_INFINITY;
                }
                turn=null; jumpTick=-1;
            }
            retry=null;
            if (jump.targets(b,route,false,t -> {
                if (corner.dropsBeside(b,t,advice,adviceIndex,yaw)) { veto+="purpledrop "; return false; }
                return launch(b,t);
            })) return sent;
            System.arraycopy(actor.logits(frame.vector),0,choices,0,choices.length);
            if (retry!=null && jump.setup(b,retry,frame,choices,ranks,true,plan,aim())) {
                jumpTick=0; takeoffFloor=b.y;
                if (carry(b)) return sent;
                jumpTick=-1;
            }
            Action run=guard.downhill(b,frame,route,choices);
            if (run!=null && apply(b,run.keys(frame,b),run.name())) return sent;
            for (int i=0;i<(b.ground ? Action.ALL.length : 1);i++) if (choice(b,i==0)) return sent;
            if (b.ground) return null;
            Keys c=switch (exit) {
                case CARRY -> new Keys(1,0,false,sent.sprint() && b.canSprint(),false,sent.yaw(),0);
                case CUSHION -> new Keys(0,0,false,false,true,sent.yaw(),0);
                default -> Keys.NONE;
            };
            if (apply(b,c,"landing") || apply(b,Action.BRAKE.keys(frame,b),"brake")) return sent;
            send(Keys.NONE,"release");
            return sent;
        }
    }

    /** Stops ten blocks early. Braking at the goal is somebody else's problem. */
    static final boolean FINISH=Boolean.getBoolean("finish");
    static final java.util.concurrent.atomic.AtomicInteger overshot=new java.util.concurrent.atomic.AtomicInteger();
    static final Material STRIP=Material.valueOf(System.getProperty("strip","SOUL_SOIL"));
    static final int WIDE=Integer.getInteger("wide",3);
    static final boolean SHOVE=Boolean.getBoolean("shove");
    static final java.util.concurrent.atomic.AtomicInteger hurt=new java.util.concurrent.atomic.AtomicInteger(),backwards=new java.util.concurrent.atomic.AtomicInteger();
    static boolean there(Body b,double x,double z,double y) { return Math.abs(b.x-x)<.5 && Math.abs(b.z-z)<.5 && b.y>y-.13 && b.y<y+.87; }
    static List<Row> lose(String why,Land land,Player p,Body b,List<Row> rows) {
        StringBuilder o=new StringBuilder("LOST "+why+" t="+rows.size());
        if (p instanceof Driver d) o.append(String.format(" node %d/%d lost=%d",d.from+d.adviceIndex,d.whole.last(),lost));
        for (Row r:rows.subList(Math.max(0,rows.size()-Integer.getInteger("tail",12)),rows.size())) o.append("\n   ").append(r);
        int x=(int)Math.floor(b.x),z=(int)Math.floor(b.z),y=(int)Math.floor(b.y);
        for (int k=-2;k<=2;k++) { o.append("\n   "); for (int j=-3;j<=3;j++) { int h=y+4; while (h>y-6 && land.world.at(x+j,h-1,z+k)==Material.AIR) h--; o.append(String.format("%4d",h-y)); } }
        if (p instanceof Driver d) {
            o.append("\n   route idx "+d.route.index()+"/"+d.route.last()+" same="+(d.route==d.advice)+":");
            for (int i=Math.max(0,d.route.index()-3);i<=Math.min(d.route.last(),d.route.index()+8);i++) o.append(String.format(" (%.2f,%.0f,%.2f%s)",d.route.x(i),d.route.y(i),d.route.z(i),d.route.shallow(i)?" sh":""));
            o.append("\n   advice:");
            for (int i=Math.max(0,d.adviceIndex-3);i<=Math.min(d.advice.last(),d.adviceIndex+8);i++) o.append(String.format(" (%.1f,%.0f,%.1f)",d.advice.x(i),d.advice.y(i),d.advice.z(i)));
        }
        for (Row r:rows.stream().filter(r -> r.speed<.05).limit(1).toList()) {
            int at=rows.indexOf(r);
            o.append(String.format("\n   first stuck t=%d field ",at));
            for (Row q:rows.subList(Math.max(0,at-14),Math.min(rows.size(),at+30))) o.append(String.format("\n   %.2f %.2f %.2f v%.2f %s%s%s%s yaw %.1f %s",q.x,q.y,q.z,q.speed,q.ground?"G":"-",q.jump?"J":".",q.sprint?"S":".",q.hit?"H":".",q.yaw,q.act));
        }
        System.err.println(o);
        return null;
    }
    static List<Row> ride(Land land,Player p,int limit) {
        List<Row> rows=new ArrayList<>();
        Body b=land.start();
        MotionSim sim=new MotionSim(land.world);
        sim.reset(b);
        Guide g=land.route;
        double ex=g.x(g.last()),ez=g.z(g.last());
        boolean was=false;
        float yaw=Frame.angle(g.x(1)-g.x(0),g.z(1)-g.z(0),0,1);
        for (int t=0;t<limit && !(FINISH ? there(b,ex,ez,g.y(g.last())) && b.ground && Math.hypot(b.vx,b.vz)<.03 : Math.hypot(b.x-ex,b.z-ez)<=10);t++) {
            if (SHOVE && rows.size()%60==40) {
                double way=new SplittableRandom(rows.size()*31L+(long)(b.x*1e3)).nextDouble(6.28);
                b.vx=b.vx/2+.4*Math.cos(way); b.vz=b.vz/2+.4*Math.sin(way);
                if (b.ground) { b.vy=.36; b.ground=false; }
            }
            double falling=b.y+b.fallDistance;
            Keys k=p.next(b,yaw);
            boolean in=FINISH && there(b,ex,ez,g.y(g.last()));
            if (was && !in) overshot.incrementAndGet();
            was=in;
            if (k==null && in) k=Keys.NONE;
            if (k==null) return lose("no input",land,p,b,rows);
            boolean ground=b.ground;
            if (!k.sprint()) b.sprint=false;
            sim.step(k,yaw);
            if (k.forward()!=0) yaw=k.yaw();
            if (b.ground && !ground && falling-b.y>3.01) hurt.incrementAndGet();
            if (rows.size()>12) {
                Row r=rows.get(rows.size()-12),q=rows.get(rows.size()-6);
                if (!SHOVE && (q.x-r.x)*(b.x-q.x)+(q.z-r.z)*(b.z-q.z)<-.05) { backwards.incrementAndGet(); if (Boolean.getBoolean("back")) System.err.printf("BACK t=%d left=%.1f act=%s at %.2f %.2f %.2f v=%.2f yaw=%.0f%n",rows.size(),Math.hypot(b.x-ex,b.z-ez),p.act(),b.x,b.y,b.z,Math.hypot(b.vx,b.vz),yaw); }
            }
            rows.add(new Row(b.x,b.y,b.z,Math.hypot(b.vx,b.vz),ground,k.sprint(),ground && k.jump(),b.horizontal && !b.minor,yaw,p.act(),p.want(),p.veto()));
            if (b.y<BASE-19) return lose("fell",land,p,b,rows);
        }
        return rows.size()==limit ? lose("timeout",land,p,b,rows) : rows;
    }

    static final class Tally {
        int runs,failed,ticks,ground,hops,contacts,toggles,longRuns;
        double distance,turning,shake;
        final Map<String,Integer> why=new TreeMap<>();
        void add(List<Row> rows,Land land) {
            runs++;
            if (rows==null) { failed++; return; }
            Guide g=land.route;
            Row end=rows.get(rows.size()-1);
            Body b=new Body();
            b.x=end.x; b.y=end.y; b.z=end.z;
            // the same denominator for everyone. a shorter line has to show up as a gain
            distance+=Math.hypot(end.x-g.x(0),end.z-g.z(0));
            ticks+=rows.size();
            int streak=0;
            double previous=0;
            for (int i=0;i<rows.size();i++) {
                Row r=rows.get(i);
                if (r.hit) contacts++;
                if (r.jump) hops++;
                if (r.ground && !r.jump) {
                    ground++;
                    if (++streak==5) longRuns++;
                    why.merge(r.veto.isEmpty() ? r.act.equals("FLIGHT") || r.act.equals("CORNER") ? r.act
                            : "model:"+(r.want.isEmpty() ? r.act : r.want) : r.veto.split(" ")[0],1,Integer::sum);
                } else if (r.jump) streak=0;
                if (i==0) continue;
                Row q=rows.get(i-1);
                if (q.sprint!=r.sprint) toggles++;
                double d=Math.IEEEremainder(r.yaw-q.yaw,360);
                turning+=Math.abs(d);
                shake+=Math.abs(d-previous);
                previous=d;
            }
        }
        public String toString() {
            StringBuilder s=new StringBuilder(String.format(Locale.ROOT,
                    "n=%d fail=%d ticks=%d net=%.2f b/s hops/s=%.2f jog=%.0f%% sprintFlips/100t=%.1f hits/100t=%.1f turn=%.1f shake=%.1f deg/t",
                    runs,failed,ticks,20*distance/Math.max(1,ticks),20.0*hops/Math.max(1,ticks),100.0*ground/Math.max(1,ticks),
                    100.0*toggles/Math.max(1,ticks),100.0*contacts/Math.max(1,ticks),turning/Math.max(1,ticks),shake/Math.max(1,ticks)));
            return s.append("  jogging because ").append(why).toString();
        }
    }

    public static void main(String[] a) throws Exception {
        Models models=new Models(Path.of(System.getProperty("assets","src/main/resources/assets/soprano/cadence")));
        int n=Integer.getInteger("n",40);
        long seed=Long.getLong("seed",1);
        if (System.getProperty("trace")!=null) {
            Land land=new Land(Integer.getInteger("kind",1),seed);
            Player p=new Driver(land.world,land.route,models,land.start());
            List<Row> rows=ride(land,p,1500);
            try (PrintWriter out=new PrintWriter(System.getProperty("trace"))) {
                if (rows!=null) for (Row r:rows) out.printf(Locale.ROOT,"%.3f\t%.3f\t%.3f\t%.3f\t%s\t%s\t%s\t%s\t%.1f\t%s\t%s\t%s%n",
                        r.x,r.y,r.z,r.speed,r.ground?"G":"-",r.sprint?"S":".",r.jump?"J":".",r.hit?"H":".",r.yaw,r.act,r.want,r.veto);
                else out.println("failed");
            }
            return;
        }
        int only=Integer.getInteger("kind",-1);
        for (int kind=0;kind<KINDS.length;kind++) {
            if (only>=0 && only!=kind) continue;
            final int k=kind;
            Tally t=new Tally();
            IntStream.range(0,n).parallel().mapToObj(i -> {
                Land land=new Land(k,seed+i);
                Player p=new Driver(land.world,land.route,models,land.start());
                return Map.entry(land,Optional.ofNullable(ride(land,p,1500)));
            }).toList().forEach(e -> t.add(e.getValue().orElse(null),e.getKey()));
            System.out.printf("%-7s %s%s%n",KINDS[kind],t," | backwards="+backwards+" hurt="+hurt+" overshot="+overshot+" "+whys);
        }
    }
}
