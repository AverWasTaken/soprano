/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import static baritone.pathing.neural.Material.*;

/**
 * The walking network learned from a script that only hops down long, flat, empty
 * lanes, so it jogs over every hill. This doesn't imitate anybody. It plays the next
 * second and a half forward in the simulator and keeps whichever string of strides
 * and hops gets furthest. A hop is half a second of nothing to do, so think then,
 * on another thread, and have the answer before the feet are back on the floor.
 */
public final class Flow {
    private static final int BEAM=10, HORIZON=30, TAIL=16, REACH=28, PAD=6, LEAD=4, LEAD_IN=3;
    private static final double MIN_LEFT=7, STOPPING=5, DIVE=9, ICY=12, RISE=1.2, WIDE=1.3, FAR=1e9;
    // letting go on blue ice is more of a suggestion
    private static final int SLIDE=200;
    private static final int[] TURNS={0,-8,8,-20,20,-40,40};
    private static final int[] STARTS={0,-25,25,-50,50,-80,80};
    // nobody flicks the mouse forty degrees in one tick
    private static final float SLEW=14;
    private static final long BUDGET=120_000_000L;

    private MotionWorld world;
    private final Executor worker;
    private MotionSim sim;
    private Plan plan;
    private int at, join=-1, wait, here;
    // clipped an edge and the floor is a tick or two later than promised
    private boolean afloat;
    private double anchorX, anchorZ;
    private int idle;
    // one pixel of mouse, in degrees. aim off the grid and the hop lands next to where we said
    private final float pixel;
    private CompletableFuture<Plan> pending;
    private Pool pool;
    // may we jump over nothing at all, and where on this stretch we'd have to
    private boolean parkour, relay;
    private double[][] gaps={};
    private boolean wading;
    // a jump we looked at and didn't like. the specialist gets it, with room for a run-up
    private double skipX=Double.NaN,skipZ;

    /** Where the route goes swimming. The first wet node, and one a few strokes further to aim a leap at. */
    public record Pool(double x,int y,double z,double farX,double farZ) {}

    public Flow(MotionWorld world,Executor worker,float pixel) {
        this.pixel=pixel;
        this.world=world;
        this.worker=worker;
        sim=new MotionSim(world);
    }

    /** Inputs for every tick, and where the feet should be before each of them. */
    static final class Plan {
        final Keys[] keys;
        final Body[] before;
        // true where the player is standing and may change their mind
        final boolean[] stop;
        // already over the edge and steering back. the way home may cross the drop, that's rather the point
        boolean rescue;
        // from here on it's hands off the keyboard, we're rolling to a stop on the goal
        int rest=Integer.MAX_VALUE;
        // ends with a splash
        boolean dive;

        Plan(List<Keys> keys,List<Body> before,List<Boolean> stop) {
            this.keys=keys.toArray(new Keys[0]);
            this.before=before.toArray(new Body[0]);
            this.stop=new boolean[stop.size()];
            for (int i=0;i<this.stop.length;i++) this.stop[i]=stop.get(i);
        }

        // some stairs are too steep to clear cleanly. fine if we knew, a surprise if we didn't
        boolean scrapes(int t) {
            for (int i=t;i<=Math.min(t+2,before.length-1);i++) if (before[i].horizontal && !before[i].minor) return true;
            return false;
        }

        boolean astray(int t,Body b) {
            return Math.hypot(before[t].x-b.x,before[t].z-b.z)>.35 || Math.abs(before[t].y-b.y)>.1;
        }

        int next(int from) {
            for (int i=from+1;i<stop.length;i++) if (stop[i]) return i;
            return stop.length-1;
        }

        boolean starts(Body b) {
            Body s=before[0];
            return b.ground && Math.abs(b.x-s.x)<.02 && Math.abs(b.y-s.y)<1e-3 && Math.abs(b.z-s.z)<.02
                    && Math.abs(b.vx-s.vx)<.01 && Math.abs(b.vz-s.vz)<.01;
        }
    }

    public void world(MotionWorld next) {
        world=next;
        sim=new MotionSim(next);
    }

    public void parkour(boolean allowed) { parkour=allowed; }
    /** Somebody who doesn't need a run-up takes over at the last node, so bring it all the way there. */
    public void relay(boolean on) { relay=on; }
    /** Null unless the last node of the route is the bank. */
    public void pool(Pool next) { pool=next; }

    public String why() { return why; }
    public boolean flying() { return plan!=null && (afloat || at>0 && !plan.stop[at]); }
    /** The rest of the plan ends standing on the goal. */
    public boolean finishing() { return plan!=null && plan.rest<Integer.MAX_VALUE; }
    public boolean active() { return plan!=null; }

    public void drop() {
        plan=null;
        afloat=false;
        pending=null;
        join=-1;
    }

    /** Where the rest of the plan goes, for the line on the screen. */
    public List<double[]> ahead(int ticks) {
        List<double[]> line=new ArrayList<>();
        if (plan==null) return line;
        for (int i=at;i<plan.before.length && i<=at+ticks;i++) line.add(new double[]{plan.before[i].x,plan.before[i].y,plan.before[i].z});
        return line;
    }

    /** The first searches run cold and miss their hop by a mile. Let them miss an imaginary one. */
    public static void warmup() {
        MotionWorld field=new MotionWorld() {
            public Material at(int x,int y,int z) { return y<Math.floorDiv(z+x/3,7) ? STONE : AIR; }
            public void boxes(int x,int y,int z,BoxList out) { if (at(x,y,z)==STONE) out.add(x,y,z,x+1,y+1,z+1); }
        };
        Guide line=new Guide(REACH+1);
        line.start(.5,0,.5);
        for (int i=1;i<=REACH;i++) line.add(.5,Math.floorDiv(i,7),i+.5);
        for (int i=0;i<12;i++) {
            Body b=new Body();
            b.x=b.z=.5;
            b.vy=-.08*.98f;
            b.ground=b.vertical=true;
            new Search(new Ground(field,line,0,REACH,false),.15f,Float.NaN,false).run(b,0,HORIZON,BEAM,Long.MAX_VALUE/4);
        }
    }

    private static boolean suited(Body b) {
        return b.canSprint() && !b.water && !b.lava && !b.climbing && !b.crouch && b.height==1.8f && b.step<1
                && b.useSpeed==1 && b.jumpBoost==0 && b.levitation==0 && !b.slowFall && b.gravity==.08
                && b.jumpStrength==.42f && b.walkSpeed>.07 && b.walkSpeed<.145;
    }

    // how far the ordinary ground goes. gaps, water, ice, stairs and doors all belong to somebody else
    private int reach(Body b,Guide route,int i,boolean finish) {
        int end=i;
        wading=wades(route,i);
        // whatever we're standing on right now has to be one of ours too. air is just the edge of something, and so is water
        Material under=Flight.floorAt(world,b.x,b.y,b.z);
        if (under!=AIR && under!=WATER && !under.thin() && !floor(under)) return i;
        while (end<route.last() && end<i+REACH) {
            int n=end+1;
            double rise=route.y(n)-route.y(end);
            if (rise>1.1251 || rise<-3 || route.shallow(n)
                    || Math.hypot(route.x(n)-route.x(end),route.z(n)-route.z(end))>1.5 && !leap(route,end)
                    || !floor(Flight.floorAt(world,route.x(n),route.y(n),route.z(n)))) break;
            end=n;
        }
        gaps=gaps(route,i,end);
        // we can stop on the goal, but not on the lip of whatever special thing sits right before it
        double room=0,stopping=STOPPING;
        // no sprinting to a stop on ice either. the old controller knows how to brake, leave it the room
        boolean icy=Flight.floorAt(world,route.x(route.last()),route.y(route.last()),route.z(route.last())).friction()>.8f;
        if (icy) stopping=ICY;
        if (finish && (end<route.last() || icy)) {
            for (int n=route.last();n>end;n--) room+=Math.hypot(route.x(n)-route.x(n-1),route.z(n)-route.z(n-1));
            while (end>i && room<stopping) {
                room+=Math.hypot(route.x(end)-route.x(end-1),route.z(end)-route.z(end-1));
                end--;
            }
        }
        return end;
    }

    // the route itself goes through a puddle somewhere up ahead. then the water is on the way, and cutting over it isn't
    private static boolean wades(Guide route,int from) {
        for (int i=from;i<=Math.min(route.last(),from+REACH);i++) if (route.shallow(i)) return true;
        return false;
    }

    // a hole in the route we can see across. around a wall is somebody else's party trick
    private boolean leap(Guide route,int i) {
        double ax=route.x(i),az=route.z(i),bx=route.x(i+1),bz=route.z(i+1),far=Math.hypot(bx-ax,bz-az);
        if (!parkour || far>5.1 || ax==skipX && az==skipZ) return false;
        // Flight needs the whole takeoff block to line up this corner jump.
        // Even the three initial sprint ticks can use up its run-up.
        if (route.y(i)==route.y(i+1) && Flight.Gap.fourByThree(bx-ax,bz-az)) return false;
        double feet=Math.max(route.y(i),route.y(i+1));
        for (double t=.5;t<far;t+=.5) {
            int x=(int)Math.floor(ax+(bx-ax)*t/far),z=(int)Math.floor(az+(bz-az)*t/far);
            for (int y=0;y<3;y++) if (world.at(x,(int)Math.floor(feet+1e-3)+y,z)!=AIR) return false;
        }
        return true;
    }

    private static double[][] gaps(Guide route,int from,int end) {
        List<double[]> list=new ArrayList<>();
        for (int i=Math.max(0,from-1);i<end;i++) {
            double ax=route.x(i),az=route.z(i),bx=route.x(i+1),bz=route.z(i+1);
            if (Math.hypot(bx-ax,bz-az)>1.5) list.add(new double[]{ax,az,bx,bz,Math.min(route.y(i),route.y(i+1))});
        }
        return list.toArray(new double[0][]);
    }

    private static double off(double[] gap,double x,double z) {
        double dx=gap[2]-gap[0],dz=gap[3]-gap[1];
        double t=Math.max(0,Math.min(1,((x-gap[0])*dx+(z-gap[1])*dz)/(dx*dx+dz*dz)));
        return Math.hypot(gap[0]+dx*t-x,gap[1]+dz*t-z);
    }

    private boolean crossing(Body b) {
        for (double[] g:gaps) if (off(g,b.x,b.z)<WIDE) return true;
        return false;
    }

    // things with a top we can run and land on. slime, honey and soul sand have opinions of their own
    private static boolean floor(Material m) {
        return switch (m) {
            case STONE, SLAB, STAIRS, DIRT_PATH, FARMLAND, CARPET, SNOW_2, SOUL_SOIL, ICE, PACKED_ICE, BLUE_ICE -> true;
            default -> false;
        };
    }

    /**
     * The request for this tick, or null if the usual controller should have it.
     * Only call with feet on the floor or while {@link #flying()}.
     */
    public Keys next(Body b,float camera,float look,Guide route,boolean finish,MotionGuard guard,Supplier<Flight.Aim> mouse) {
        if (wait>0) wait--;
        why="";
        view=look;
        // whatever we think is happening, it isn't
        if (plan==null || Math.hypot(b.x-anchorX,b.z-anchorZ)>.8) {
            anchorX=b.x;
            anchorZ=b.z;
            idle=0;
        } else if (++idle>15 && b.ground) {
            why="stuck";
            drop();
            wait=30;
            return null;
        }
        if (!suited(b)) { why="body"; drop(); return null; }
        // missed the water. how
        if (plan!=null && plan.dive && b.ground && at>=plan.keys.length) drop();
        int end=0;
        boolean standing=!flying(),resting=plan!=null && at>=plan.rest,goal=false;
        if (resting && at>=plan.keys.length) { why="there"; drop(); return null; }
        if (standing && !resting) {
            if (!b.ground || b.vy>0) { why="air"; drop(); return null; }
            // the route's own cursor waits at the bottom of a step even when we took another way up
            here=route.nearestNode(b);
            end=reach(b,route,here,finish);
            goal=finish && end==route.last();
            // changing our mind is free for as long as the feet are dry
            if (pool!=null && end==route.last() && Math.hypot(pool.x-b.x,pool.z-b.z)<DIVE) {
                Plan p=dive(b,camera);
                if (p!=null) {
                    drop();
                    plan=p;
                    at=0;
                    if (check(b,camera,guard,mouse)!=null) return plan.keys[at++];
                    drop();
                }
            }
            double left=0;
            for (int i=here+1;i<=end;i++) left+=Math.hypot(route.x(i)-route.x(i-1),route.z(i)-route.z(i-1));
            // whoever is next expects to find us on the route, so walk back onto it first
            boolean astray=Math.hypot(b.x-route.x(here),b.z-route.z(here))>.9 || Math.abs(b.y-route.y(here))>.1;
            if (left<(goal ? plan==null ? 3 : 0 : relay && end==route.last() ? plan==null ? 3 : pool==null ? .5 : 2 : plan==null ? MIN_LEFT : astray ? 2 : 5)) { why="reach"; drop(); return null; }
        }
        if (plan!=null && at==join) {
            Plan fresh=pending.getNow(null);
            pending=null;
            join=-1;
            if (fresh!=null && fresh.starts(b)) {
                plan=fresh;
                at=0;
            }
        }
        if (standing && !resting && plan!=null && (at>=plan.keys.length || plan.astray(at,b))) quick(b,camera,route,end,goal);
        if (plan==null) {
            if (wait>0) { why="wait"; return null; }
            if (!runIn(b,camera,route,end,goal)) { refuse(b); why="run in"; return null; }
        }
        Body landing=check(b,camera,guard,mouse);
        // the world, or our own shaky mouse, had other ideas. we're standing, so have a new one
        if (landing==null && standing && !resting) {
            quick(b,camera,route,end,goal);
            if (plan!=null) landing=check(b,camera,guard,mouse);
        }
        if (landing==null && !standing) landing=save(b,camera,guard,mouse);
        if (landing==null) {
            if (standing) refuse(b);
            drop();
            wait=3;
            return null;
        }
        if (pending==null && standing && !resting) {
            // far enough ahead for the other thread to finish, but not so far that we plan around old news
            int from=at;
            do from=plan.next(from); while (from<at+LEAD && from<plan.stop.length-1);
            // no better ideas once we've let go
            if (from>=plan.rest) from=-1;
            Body start=from<0 ? null : from==plan.next(at) ? landing : replay(b,camera,from,mouse);
            Ground copy=start==null || !start.ground ? null : new Ground(world,route,here,end,goal);
            if (copy!=null) {
                float yaw=lastYaw;
                join=from;
                float eyes=view;
                pending=CompletableFuture.supplyAsync(() -> new Search(copy,pixel,eyes,false).run(start,yaw,HORIZON,BEAM,BUDGET),worker).exceptionally(e -> null);
            }
        }
        if (at>=plan.keys.length || plan.stop[at] && !b.ground && at<plan.rest) return new Keys(1,0,false,true,false,camera,0);
        return plan.keys[at++];
    }

    private void refuse(Body b) {
        for (double[] g:gaps) if (Math.hypot(g[0]-b.x,g[1]-b.z)<4) {
            skipX=g[0];
            skipZ=g[1];
            return;
        }
    }

    private float lastYaw;
    // vanilla asks the camera whether a brush along a wall was gentle, and freeLook leaves the
    // camera wherever the user is looking. NaN when it follows the feet
    private float view=Float.NaN;
    private static float seen(float view,float yaw) { return Float.isNaN(view) ? yaw : view; }
    private String why="";

    // the edge of a lake is not a cliff. run at it, and leap from wherever that gets us furthest
    private Plan dive(Body b,float camera) {
        Plan best=null;
        double record=FAR;
        for (int hop=-1;hop<9;hop++) {
            List<Keys> keys=new ArrayList<>();
            List<Body> states=new ArrayList<>();
            List<Boolean> stops=new ArrayList<>();
            Body p=b.copy();
            sim.reset(p);
            float yaw=camera;
            double apex=p.y;
            boolean fine=true;
            for (int t=0;t<30 && fine && !p.water;t++) {
                yaw=slew(yaw,Frame.angle(pool.farX-p.x,pool.farZ-p.z,p.vx,p.vz));
                states.add(p.copy());
                stops.add(p.ground && t!=hop && t<hop+(hop<0 ? 30 : 1));
                Keys k=new Keys(1,0,t==hop,true,false,yaw,0);
                keys.add(k);
                double x=p.x,y=p.y,z=p.z;
                sim.step(k,seen(view,yaw));
                apex=Math.max(apex,p.y);
                // from any height, as long as it's the water that catches us and not the beach
                fine=(!p.horizontal || p.minor) && wet(x,y,z,p) && (!p.ground || apex-p.y<=3);
                if (p.ground) apex=p.y;
            }
            if (!fine || !p.water) continue;
            // the rest is a swim, and that's the slow part
            double time=keys.size()+Math.hypot(pool.farX-p.x,pool.farZ-p.z)*5;
            if (time>=record) continue;
            record=time;
            states.add(p.copy());
            stops.add(false);
            best=new Plan(keys,states,stops);
            best.dive=true;
        }
        return best;
    }

    // everything we brush past is dry, or still water next to the line
    private boolean wet(double x,double y,double z,Body b) {
        if (b.lava || b.climbing || b.y<pool.y-2) return false;
        for (int i=(int)Math.floor(Math.min(x,b.x)-.3);i<=(int)Math.floor(Math.max(x,b.x)+.3);i++)
            for (int j=(int)Math.floor(Math.min(z,b.z)-.3);j<=(int)Math.floor(Math.max(z,b.z)+.3);j++)
                for (int h=(int)Math.floor(b.y-1e-5);h<=(int)Math.floor(Math.max(y,b.y)+1.8);h++) {
                    Material m=world.at(i,h,j);
                    if (m==WATER ? world.liquidState(i,h,j)!=0 : m!=AIR && !m.thin() && !floor(m)) return false;
                }
        if (!b.water) return true;
        double dx=pool.farX-pool.x,dz=pool.farZ-pool.z,n=dx*dx+dz*dz;
        double t=n>0 ? Math.max(0,Math.min(1,((b.x-pool.x)*dx+(b.z-pool.z)*dz)/n)) : 0;
        return Math.hypot(pool.x+dx*t-b.x,pool.z+dz*t-b.z)<1.2;
    }

    // three plain strides to buy the first search some time, or a hop if there's a block in the way
    private boolean runIn(Body b,float camera,Guide route,int end,boolean goal) {
        int i=Math.min(route.last(),here+2);
        double tx=route.x(i),tz=route.z(i),best=Math.hypot(tx-b.x,tz-b.z)-.2;
        float want=Frame.angle(tx-b.x-b.vx*2,tz-b.z-b.vz*2,0,1);
        plan=null;
        for (int turn:STARTS) for (int hop=0;hop<2;hop++) {
            // nothing in here knows about stopping, so near the goal it only gets to put one foot in front of the other
            if (goal && (hop==1 || turn!=0) && Math.hypot(route.x(end)-b.x,route.z(end)-b.z)<7) continue;
            Plan p=start(b,camera,want+turn,hop==1);
            if (p==null) continue;
            Body e=p.before[p.before.length-1];
            // a hop lasts four times as long so it has to earn it
            double far=Math.hypot(tx-e.x-e.vx*3,tz-e.z-e.vz*3)+(hop==1 ? 1.5 : 0)+Math.abs(turn)*.004;
            if (far<best) {
                best=far;
                plan=p;
            }
        }
        at=0;
        // wedged in some corner. a tiny search costs a few ms once, standing there costs forever
        if (plan==null) quick(b,camera,route,end,goal);
        if (plan==null) wait=2;
        return plan!=null;
    }

    // somebody hit us off the arc. any direction with a floor at the end of it is a good direction
    private Body save(Body b,float camera,MotionGuard guard,Supplier<Flight.Aim> mouse) {
        String first=why;
        for (int turn:new int[]{0,30,-30,60,-60,90,-90,135,-135,180}) {
            drop();
            List<Keys> keys=new ArrayList<>();
            List<Body> states=new ArrayList<>();
            List<Boolean> stops=new ArrayList<>();
            Body p=b.copy();
            sim.reset(p);
            for (int t=0;t<24 && !p.ground;t++) {
                states.add(p.copy());
                stops.add(false);
                Keys k=new Keys(1,0,false,true,false,camera+turn,0);
                keys.add(k);
                sim.step(k,seen(view,camera+turn));
            }
            if (!p.ground || keys.isEmpty()) continue;
            states.add(p.copy());
            stops.add(true);
            plan=new Plan(keys,states,stops);
            plan.rescue=true;
            at=0;
            afloat=true;
            Body landing=check(b,camera,guard,mouse);
            if (landing!=null) return landing;
        }
        why=first;
        return null;
    }

    private void quick(Body b,float camera,Guide route,int end,boolean goal) {
        drop();
        at=0;
        plan=new Search(new Ground(world,route,here,end,goal),pixel,view,true).run(b,camera,12,4,15_000_000L);
    }


    private Plan start(Body b,float camera,float want,boolean hop) {
        List<Keys> keys=new ArrayList<>();
        List<Body> states=new ArrayList<>();
        List<Boolean> stops=new ArrayList<>();
        Body p=b.copy();
        sim.reset(p);
        float yaw=camera;
        for (int t=0;t<(hop ? 20 : LEAD_IN);t++) {
            yaw=slew(yaw,want);
            states.add(p.copy());
            stops.add(p.ground);
            Keys k=new Keys(1,0,hop && t==0,true,false,yaw,0);
            keys.add(k);
            sim.step(k,seen(view,yaw));
            if (p.horizontal && !p.minor && !hop || !hop && !p.ground) return null;
            if (hop && p.ground) break;
        }
        if (!p.ground) return null;
        states.add(p.copy());
        stops.add(true);
        return new Plan(keys,states,stops);
    }

    private float slew(float from,float to) { return slew(from,to,pixel); }

    private static float slew(float from,float to,float pixel) {
        double d=Math.max(-SLEW,Math.min(SLEW,Math.IEEEremainder(to-from,360)));
        return from+(float)(Math.rint(d/pixel)*pixel);
    }

    private Body replay(Body actual,float camera,int until,Supplier<Flight.Aim> mouse) {
        Body b=actual.copy();
        sim.reset(b);
        Flight.Aim aim=mouse.get();
        lastYaw=camera;
        for (int i=at;i<until;i++) {
            Keys k=plan.keys[i];
            lastYaw=aim.turn(k);
            if (!k.sprint()) b.sprint=false;
            sim.step(new Keys(k.forward(),0,k.jump(),k.sprint(),false,lastYaw,0),seen(view,lastYaw));
        }
        return b;
    }

    /**
     * Same question the guard asks. From the real position, with the real mouse, does
     * this stride or hop still land somewhere sane, and could we let go of everything there?
     */
    private Body check(Body actual,float camera,MotionGuard guard,Supplier<Flight.Aim> mouse) {
        Body b=actual.copy();
        sim.reset(b);
        Flight.Aim aim=mouse.get();
        boolean late=plan.stop[at] && !b.ground,mid=flying(),next=false;
        int end=plan.dive ? plan.keys.length : late ? at : plan.next(at);
        double floor=plan.before[at].y,apex=b.y+Math.max(0,b.fallDistance);
        for (int i=at-(late ? 1 : 0);i>=0;i--) if (plan.stop[i]) { floor=plan.before[i].y; break; }
        Body landing=null;
        lastYaw=camera;
        for (int t=at;t<end+SLIDE;t++) {
            double x=b.x,y=b.y,z=b.z;
            Keys k=Keys.NONE;
            if (t<end) {
                k=plan.keys[t];
                lastYaw=aim.turn(k);
                if (!k.sprint()) b.sprint=false;
                k=new Keys(k.forward(),0,k.jump(),k.sprint(),false,lastYaw,0);
            } else if (landing==null && t<plan.rest) k=new Keys(1,0,false,true,false,lastYaw=aim.turn(new Keys(1,0,false,true,false,lastYaw,0)),0);
            else b.sprint=false;
            sim.step(k,seen(view,lastYaw));
            if (t==at) next=!b.ground;
            if (plan.dive) {
                why=b.horizontal && !b.minor ? "hit" : !wet(x,y,z,b) ? "splash" : b.ground && apex-b.y>3 ? "beach" : "";
                if (!why.isEmpty()) return null;
                if (b.ground) apex=b.y;
                if (!b.water) continue;
                afloat=next;
                return b.copy();
            }
            apex=Math.max(apex,b.y);
            // we'd only end up in there if we stopped. there are worse places
            if (landing!=null && !wading && !b.ground && !b.lava && b.safeFall(apex-b.y,t-at+1)
                    && world.at((int)Math.floor(b.x),(int)Math.floor(b.y),(int)Math.floor(b.z))==WATER) {
                afloat=next;
                return landing;
            }
            // a bump in the air is just ugly. one from standing means there's still time to do better
            why=b.water || b.lava || b.climbing ? "wet" : !mid && t<end && b.horizontal && !b.minor && !plan.scrapes(t) ? "hit"
                    : !b.safeFall(apex-b.y,t-at+1) ? "fall" : !guard.clear(x,y,z,b,Math.min(floor,b.y),false,true) ? "guard"
                    : !plan.rescue && !shallow(b,floor) && !crossing(b) ? "deep" : "";
            if (!why.isEmpty()) { why+=landing!=null ? " stopping" : mid ? " midair" : ""; return null; }
            if (b.ground) floor=apex=b.y;
            if (landing==null && t>=end-1) {
                if (b.ground) landing=b.copy();
                else if (t>end+8) { why="short"; return null; }
            }
            if (landing!=null && t>=end && b.ground && b.vx*b.vx+b.vz*b.vz<9e-6) {
                afloat=next;
                return landing;
            }
        }
        why="slides";
        return null;
    }

    // a hop may cross a dip but never a ravine, that's what allowParkour is for. measured from the feet as well, or a steep
    // staircase counts as one from its own top step
    private boolean shallow(Body b,double floor) {
        int x=(int)Math.floor(b.x),z=(int)Math.floor(b.z);
        for (int y=(int)Math.floor(Math.max(b.y,floor)+.01);y>=Math.min(floor-4,b.y-3);y--) {
            Material m=world.at(x,y,z);
            // nobody ever broke a leg on a lake
            if (m!=AIR && m!=CARPET && m!=SNOW_1) return m==WATER && !wading || m!=UNKNOWN && !m.liquid();
        }
        return false;
    }

    /** What the other thread gets to look at. Anything odd is UNKNOWN and we stay off it. */
    static final class Ground implements MotionWorld {
        final int x0,y0,z0,width,height,depth,first,count;
        final byte[] cells;
        // somebody else runs from the last node on
        final boolean handover,finish,wading;
        // boxes of whatever isn't a cube, seen from its own corner
        final double[][] shapes;
        private final BoxList scratch=new BoxList();
        final double[] rx,ry,rz;
        final double[][] gaps;
        private static final byte UNREAD=-1;
        private static final Material[] TYPES=Material.values();

        Ground(MotionWorld live,Guide route,int here,int end,boolean finish) {
            this.finish=finish;
            handover=end<here+REACH;
            wading=wades(route,here);
            first=Math.max(0,here-2);
            count=end-first+1;
            rx=new double[count]; ry=new double[count]; rz=new double[count];
            int ax=Integer.MAX_VALUE,ay=ax,az=ax,bx=Integer.MIN_VALUE,by=bx,bz=bx;
            for (int i=0;i<count;i++) {
                rx[i]=route.x(first+i); ry[i]=route.y(first+i); rz[i]=route.z(first+i);
                int x=(int)Math.floor(rx[i]),y=(int)Math.floor(ry[i]),z=(int)Math.floor(rz[i]);
                ax=Math.min(ax,x); ay=Math.min(ay,y); az=Math.min(az,z);
                bx=Math.max(bx,x); by=Math.max(by,y); bz=Math.max(bz,z);
            }
            gaps=gaps(route,first,end);
            x0=ax-PAD; y0=ay-5; z0=az-PAD;
            width=bx-ax+2*PAD+1; height=by-ay+11; depth=bz-az+2*PAD+1;
            cells=new byte[width*height*depth];
            shapes=new double[cells.length][];
            Arrays.fill(cells,UNREAD);
            boolean[] seen=new boolean[width*depth];
            for (int ring=0;ring<=PAD;ring++) for (int i=0;i<count;i++) {
                int x=(int)Math.floor(rx[i]),y=(int)Math.floor(ry[i]),z=(int)Math.floor(rz[i]);
                for (int dx=-ring;dx<=ring;dx++) for (int dz=-ring;dz<=ring;dz++) {
                    if (Math.max(Math.abs(dx),Math.abs(dz))!=ring) continue;
                    int column=(x+dx-x0)*depth+z+dz-z0;
                    // on a staircase the nearest node might be three down, and its idea of headroom is our ankles
                    if (seen[column] && ring>3) continue;
                    seen[column]=true;
                    for (int h=y-4;h<=y+5;h++) {
                        if (cells[column*height+h-y0]!=UNREAD) continue;
                        Material m=live.at(x+dx,h,z+dz);
                        if (m==SNOW_1) m=AIR;
                        // still water is a fine thing to run beside
                        if (m==WATER ? live.liquidState(x+dx,h,z+dz)!=0 : m!=AIR && !m.thin() && !floor(m)) m=UNKNOWN;
                        cells[column*height+h-y0]=(byte)m.ordinal();
                        if (m!=AIR && m!=STONE && m!=UNKNOWN && m!=WATER) shapes[column*height+h-y0]=copy(live,x+dx,h,z+dz);
                    }
                }
            }
        }

        @Override public Material at(int x,int y,int z) {
            x-=x0; y-=y0; z-=z0;
            if ((x|y|z)<0 || x>=width || y>=height || z>=depth) return UNKNOWN;
            byte m=cells[(x*depth+z)*height+y];
            return m==UNREAD ? UNKNOWN : TYPES[m];
        }
        @Override public boolean hasEffects() { return false; }
        @Override public void boxes(int x,int y,int z,BoxList out) {
            Material m=at(x,y,z);
            if (m==STONE) out.add(x,y,z,x+1,y+1,z+1);
            else if (m!=AIR && m!=UNKNOWN && m!=WATER) {
                double[] s=shapes[((x-x0)*depth+z-z0)*height+y-y0];
                for (int i=0;i<s.length;i+=6) out.add(x+s[i],y+s[i+1],z+s[i+2],x+s[i+3],y+s[i+4],z+s[i+5]);
            }
        }

        private double[] copy(MotionWorld live,int x,int y,int z) {
            scratch.clear();
            live.boxes(x,y,z,scratch);
            double[] s=new double[scratch.size()*6];
            for (int i=0;i<s.length;i++) s[i]=scratch.get(i/6,i%6)-(i%3==0 ? x : i%3==1 ? y : z);
            return s;
        }

        private double top(int x,int y,int z) {
            Material m=at(x,y,z);
            if (m==STONE) return y+1;
            double top=Double.NEGATIVE_INFINITY;
            if (m==AIR || m==UNKNOWN || m==WATER) return top;
            double[] s=shapes[((x-x0)*depth+z-z0)*height+y-y0];
            for (int i=4;i<s.length;i+=6) top=Math.max(top,y+s[i]);
            return top;
        }

        /** Nothing between these heights, anywhere in the column. */
        boolean open(int x,int z,double from,double to) {
            // fences are taller than their own cell, hence one lower
            for (int y=(int)Math.floor(from+1e-6)-1;y<to-1e-6;y++) {
                Material m=at(x,y,z);
                if ((m==UNKNOWN || m==WATER) && y+1>from+1e-6) return false;
                if (m==STONE ? y+1>from+1e-6 : m!=AIR && top(x,y,z)>from+1e-6) return false;
            }
            return true;
        }

        /** The place to stand in this column that's closest to a neighbor's, or NaN. */
        double stand(int x,int z,double near) {
            double best=Double.NaN;
            for (int y=(int)Math.floor(near)+3;y>=near-3;y--) {
                Material m=at(x,y,z);
                if (!floor(m)) continue;
                double top=top(x,y,z);
                // whoever stands here has to make it up to the neighbor
                if (top<near-RISE || top>near+3 || Math.abs(top-near)>=Math.abs(best-near) || !open(x,z,top,top+1.8)) continue;
                best=top;
            }
            return best;
        }
    }

    private static final class Node {
        Body b;
        Node parent;
        float yaw,want;
        boolean done;
        int ticks,coast,pace;
        double cost,floor,score;
    }

    static final class Search {
        private final Ground world;
        private final MotionSim sim;
        private final int w,d;
        private final float pixel,view;
        // nose against a block already, so the hop out of there starts by scraping up it
        private final boolean wedged;
        private final double[] level;
        private final double[] left;
        // nothing to stand on, but a way through
        private final boolean[] hole;
        private final List<double[]> bends=new ArrayList<>();
        private static final double NOWHERE=-1e6;

        Search(Ground world,float pixel,float view,boolean wedged) {
            this.view=view;
            this.wedged=wedged;
            this.world=world;
            this.pixel=pixel;
            sim=new MotionSim(world);
            w=world.width; d=world.depth;
            level=new double[w*d];
            left=new double[w*d];
            hole=new boolean[w*d];
            field();
            holes();
            bends();
        }

        // Straight line distance to the end of the window, around whatever is in the way.
        // The route's own columns go first so a cave can't pick the gallery upstairs.
        private void field() {
            Arrays.fill(level,NOWHERE);
            Arrays.fill(left,FAR);
            for (int i=0;i<world.count;i++) {
                level[((int)Math.floor(world.rx[i])-world.x0)*d+(int)Math.floor(world.rz[i])-world.z0]=world.ry[i];
            }
            int n=world.count-1;
            int[] on=new int[world.count];
            for (int i=0;i<=n;i++) on[i]=cell(world.rx[i],world.rz[i]);
            int goal=((int)Math.floor(world.rx[n])-world.x0)*d+(int)Math.floor(world.rz[n])-world.z0;
            left[goal]=0;
            PriorityQueue<double[]> open=new PriorityQueue<>(Comparator.comparingDouble(a -> a[0]));
            open.add(new double[]{0,goal});
            while (!open.isEmpty()) {
                double[] top=open.poll();
                int c=(int)top[1],x=c/d,z=c%d;
                if (top[0]>left[c]) continue;
                for (double[] g:world.gaps) if (cell(g[2],g[3])==c) {
                    int t=cell(g[0],g[1]);
                    double far=top[0]+Math.hypot(g[2]-g[0],g[3]-g[1]);
                    if (far<left[t]-1e-6) {
                        left[t]=far;
                        open.add(new double[]{far,t});
                    }
                }
                // the route squeezes between two corners sometimes. sideways there's nothing there
                for (int i=1;i<world.count;i++) if (on[i]==c) {
                    double far=top[0]+Math.hypot(world.rx[i]-world.rx[i-1],world.rz[i]-world.rz[i-1]),up=world.ry[i]-world.ry[i-1];
                    int t=on[i-1];
                    if (far-top[0]<1.5 && up<=RISE && up>=-3 && far<left[t]-1e-6) {
                        left[t]=far;
                        open.add(new double[]{far,t});
                    }
                }
                for (int side=0;side<4;side++) {
                    int tx=x+(side==0 ? 1 : side==1 ? -1 : 0),tz=z+(side==2 ? 1 : side==3 ? -1 : 0);
                    if (tx<1 || tz<1 || tx>=w-1 || tz>=d-1) continue;
                    int t=tx*d+tz;
                    if (level[t]==NOWHERE) {
                        double y=world.stand(tx+world.x0,tz+world.z0,level[c]);
                        if (Double.isNaN(y)) continue;
                        level[t]=y;
                    }
                    double a=Math.min(via(t,t+d),via(t,t-d)),b=Math.min(via(t,t+1),via(t,t-1));
                    if (a>b) { double swap=a; a=b; b=swap; }
                    double slow=1;
                    // cut whatever you like, but be back on the line when it ends. the next one can only read the line
                    if (world.handover) slow+=Math.min(3,Math.max(0,offLine(tx,tz)-Math.max(.5,top[0]/3-1.5)));
                    double far=b-a>=slow ? a+slow : (a+b+Math.sqrt(2*slow*slow-(a-b)*(a-b)))/2;
                    if (far<left[t]-1e-6) {
                        left[t]=far;
                        open.add(new double[]{far,t});
                    }
                }
            }
        }

        private int cell(double x,double z) { return ((int)Math.floor(x)-world.x0)*d+(int)Math.floor(z)-world.z0; }

        private boolean inside(double x,double z) {
            int cx=(int)Math.floor(x)-world.x0,cz=(int)Math.floor(z)-world.z0;
            return cx>=0 && cz>=0 && cx<w && cz<d;
        }

        // the air in a gap slopes toward the far side, or nobody would dare to look at it
        private void holes() {
            for (double[] g:world.gaps) {
                int to=cell(g[2],g[3]);
                if (left[to]>=FAR) continue;
                for (int x=1;x<w-1;x++) for (int z=1;z<d-1;z++) {
                    int c=x*d+z;
                    double px=x+world.x0+.5,pz=z+world.z0+.5;
                    if (left[c]<FAR || off(g,px,pz)>=WIDE) continue;
                    left[c]=left[to]+Math.hypot(px-g[2],pz-g[3]);
                    level[c]=g[4];
                    hole[c]=true;
                }
            }
        }

        private double offLine(int cx,int cz) {
            double x=cx+world.x0+.5,z=cz+world.z0+.5,best=FAR;
            for (int i=0;i<world.count;i++) best=Math.min(best,(world.rx[i]-x)*(world.rx[i]-x)+(world.rz[i]-z)*(world.rz[i]-z));
            return Math.sqrt(best);
        }

        private double via(int from,int to) {
            if (left[to]>=FAR) return FAR;
            double up=level[to]-level[from];
            if (up>RISE || up<-3) return FAR;
            // jumping up needs air over the old head, dropping down needs it over the new one
            int low=up>0 ? from : to;
            if (up!=0 && !world.open(low/d+world.x0,low%d+world.z0,Math.min(level[from],level[to])+1.8,Math.max(level[from],level[to])+1.8)) return FAR;
            // feet walk up half a block by themselves
            return left[to]+(up>.6 ? .35 : up<-.6 ? .1 : 0);
        }

        // the purple ones. same cells and same reach as Corner, the inside of a turn is something to run around
        private void bends() {
            for (int i=1;i<world.count;i++) {
                double y=world.ry[i-1],dx=world.rx[i]-world.rx[i-1],dz=world.rz[i]-world.rz[i-1],vx=dx,vz=dz;
                if (world.ry[i]!=y) continue;
                if (i+1<world.count) {
                    if (world.ry[i+1]>y) continue;
                    vx=world.rx[i+1]-world.rx[i];
                    vz=world.rz[i+1]-world.rz[i];
                }
                if (Math.abs(dx)==1 && Math.abs(dz)==1) {
                    bend(world.rx[i],y,world.rz[i-1],vx,vz);
                    bend(world.rx[i-1],y,world.rz[i],vx,vz);
                } else if (Math.abs(vx)+Math.abs(vz)==1 && dx*vx+dz*vz==0) {
                    bend(world.rx[i-1]+vx,y,world.rz[i-1]+vz,vx,vz);
                }
            }
        }

        private void bend(double px,double py,double pz,double vx,double vz) {
            int x=(int)Math.floor(px),y=(int)py,z=(int)Math.floor(pz);
            if (world.at(x,y,z)==STONE || world.at(x,y+1,z)==STONE) bends.add(new double[]{px,py,pz,vx,vz});
        }

        private boolean beside(Body b) {
            for (double[] p:bends) {
                double dx=b.x-p[0],dz=b.z-p[2];
                if (Math.max(Math.abs(dx),Math.abs(dz))<1.25 && Math.max(dx*p[3],dz*p[4])<.8 && Math.abs(b.y-p[1])<2) return true;
            }
            return false;
        }

        private double left(double x,double z,double floor) {
            int ix=(int)Math.floor(x-.5)-world.x0,iz=(int)Math.floor(z-.5)-world.z0;
            if (ix<0 || iz<0 || ix+1>=w || iz+1>=d) return FAR;
            double u=x-.5-world.x0-ix,v=z-.5-world.z0-iz,sum=0,weight=0;
            for (int i=0;i<2;i++) for (int j=0;j<2;j++) {
                int c=(ix+i)*d+iz+j;
                double f=(i==0 ? 1-u : u)*(j==0 ? 1-v : v);
                // the top of a wall is close to the goal and also not somewhere we can go
                // same for the way across a gap, once we're standing at the bottom of it
                if (left[c]<FAR && level[c]<=floor+(hole[c] ? .3 : 1.3)) { sum+=f*left[c]; weight+=f; }
            }
            return weight<1e-6 ? FAR : sum/weight;
        }

        // roll downhill for a few blocks and look back. one cell of slope wobbles too much to steer by
        private float bearing(Body b,double floor) {
            double x=b.x,z=b.z;
            for (int i=0;i<8;i++) {
                double e=.6,dx=left(x-e,z,floor)-left(x+e,z,floor),dz=left(x,z-e,floor)-left(x,z+e,floor),n=Math.hypot(dx,dz);
                if (n<1e-9 || n>50) break;
                x+=dx/n*.6;
                z+=dz/n*.6;
            }
            return Frame.angle(x-b.x,z-b.z,b.vx,b.vz);
        }

        private float around(Body b,float otherwise) {
            int c=((int)Math.floor(b.x)-world.x0)*d+(int)Math.floor(b.z)-world.z0,at=c;
            if (left[c]>=FAR) return otherwise;
            for (int i=0;i<2;i++) {
                int next=at;
                for (int t:new int[]{at+d,at-d,at+1,at-1}) if (t>=0 && t<left.length && left[t]<left[next] && via(at,t)<FAR) next=t;
                at=next;
            }
            if (at==c) return otherwise;
            return Frame.angle(at/d+world.x0+.5-b.x,at%d+world.z0+.5-b.z,b.vx,b.vz);
        }

        Plan run(Body start,float yaw,int horizon,int beam,long budget) {
            // shoved so far off the route that our own feet aren't on the map. the usual controller walks us back
            if (!inside(start.x,start.z)) return null;
            long deadline=System.nanoTime()+budget;
            List<List<Node>> line=new ArrayList<>();
            for (int i=0;i<=horizon+TAIL;i++) line.add(new ArrayList<>());
            Node root=new Node();
            root.b=start.copy();
            root.yaw=root.want=yaw;
            root.floor=start.y;
            line.get(0).add(root);
            Node best=null;
            double record=Double.POSITIVE_INFINITY;
            for (int t=0;t<line.size();t++) {
                List<Node> here=line.get(t);
                if (here.isEmpty()) continue;
                if (System.nanoTime()>deadline) return null;
                here.sort(Comparator.comparingDouble(n -> n.score));
                if (t>=horizon) {
                    double s=here.get(0).score+t*.33;
                    if (s<record) {
                        record=s;
                        best=here.get(0);
                    }
                    continue;
                }
                for (int i=0;i<Math.min(beam,here.size());i++) {
                    Node n=here.get(i);
                    // the end of our ground. past it is nothing we know, so arriving is as good as a full horizon
                    if (n.done) {
                        if (n.score+t*.33<record) {
                            record=n.score+t*.33;
                            best=n;
                        }
                        continue;
                    }
                    float aim=bearing(n.b,n.floor);
                    // nobody sprints onto a one block target from everywhere. this close, easing off is allowed.
                    // same on a ledge where every stride at full speed ends in the ravine
                    boolean close=wedged || world.finish && left(n.b.x,n.b.z,n.b.y)<4;
                    for (int turn:TURNS) {
                        grow(line,n,aim+turn,HOP);
                        grow(line,n,aim+turn,RUN);
                        if (close) grow(line,n,aim+turn,WALK);
                    }
                    if (close) grow(line,n,n.yaw,COAST);
                    // the smooth slope looks straight through a ledge we can't get up. ask the cells as well
                    float round=around(n.b,aim);
                    if (Math.abs(Math.IEEEremainder(round-aim,360))>35) {
                        grow(line,n,round,HOP);
                        grow(line,n,round,RUN);
                    }
                }
            }
            // running into a wall is also a plan. not one of ours
            return best==null || !best.done && left(best.b.x,best.b.z,best.b.y)>left(start.x,start.z,start.y)-.7 ? null : unroll(best);
        }

        private void grow(List<List<Node>> line,Node from,float want,int pace) {
            boolean jump=pace==HOP;
            Body b=from.b.copy();
            sim.reset(b);
            double floor=from.floor,apex=b.y,cost=from.cost,bend=Math.IEEEremainder(want-from.want,360);
            float yaw=from.yaw;
            int t=0;
            boolean near=false;
            // the last stride before a leap is worth getting right
            int stride=2;
            for (double[] g:world.gaps) if (Math.hypot(g[0]-b.x,g[1]-b.z)<1.6) stride=1;
            do {
                yaw=slew(yaw,want,pixel);
                double x=b.x,z=b.z;
                Keys k=keys(pace,t,yaw);
                if (!k.sprint()) b.sprint=false;
                sim.step(k,seen(view,yaw));
                t++;
                apex=Math.max(apex,b.y);
                if (!b.safeFall(apex-b.y,t) || !known(x,z,b,floor,apex)) return;
                if (b.horizontal) cost+=b.minor ? .1 : wedged ? .2 : .5;
                if (jump) near|=beside(b);
                if (world.finish && onGoal(b)) {
                    settle(line,from,b,want,yaw,pace,t,cost+bend*bend*.00006);
                    return;
                }
                // a short stride can run off a ledge. then it's a fall and lasts until it doesn't
            } while (jump || !b.ground ? !b.ground && t<24 : t<stride);
            if (!b.ground || from.ticks+t>=line.size()) return;
            // toes over the edge is a run-up. heels over the edge is not a landing
            int under=cell(b.x,b.z);
            if (hole[under] && (jump || b.y<from.floor-.1) || !steady(b,yaw)) return;
            Node n=new Node();
            n.b=b; n.parent=from; n.pace=pace; n.want=want; n.yaw=yaw; n.floor=b.y;
            n.ticks=from.ticks+t;
            n.cost=cost+(near ? 3 : 0)+bend*bend*.00006;
            double here=left(b.x,b.z,b.y);
            if (here>=FAR) return;
            // squeezed into a corner the route doesn't come through. the next block over looks close from here, and isn't
            int cell=((int)Math.floor(b.x)-world.x0)*d+(int)Math.floor(b.z)-world.z0;
            if (left[cell]>=FAR) n.cost+=2;
            n.done=here<1.2 && !world.finish;
            n.score=Math.min(left(b.x+b.vx*3,b.z+b.vz*3,b.y),here+.5)+n.cost;
            line.get(n.ticks).add(n);
        }

        // whoever checks this wants to be able to chicken out on every landing. so don't pick one where we can't
        private boolean steady(Body at,float yaw) {
            double x=at.x+at.vx/.454,z=at.z+at.vz/.454;
            int c=cell(x,z);
            if (!inside(x,z) || !hole[c] && level[c]!=NOWHERE) return true;
            Body b=at.copy();
            // and a bit, because the mouse rounds
            b.vx*=1.2;
            b.vz*=1.2;
            sim.reset(b);
            for (int t=0;t<12;t++) {
                b.sprint=false;
                sim.step(new Keys(0,0,false,false,false,yaw,0),seen(view,yaw));
                if (!b.ground) return false;
            }
            return inside(b.x,b.z) && level[cell(b.x,b.z)]!=NOWHERE;
        }

        // what the goal calls arriving. halfway through the air counts, it only looks at the block
        private boolean onGoal(Body b) {
            int n=world.count-1;
            double y=b.y-world.ry[n];
            return Math.abs(b.x-world.rx[n])<.5 && Math.abs(b.z-world.rz[n])<.5 && y>-.13 && y<.87;
        }

        // everybody lets go in there, so roll out and see if we're still on it
        private void settle(List<List<Node>> line,Node from,Body b,float want,float yaw,int pace,int t,double cost) {
            int coast=0;
            double apex=b.y;
            while (!b.ground || b.vx*b.vx+b.vz*b.vz>=9e-6) {
                if (++coast>SLIDE) return;
                b.sprint=false;
                double x=b.x,z=b.z;
                sim.step(new Keys(0,0,false,false,false,yaw,0),seen(view,yaw));
                if (!known(x,z,b,from.floor,apex)) return;
            }
            int g=world.count-1;
            double off=Math.max(Math.abs(b.x-world.rx[g]),Math.abs(b.z-world.rz[g]));
            // half a pixel from the edge is an arrival on paper
            if (off>.45 || Math.abs(b.y-world.ry[g])>.1 || from.ticks+t>=line.size()) return;
            Node n=new Node();
            n.b=b; n.parent=from; n.pace=pace; n.want=want; n.yaw=yaw; n.floor=b.y;
            n.ticks=from.ticks+t;
            n.coast=coast;
            n.done=true;
            n.cost=n.score=cost+Math.max(0,off-.25)*2;
            line.get(n.ticks).add(n);
        }

        private boolean known(double x,double z,Body b,double floor,double apex) {
            int x0=(int)Math.floor(Math.min(x,b.x)-.3),x1=(int)Math.floor(Math.max(x,b.x)+.3);
            int z0=(int)Math.floor(Math.min(z,b.z)-.3),z1=(int)Math.floor(Math.max(z,b.z)+.3);
            int y0=(int)Math.floor(b.y-1e-5),y1=(int)Math.floor(b.y+1.8);
            for (int i=x0;i<=x1;i++) for (int j=z0;j<=z1;j++) for (int k=y0;k<=y1;k++) {
                Material m=world.at(i,k,j);
                // and nobody lands on the carrots
                if (m==UNKNOWN || m==WATER && b.y<k+1-1e-5 || m==FARMLAND && k==y0 && apex-b.y>.4) return false;
            }
            int cx=(int)Math.floor(b.x)-world.x0,cz=(int)Math.floor(b.z)-world.z0;
            if (cx<0 || cz<0 || cx>=w || cz>=d) return false;
            return level[cx*d+cz]==NOWHERE ? shore((int)Math.floor(b.x),(int)Math.floor(b.z),floor) : level[cx*d+cz]>=floor-3;
        }

        // cutting the corner over some water, a block down at most. we're not landing there, that's checked when we land
        private boolean shore(int x,int z,double floor) {
            int y=(int)Math.floor(floor-1e-5);
            return !world.wading && (world.at(x,y,z)==WATER || world.at(x,y,z)==AIR && world.at(x,y-1,z)==WATER);
        }

        private static final int RUN=0,HOP=1,WALK=2,COAST=3;
        private static Keys keys(int pace,int t,float yaw) {
            return new Keys(pace==COAST ? 0 : 1,0,pace==HOP && t==0,pace<WALK,false,yaw,0);
        }

        private Plan unroll(Node last) {
            List<Node> chain=new ArrayList<>();
            for (Node n=last;n.parent!=null;n=n.parent) chain.add(n);
            Collections.reverse(chain);
            List<Keys> keys=new ArrayList<>();
            List<Body> states=new ArrayList<>();
            List<Boolean> stops=new ArrayList<>();
            for (Node n:chain) {
                Body b=n.parent.b.copy();
                sim.reset(b);
                float yaw=n.parent.yaw;
                for (int t=0;t<n.ticks-n.parent.ticks;t++) {
                    yaw=slew(yaw,n.want,pixel);
                    states.add(b.copy());
                    stops.add(t==0);
                    Keys k=keys(n.pace,t,yaw);
                    keys.add(k);
                    if (!k.sprint()) b.sprint=false;
                    sim.step(k,seen(view,yaw));
                }
                if (n.coast==0) continue;
                int rest=keys.size();
                for (int t=0;t<n.coast;t++) {
                    states.add(b.copy());
                    stops.add(b.ground);
                    Keys k=new Keys(0,0,false,false,false,yaw,0);
                    keys.add(k);
                    b.sprint=false;
                    sim.step(k,seen(view,yaw));
                }
                states.add(last.b);
                stops.add(true);
                Plan p=new Plan(keys,states,stops);
                p.rest=rest;
                return p;
            }
            states.add(last.b);
            stops.add(true);
            return new Plan(keys,states,stops);
        }
    }
}
