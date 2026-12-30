/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.Arrays;
import java.util.function.Supplier;
import static baritone.pathing.neural.Material.*;

/**
 * Neural jump policy. An action chooses when to launch, which impulse to
 * use, and a steering target in flight. A candidate must pass the same
 * collision and landing tests on measured state before it may own the keys.
 * The training lab evaluates all actions. The client tries the network's
 * choices in order, and keeps the verified sequence through the landing.
 */
public final class Flight {
    public static final int SCHEMA=42, INPUTS=64, ACTIONS=8*4*8, HORIZON=32;
    // A complete momentum plan can include backing up, a setup hop and
    // the jump across the gap. Single-arc evaluation keeps its old limit.
    static final int PLAN_TICKS=48;
    static final int YAW_MARGIN=2;
    // Action 8 jumps without a sprint impulse and keeps forward held.
    private static final int HELD_JUMP=8, MAX_SPRINT_DELAY=4;
    private static final double INF=Double.POSITIVE_INFINITY;
    private final MotionWorld world;
    private final MotionSim sim;
    private final MotionGuard guard;
    private final float[] observation=new float[INPUTS];
    private final float[] ranks=new float[ACTIONS];
    private final Plan tread=new Plan();
    // Only set during the synchronous target callback, including its mouse check.
    private int treadDelay=-1;

    public Flight(MotionWorld world) {
        this(world,null);
    }

    public Flight(MotionWorld world, Guide original) {
        this.world=world;
        sim=new MotionSim(world);
        guard=new MotionGuard(world,true,original);
    }

    // A landing is distinct from the guide cursor. That cursor can move
    // past the lip while we're still approaching it, or while airborne.
    public boolean targets(Body b, Guide route, boolean parkour, java.util.function.Predicate<Target> accept) {
        if (!b.ground || b.vy>0 || b.height<1.8f
                || b.step>=1 || b.levitation>0) return false;
        Material footing=floorAt(world,b.x,b.y,b.z);
        if (footing==SLIME || footing==HONEY) return false;
        for (int i=route.index()+1;i<=Math.min(route.last(),route.index()+6);i++) {
            double x=route.x(i),y=route.y(i),z=route.z(i);
            double d=Math.hypot(x-b.x,z-b.z);
            double span=Math.hypot(x-route.x(i-1),z-route.z(i-1));
            if (d>5 && (span<3.5 || d>6.2 || route.shallow(i))) break;
            Material surface=floorAt(world,x,y,z);
            if (route.shallow(i) && span<=1.5) {
                if (i!=route.index()+1 || Math.abs(b.y-y)>0.1 || surface!=STONE) return false;
                int n=i+1;
                if (n<=route.last() && route.y(n)==y && Math.hypot(route.x(n)-x,route.z(n)-z)<=1.5
                        && Math.hypot(route.x(n)-b.x,route.z(n)-b.z)<3.6
                        && floorAt(world,route.x(n),y,route.z(n))==STONE
                        && accept.test(Target.of(route,n,false,world))) return true;
                // Bias touchdown toward the outside half of the same block.
                // Aiming for the center can clip the inside face on takeoff.
                if (n<=route.last()) {
                    double sx=route.x(i-1),sz=route.z(i-1);
                    boolean across=floorAt(world,x,y-1,sz)==STONE && world.at((int)Math.floor(x),(int)y-1,(int)Math.floor(sz))==AIR;
                    double tx=across ? x+0.2*(x-sx) : x;
                    double tz=across ? z : z+0.2*(z-sz);
                    if (accept.test(new Target(tx,y,tz,route.x(n),route.y(n),route.z(n),false,STONE))) return true;
                }
                return accept.test(Target.of(route,i,false,world));
            }
            boolean post=surface.thin() || floorAt(world,route.x(i-1),route.y(i-1),route.z(i-1)).thin();
            if (span>1.5 || post && (surface!=footing || Math.abs(y-b.y)>0.1)) {
                // On ice the last safe braking or launch point can be
                // several strides before the lip. Only extend the approach
                // along the same flat runway to a real parkour edge.
                double approach=1.1;
                if (!route.shallow(i) && footing.friction()>0.8) {
                    if (levelApproach(route,i)) approach=2.25;
                }
                if (!route.shallow(i) && !parkour || !b.canSprint() || surface==Material.SLIME
                        || surface==Material.HONEY || Math.abs(b.y-route.y(i-1))>0.1
                        || Math.hypot(b.x-route.x(i-1),b.z-route.z(i-1))>approach) return false;
                Target lip=Target.of(route,i,!route.shallow(i),world);
                if (span>1.5 && footing==STONE && runningGap(b,route,i,lip,accept)) return true;
                return accept.test(lip);
            }
            if (y<b.y-0.51) return downhill(b,route,i,accept);
            if (y<=b.y+b.step+0.001 || surface==Material.STAIRS) continue;
            // A full block above a village path is 1 + 1/16 higher.
            if (y>b.y+1.063 || surface!=Material.STONE) return false;
            // Under a low ceiling, include the previous walking stride
            // so the network can time takeoff before it meets the face.
            double reach=b.canSprint() ? 3.2 : covered(b,x,z) ? 2.35 : 2.05;
            if (d>reach) return false;
            // A safe touchdown and coast can span two neighboring cells.
            // Trying to stop inside one square makes the actor release W
            // near the apex even on an open, straight uphill sprint.
            // A fast landing slides past two cells, so then offer the rest of
            // a long tread, or the check calls it an overshoot and we coast.
            // Two go first. The model waits longer when it sees more room.
            int runway=0;
            while (runway<4 && i+runway<route.last()) {
                int n=i+runway+1;
                if (route.y(n)!=y || route.shallow(n) || route.x(n)-route.x(n-1)!=route.x(i+1)-x
                        || route.z(n)-route.z(n-1)!=route.z(i+1)-z) break;
                runway++;
            }
            if (runway>=2 && (runningRise(b,x,y,z,route.x(i+1)-x,route.z(i+1)-z,accept)
                    || runningRise(b,x,y,z,route.x(i+1)-x,route.z(i+1)-z,runway,true,accept))) return true;
            // A boosted jump overshoots a two-block step even from rest.
            if (runway==1 && i+2<=route.last() && route.y(i+2)==y+1 && b.canSprint()
                    && footing==STONE && !route.shallow(i+2) && !covered(b,x,z)
                    && Math.abs(route.x(i+1)-x)+Math.abs(route.z(i+1)-z)==1
                    && route.x(i+2)-route.x(i+1)==route.x(i+1)-x
                    && route.z(i+2)-route.z(i+1)==route.z(i+1)-z
                    && floorAt(world,route.x(i+1),y,route.z(i+1))==STONE) {
                // At normal speed through Speed II, preview both this jump and the next.
                if (b.jumpBoost==0 && b.walkSpeed>.0999 && b.walkSpeed<=.1401 && !b.slowFall) {
                    if (treads(b,route,i,accept)) return true;
                } else {
                    Target near=Target.of(route,i,false,world);
                    if (Double.isFinite(evaluate(b,near,HELD_JUMP,null)) && accept.test(near)) return true;
                }
            }
            // On a long landing, aim beyond the lip, so a sprint can carry
            // through the jump. A second rise needs room for the next one.
            int target=i;
            while (target<route.last() && target<i+2 && route.y(target+1)==y) {
                int n=target+1;
                double dx=route.x(n)-route.x(target), dz=route.z(n)-route.z(target);
                if (Math.hypot(dx,dz)>1.5 || floorAt(world,route.x(n),y,route.z(n))!=Material.STONE
                        || Math.hypot(route.x(n)-b.x,route.z(n)-b.z)>(b.canSprint()?3.25:1.75)
                        || dx*(x-b.x)+dz*(z-b.z)<0.65*d) break;
                target=n;
            }
            // Under a low roof, favor the far half of a solid tread with
            // clear ground beyond it. That extra room can keep a sprint
            // through the short, ceiling-limited arc.
            if (target==i && i+1<route.last() && route.y(i+1)==y && d>=1.75 && b.canSprint()
                    && !route.shallow(i+1) && floorAt(world,route.x(i+1),y,route.z(i+1))==STONE
                    && covered(b,x,z)) {
                double dx=route.x(i+1)-x,dz=route.z(i+1)-z;
                double inset=runway>=2 ? .6 : .42;
                if (Math.hypot(dx,dz)==1 && dx*(x-b.x)+dz*(z-b.z)>.95*d
                        && accept.test(new Target(x+dx*inset,y,z+dz*inset,
                                route.x(i+1),y,route.z(i+1),false,STONE))) return true;
            }
            // A long runout is useful only if the launch clears the front face.
            // Close to the lip, also let the model aim at the nearer cells with
            // a smaller impulse. Otherwise an impossible far target leaves the
            // ground actor trying a full sprint jump straight into the step.
            for (int choice=target;choice>=i;choice--) {
                Target to=Target.of(route,choice,false,world);
                if (choice==i && i==route.index()+2 && route.y(i-1)==b.y && route.y(i-2)==b.y) {
                    Target bend=to.bend(route,i,world);
                    if (bend!=to && accept.test(bend)) return true;
                }
                if (accept.test(to)) return true;
            }
            return false;
        }
        return false;
    }

    // A jump can land on one cell and coast onto the next. Sample the whole
    // tread. Prefer the earliest sprint restart that leaves room for the next
    // jump. If none does, still allow the first safe landing.
    private boolean treads(Body b,Guide route,int i,java.util.function.Predicate<Target> accept) {
        int tries=0;
        for (int pass=0;pass<2;pass++) for (int late=0;late<=MAX_SPRINT_DELAY;late++) for (int part=0;part<=4;part++) {
            Target t=onTread(route,i,part);
            if (!Double.isFinite(evaluate(b,t,HELD_JUMP,tread,null,late))) continue;
            if (pass==0 && !continues(b,route,i+2)) break;
            treadDelay=late;
            try {
                if (accept.test(t)) return true;
            } finally {
                treadDelay=-1;
            }
            // Limit retries when the actual mouse or live guard vetoes the plan.
            if (++tries==3) return false;
        }
        return false;
    }

    private Target onTread(Guide route,int i,int part) {
        if (part==0 || part==4) return Target.of(route,i+part/4,false,world);
        double x=route.x(i),z=route.z(i),nx=route.x(i+1),nz=route.z(i+1);
        return new Target(x+(nx-x)*part*.25,route.y(i),z+(nz-z)*part*.25,nx,route.y(i),nz,false,STONE);
    }

    private boolean continues(Body start,Guide route,int i) {
        Body b=start.copy();
        sim.reset(b);
        for (int t=0;t<tread.length;t++) {
            Keys k=tread.inputs[t];
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
        }
        int n=i+1;
        boolean two=n<route.last() && route.y(n)==route.y(i) && !route.shallow(n)
                && route.x(n)-route.x(i)==route.x(i)-route.x(i-1)
                && route.z(n)-route.z(i)==route.z(i)-route.z(i-1)
                && floorAt(world,route.x(n),route.y(n),route.z(n))==STONE;
        for (int late=0;late<=MAX_SPRINT_DELAY;late+=MAX_SPRINT_DELAY/2) for (int part=0;part<=(two ? 4:0);part++) {
            if (Double.isFinite(evaluate(b,onTread(route,i,part),HELD_JUMP,null,null,late))) return true;
        }
        return false;
    }

    // A parkour edge grants permission to cross the gap, not to slide
    // past a bend. Extend only along the actual straight landing path.
    private boolean runningGap(Body b,Guide route,int i,Target lip,java.util.function.Predicate<Target> accept) {
        if (!lip.precise || lip.surface!=STONE || lip.y!=Math.floor(lip.y) || lip.y<b.y || lip.y>b.y+1
                || b.horizontal || b.climbing || b.water || b.previousSneak || b.slowFall || b.useSpeed!=1
                || lip.gap!=null && lip.gap.momentum() || i+2>route.last()) return false;
        double dx=lip.nextX-lip.x,dz=lip.nextZ-lip.z;
        if (Math.abs(dx)+Math.abs(dz)!=1 || (lip.x-b.x)*dx+(lip.z-b.z)*dz<.85*lip.distance(b)) return false;
        int n=0;
        while (n<3 && i+n<route.last()) {
            int j=i+n+1;
            if (route.shallow(j) || route.corner(j) || route.y(j)!=lip.y
                    || route.x(j)!=lip.x+dx*(n+1) || route.z(j)!=lip.z+dz*(n+1)
                    || floorAt(world,route.x(j),lip.y,route.z(j))!=STONE) break;
            n++;
        }
        return n>=2 && accept.test(new Target(lip.x,lip.y,lip.z,lip.x+n*dx,lip.y,lip.z+n*dz,
                true,STONE,Double.NaN,Double.NaN,true,lip.gap));
    }

    public boolean runningRise(Body b,double x,double y,double z,double dx,double dz,
                               java.util.function.Predicate<Target> accept) {
        return runningRise(b,x,y,z,dx,dz,2,false,accept);
    }

    private boolean runningRise(Body b,double x,double y,double z,double dx,double dz,int runway,boolean slide,
                                java.util.function.Predicate<Target> accept) {
        if (!b.canSprint() || b.water || b.horizontal || b.climbing || b.useSpeed!=1 || b.previousSneak
                || b.slowFall || y!=b.y+1 || y!=Math.floor(y) || Math.abs(dx)+Math.abs(dz)!=1
                || (x-b.x)*dx+(z-b.z)*dz<1.9 || Math.abs((x-b.x)*dz-(z-b.z)*dx)>.32
                || b.vx*dx+b.vz*dz<.05 || Math.abs(b.vx*dz-b.vz*dx)>.06) return false;
        for (int j=0; j<=runway; j++) {
            if (floorAt(world,x+j*dx,y,z+j*dz)==STONE) continue;
            if (j<=2) return false;
            runway=j-1;
        }
        // The usual margin keeps us off a lip. With a wall or more floor
        // behind the last cell there is no lip, so use most of that cell.
        int h=(int)y,ex=(int)Math.floor(x+(runway+1)*dx),ez=(int)Math.floor(z+(runway+1)*dz);
        Material feet=world.at(ex,h,ez);
        double room=runway+(slide && (feet==STONE || feet==AIR && world.at(ex,h-1,ez)==STONE) ? .5 : 0);
        return accept.test(new Target(x,y,z,x+room*dx,y,z+room*dz,false,STONE,Double.NaN,Double.NaN,true,null));
    }

    // Use the stretch of flat ground below a step as the landing target.
    // Leave room to carry speed through touchdown and coast to rest
    // before the next change of grade.
    private boolean downhill(Body b,Guide route,int lip,java.util.function.Predicate<Target> accept) {
        if (!b.downhillAllowed || !b.canSprint() || b.water || b.climbing || b.horizontal || b.useSpeed!=1
                || b.previousSneak || b.slowFall || b.y!=Math.floor(b.y)
                || b.y!=route.y(lip-1) || b.y-route.y(lip)!=1
                || floorAt(world,b.x,b.y,b.z)!=STONE || !levelApproach(route,lip)) return false;
        double lower=b.y-1;
        int edge=lip;
        for (;edge<=Math.min(route.last(),route.index()+Frame.LOOK);edge++) {
            if (route.y(edge)!=lower || route.shallow(edge) || route.corner(edge)
                    || floorAt(world,route.x(edge),lower,route.z(edge))!=STONE
                    || Math.hypot(route.x(edge)-route.x(edge-1),route.z(edge)-route.z(edge-1))>1.5) return false;
            if (Math.hypot(route.x(edge)-b.x,route.z(edge)-b.z)>=6.5) break;
        }
        if (edge>Math.min(route.last(),route.index()+Frame.LOOK)) return false;
        double dx=route.x(edge)-b.x,dz=route.z(edge)-b.z,d=Math.hypot(dx,dz);
        dx/=d;
        dz/=d;
        if (b.vx*dx+b.vz*dz<.05 || Math.abs(b.vx*dz-b.vz*dx)>.09) return false;
        // Small zigzags on the A* line are fine. A corner, another step
        // or a gap belongs to a different decision.
        for (int i=route.index()+1;i<edge;i++) {
            double x=route.x(i)-b.x,z=route.z(i)-b.z;
            if (Math.abs(x*dz-z*dx)>.8 || x*dx+z*dz>d) return false;
        }
        Target lane=new Target(b.x+dx*4.95,lower,b.z+dz*4.95,
                route.x(edge),lower,route.z(edge),false,STONE,Double.NaN,Double.NaN,true,null);
        return accept.test(lane);
    }

    private static boolean levelApproach(Guide route,int target) {
        for (int j=route.index();j<target-1;j++) {
            if (route.y(j)!=route.y(j+1) || route.shallow(j+1)
                    || Math.hypot(route.x(j+1)-route.x(j),route.z(j+1)-route.z(j))>1.5) return false;
        }
        return true;
    }

    /** Level off-axis jumps supported by both the planner and the jump policy. */
    public record Gap(int dx,int dz) {
        public static boolean supports(int dx,int dz) {
            int a=Math.abs(dx),b=Math.abs(dz);
            int length=Math.max(a,b),side=Math.min(a,b);
            return length==3 && side>=2 || length==4 && side>=1 && side<=3 || length==5 && side==1;
        }

        public boolean momentum() {
            return Math.max(Math.abs(dx),Math.abs(dz))==5;
        }

        static boolean fourByThree(double dx,double dz) {
            return Math.max(Math.abs(dx),Math.abs(dz))==4 && Math.min(Math.abs(dx),Math.abs(dz))==3;
        }

        boolean fourByThree() {
            return fourByThree(dx,dz);
        }

        boolean overLip(Body b,Target t) {
            return Math.max(Math.abs(b.x-(t.x-dx)),Math.abs(b.z-(t.z-dz)))<=.74;
        }
    }

    /** A single landing. The following waypoint only sets the desired exit momentum. */
    public record Target(double x, double y, double z, double nextX, double nextY, double nextZ,
                         boolean precise, Material surface, double turnX, double turnZ, boolean runout,Gap gap) {
        public Target(double x, double y, double z, double nextX, double nextY, double nextZ,
                      boolean precise, Material surface) {
            this(x,y,z,nextX,nextY,nextZ,precise,surface,Double.NaN,Double.NaN,false,null);
        }
        public static Target of(Guide guide, int i, boolean precise, MotionWorld world) {
            int next=Math.min(guide.last(),i+1);
            double x=guide.x(i), y=guide.y(i), z=guide.z(i);
            Gap gap=null;
            if (precise && i>0 && y==guide.y(i-1)) {
                double dx=x-guide.x(i-1),dz=z-guide.z(i-1);
                if (dx==(int)dx && dz==(int)dz && Gap.supports((int)dx,(int)dz)) gap=new Gap((int)dx,(int)dz);
            }
            return new Target(x,y,z,guide.x(next),guide.y(next),guide.z(next),precise,
                    floorAt(world,x,y,z),Double.NaN,Double.NaN,false,gap);
        }

        boolean bent() { return Double.isFinite(turnX); }

        // A wall on the inside of an uphill turn can block the entire
        // straight approach. Expose the elbow as a second bearing. The
        // model chooses how many ticks to run and when to face the step.
        Target bend(Guide route,int i,MotionWorld world) {
            double px=route.x(i-1),pz=route.z(i-1);
            double ux=px-route.x(i-2),uz=pz-route.z(i-2),vx=x-px,vz=z-pz;
            int h=(int)Math.floor(y);
            if (precise || surface!=STONE || y-route.y(i-1)!=1 || y!=h
                    || Math.abs(ux)+Math.abs(uz)!=1 || Math.abs(vx)+Math.abs(vz)!=1
                    || ux*vx+uz*vz!=0 || floorAt(world,px,y-1,pz)!=STONE) return this;
            int wx=(int)Math.floor(x-ux),wz=(int)Math.floor(z-uz);
            if (world.at(wx,h,wz)!=STONE || world.at(wx,h-1,wz)!=STONE) return this;
            return new Target(x,y,z,nextX,nextY,nextZ,false,surface,px,pz,false,null);
        }

        public double distance(Body b) { return Math.hypot(x-b.x,z-b.z); }
        public boolean terminal() { return x==nextX && z==nextZ; }
    }

    public static Material floorAt(MotionWorld world,double x,double y,double z) {
        int i=(int)Math.floor(x), h=(int)Math.floor(y-1e-5), j=(int)Math.floor(z);
        Material m=world.at(i,h,j);
        if (m==AIR && world.at(i,h-1,j).thin()) m=world.at(i,h-1,j);
        return m;
    }

    /** A private copy of the live mouse state, advanced exactly once per tick. */
    @FunctionalInterface
    public interface Aim {
        float turn(Keys request);
    }

    public static final class Plan {
        // Send the original request to the real mouse. Safety checks and
        // the preview use the inputs after rounding and looking offsets.
        public final Keys[] requested=new Keys[PLAN_TICKS], inputs=new Keys[PLAN_TICKS];

        Keys record(int tick,Keys k,Aim aim) {
            requested[tick]=k;
            if (aim!=null) k=new Keys(k.forward(),k.left(),k.jump(),k.sprint(),k.sneak(),aim.turn(k),0);
            return inputs[tick]=k;
        }

        public final double[] x=new double[PLAN_TICKS+1],y=new double[PLAN_TICKS+1],z=new double[PLAN_TICKS+1];
        public int length,id,rank;
        public boolean sprintJump;
        public double cost;
        public Target target;
        void point(int i, Body b) {
            x[i]=b.x;
            y[i]=b.y;
            z[i]=b.z;
        }
        public double difference(int i, Body b) {
            double dx=b.x-x[i], dy=b.y-y[i], dz=b.z-z[i];
            return Math.sqrt(dx*dx+dy*dy+dz*dz);
        }
        // Include a setup stride in the same verified plan as the jump.
        private void prepend(Body b, Keys request, Keys applied) {
            System.arraycopy(requested,0,requested,1,length);
            System.arraycopy(inputs,0,inputs,1,length);
            System.arraycopy(x,0,x,1,length+1);
            System.arraycopy(y,0,y,1,length+1);
            System.arraycopy(z,0,z,1,length+1);
            requested[0]=request;
            inputs[0]=applied;
            point(0,b);
            setup++;
            lead++;
            length++;
            cost++;
        }

        void runUp(Plan prefix,int launch,int count) {
            if (lead!=0 || count+length>PLAN_TICKS) throw new IllegalArgumentException("Invalid runway sequence");
            System.arraycopy(requested,0,requested,count,length);
            System.arraycopy(inputs,0,inputs,count,length);
            System.arraycopy(x,0,x,count,length+1);
            System.arraycopy(y,0,y,count,length+1);
            System.arraycopy(z,0,z,count,length+1);
            System.arraycopy(prefix.requested,0,requested,0,count);
            System.arraycopy(prefix.inputs,0,inputs,0,count);
            System.arraycopy(prefix.x,0,x,0,count);
            System.arraycopy(prefix.y,0,y,0,count);
            System.arraycopy(prefix.z,0,z,0,count);
            first=launch;
            lead=count;
            length+=count;
            cost+=count;
        }

        private int lead,setup,first=-1;
        int setupChecks;
        public int firstJump() { return first<0 ? lead:first; }
        public boolean setupHop() { return first>=0; }
        public int setupSteps() { return setup; }
        public int approach() { return lead; }
        boolean diagonalLaunch() {
            Keys k=inputs[approach()];
            return sprintJump && (k.left()!=0 || Math.abs(Math.IEEEremainder(k.yaw(),90))>10);
        }
    }

    private static int approach(int id,Target goal) {
        int a=id/32;
        if (goal!=null && goal.bent()) return a+1;
        return switch(a) {
            case 4,5 -> 1;
            case 6 -> 6;
            case 7 -> 9;
            default -> a;
        };
    }

    // A short ceiling over either the launch or the tread reduces
    // flight time. Keep this observation out of the open-air actor.
    private boolean covered(Body b,double x,double z) {
        int roof=(int)Math.floor(b.y+.01)+3;
        int i=(int)Math.floor(b.x),j=(int)Math.floor(b.z);
        return world.at(i,roof,j)==STONE || world.at(i,roof-1,j)==STONE
                || world.at((int)Math.floor(x),roof,(int)Math.floor(z))==STONE;
    }

    private static boolean solidRise(Body b,Target t) {
        return !t.precise && !t.bent() && t.y>b.y+.6 && t.y<=b.y+1.063 && t.surface==STONE;
    }

    private boolean coveredRise(Body b,Target t) {
        return solidRise(b,t) && covered(b,t.x,t.z);
    }

    /** The preview and live decision have the same inputs and action vocabulary. */
    public float[] scores(Body b,Target t,CadenceModel.Session general,CadenceModel.Session approach) {
        Material from=floorAt(world,b.x,b.y,b.z);
        boolean brake=t.bent() || coveredRise(b,t) || from.friction()>0.8 || t.surface.friction()>0.8 || closeRise(b,t,t.distance(b));
        return (brake ? approach:general).logits(observe(b,t));
    }

    // A late arrival at a full-block rise leaves too little time for
    // ordinary ground braking. Only these starts get the extra takeoffs.
    private static boolean closeRise(Body b,Target t,double d) {
        return !t.precise && t.surface==Material.STONE && d>0.05 && d<1.75
                && t.y-b.y>0.6 && t.y-b.y<=1.063 && b.canSprint()
                && (t.x-b.x)*b.vx+(t.z-b.z)*b.vz>.075*d;
    }

    /** Player-centric coordinates. No course, world, lane, or compass IDs. */
    public float[] observe(Body b, Target t) {
        float[] a=observation;
        Arrays.fill(a,0);
        double d=Math.max(0.0001,t.distance(b)), dx=(t.x-b.x)/d, dz=(t.z-b.z)/d;
        double tx=t.nextX-t.x, tz=t.nextZ-t.z;
        double u=tx*dx+tz*dz, v=tx*dz-tz*dx;
        Material floor=floorAt(world,b.x,b.y,b.z);
        a[0]=(float)(d/3-0.5);
        a[1]=(float)(t.y-b.y);
        a[2]=(float)((b.vx*dx+b.vz*dz)*4);
        a[3]=(float)((b.vx*dz-b.vz*dx)*4);
        a[4]=(float)Math.min(1,Math.max(-1,u));
        a[5]=(float)Math.min(1,Math.max(-1,v));
        a[6]=(float)(t.nextY-t.y);
        a[7]=(float)Math.min(1,Math.hypot(tx,tz)/3);
        boolean roof=coveredRise(b,t);
        a[8]=t.precise ? 1 : t.bent() ? -1 : roof ? -.5f : 0;
        a[9]=t.terminal()?1:0;
        a[10]=b.canSprint()?1:0;
        a[11]=(float)(10*b.walkSpeed-1);
        a[12]=(b.jumpPower(floor)-0.42f)*4;
        a[13]=(float)(b.gravity*12.5-1);
        a[14]=b.slowFall ? 1 : 0;
        a[15]=b.previousForward ? 1 : 0;
        a[16]=b.sprintTriggerTime>1 ? 1 : 0;
        a[17]=b.jumpDelay*0.1f;
        a[18]=b.horizontal ? 1 : 0;
        a[19]=(float)(Math.abs(dx*dz)*2);
        double cx=b.x-Math.floor(b.x)-0.5, cz=b.z-Math.floor(b.z)-0.5;
        a[20]=(float)((cx*dx+cz*dz)*2);
        a[21]=(float)((cx*dz-cz*dx)*2);
        a[22]=(floor.friction()-0.6f)*2;
        a[23]=(t.surface.friction()-0.6f)*2;
        for (int j=0;j<2;j++) {
            Material m=j==0 ? floor : t.surface;
            int start=24+j*4;
            a[start]=m==FENCE?1:0;
            a[start+1]=m==WALL?1:0;
            a[start+2]=m==PANE?1:0;
            a[start+3]=m==SLAB?1:0;
        }
        // Each slice sees support, a step, and overhead clearance. Adjacent
        // columns distinguish a narrow post from a wide ledge or a corner.
        int i=32;
        for (int sample=1;sample<=8;sample++) {
            double x=b.x+dx*d*sample/8, z=b.z+dz*d*sample/8;
            for (int side=-1;side<=1;side++) {
                int ix=(int)Math.floor(x+side*dz*0.41), iz=(int)Math.floor(z-side*dx*0.41);
                int h=(int)Math.floor(b.y+0.001);
                a[i++]=world.at(ix,h,iz)!=AIR ? 1 : world.at(ix,h-1,iz)!=AIR ? 0 : -1;
            }
            int ix=(int)Math.floor(x),iz=(int)Math.floor(z),h=(int)Math.floor(b.y+2.01);
            // On a bend or covered rise, distinguish headroom to stand
            // from room to jump at full height with Jump Boost.
            a[i++]=world.at(ix,h,iz)!=AIR ? 1 : !roof && !t.bent() ? 0
                    : world.at(ix,h+1,iz)!=AIR ? .67f : world.at(ix,h+2,iz)!=AIR ? .33f : 0;
        }
        return a;
    }

    // Predict the height crossing to time air steering. Collision and the
    // actual landing are still determined by MotionSim, including ceilings.
    private int airtime(Body b, double height, Material floor, boolean checkRoof) {
        double y=0, v=b.jumpPower(floor), limit=Double.POSITIVE_INFINITY;
        if (checkRoof) {
            int x=(int)Math.floor(b.x),z=(int)Math.floor(b.z),base=(int)Math.floor(b.y);
            for (int n=3;n<=5;n++) if (world.at(x,base+n,z)==STONE) {
                limit=base+n-b.y-b.height;
                break;
            }
        }
        for (int i=1;i<=HORIZON;i++) {
            y+=v;
            if (y>limit) { y=limit; v=0; }
            if (v<0 && y<=height+1e-7) return i;
            v=(v-(v<=0 && b.slowFall ? Math.min(b.gravity,0.01) : b.gravity))*b.airDrag(0.98f);
        }
        return HORIZON;
    }

    /**
     * Tight corners use run-up choices in the slots otherwise reserved for
     * gliding and backward jumps. Offsets are in blocks along the outgoing
     * arm. Compensation uses the player's actual velocity in blocks/tick.
     * The labeler and controller share this vocabulary. No route identifiers
     * or effect levels are needed to pick a turn.
     */
    private record Turn(double run, double last, double brake, boolean walk,
                        boolean impulse, double counter, int air) {}

    private static final Turn[] TURNS=new Turn[32];
    static {
        TURNS[1] =new Turn(-.05,-.16,0,    false,true, 0,3);
        TURNS[9] =new Turn(-.13,   0,.8,   false,false,0,3);
        TURNS[17]=new Turn(-.05,-.31,0,    false,true, 0,3);
        TURNS[25]=new Turn(-.13,   0,.8,   true, false,0,3);
        // A ceiling can end the jump after just five ticks. Approach the
        // outside wall and turn against the incoming speed at takeoff.
        TURNS[24]=new Turn(-.05,-.50,0,    false,true, 9,4);
        TURNS[26]=new Turn(-.04,-.42,.25,  false,true, 8,3);
        TURNS[27]=new Turn(-.13,-.16,0,    false,true,12,3);
        TURNS[28]=new Turn(-.08,-.36,1.25, false,true,10,4);
        TURNS[29]=new Turn(-.10,-.27,0,    true, true,10,4);
        TURNS[30]=new Turn(-.10,-.27,0,    false,true, 6,3);
        TURNS[31]=new Turn(-.13,-.45,0,    false,true, 5,3);
        TURNS[18]=new Turn(-.05,-.42,0,    true, true,11,4);
        TURNS[21]=new Turn(-.05,-.58,0,    false,true,10,4);
        TURNS[22]=new Turn(-.08,-.36,1.25, false,true,12,4);
        TURNS[23]=new Turn(-.10,-.27,0,    true, true, 8,3);
    }

    private enum Launch {
        NORMAL, RUNUP, BACKSTEP, SHORTEN, BRAKE_FIRST, SIDE, SIDE_ICE, REVERSE, REVERSE_ICE
    }

    // The extra dry and ice moves only apply to a late, straight approach.
    private Launch launch(Body b, Target goal, int id, double d, double ux, double uz) {
        if (!(id>=17 && id<=23 || id>=28 && id<=31 || id==152 || id==153)
                || !closeRise(b,goal,d)) return Launch.NORMAL;
        boolean ice=floorAt(world,b.x,b.y,b.z).friction()>0.8;
        if (id<=23) return ice ? Launch.SIDE_ICE : Launch.SIDE;
        if (id>=152) return ice ? Launch.NORMAL : Launch.BRAKE_FIRST;
        if (ice) return b.vx*ux+b.vz*uz>.18 ? Launch.REVERSE_ICE : Launch.NORMAL;
        return id<=30 ? Launch.REVERSE : Launch.NORMAL;
    }

    private static Keys keys(Body b, Target t, int id, int offset, int flight, double ux, double uz, Launch launch) {
        Turn bend=t.bent() ? TURNS[id%32] : null;
        boolean late=launch==Launch.SIDE || launch==Launch.SIDE_ICE;
        boolean sprint=b.canSprint();
        double ahead=t.x-b.x, across=t.z-b.z;
        double distance=ahead*ux+across*uz;
        double cross=ahead*uz-across*ux, lateral=b.vx*uz-b.vz*ux;
        double side=cross-Math.min(5,Math.max(1,flight))*lateral;
        float yaw=Frame.angle(ux*Math.max(0.25,distance)+uz*side,uz*Math.max(0.25,distance)-ux*side,ux,uz);
        if (launch==Launch.BRAKE_FIRST) {
            // Brake on the ground for a tick. Turn the backward key to
            // keep some movement for takeoff without striking the face.
            float line=Frame.angle(ux,uz,ux,uz);
            int sign=(id&1)==0 ? 1:-1;
            if (offset<0) return new Keys(1,0,false,true,false,line+180,0);
            if (offset==0) return new Keys(-1,0,true,false,false,line+60*sign,0);
            if (offset==1) return new Keys(1,0,false,true,false,line+30*sign,0);
        }
        if (offset<0) {
            if (t.bent()) {
                if (bend!=null) {
                    double inset=offset==-1 ? bend.last : bend.run;
                    double brake=offset==-1 ? bend.brake : 0;
                    double x=t.turnX-b.x+(t.x-t.turnX)*inset-brake*b.vx;
                    double z=t.turnZ-b.z+(t.z-t.turnZ)*inset-brake*b.vz;
                    boolean run=sprint && !(offset==-1 && bend.walk);
                    return new Keys(1,0,false,run,false,Frame.angle(x,z,ux,uz),0);
                }
                // Leave room to build speed toward the higher block.
                // A low ceiling can shorten the flight to just five ticks.
                double inset=switch (id%8) {
                    case 4 -> .13;
                    case 2,5 -> -.27;
                    case 6,7 -> -.40;
                    default -> 0;
                };
                if (offset==-1 && !sprint && id/8%4==1) inset=.3;
                double x=t.turnX-b.x+(t.x-t.turnX)*inset;
                double z=t.turnZ-b.z+(t.z-t.turnZ)*inset;
                float angle=Frame.angle(x,z,ux,uz);
                return new Keys(1,0,false,sprint,false,angle,0);
            }
            // When already under the lip, brake into a short run-up.
            // The full path behind the player must be safe as well.
            if (launch==Launch.BACKSTEP) {
                int recover=id%8/2;
                if (offset < -recover) {
                    float line=Frame.angle(ux,uz,ux,uz);
                    return new Keys(1,0,false,sprint,false,line+180,0);
                }
                return new Keys(1,0,false,sprint,false,yaw,0);
            }
            // Drop sprint, coast, or brake on the final ground tick.
            if (launch==Launch.SHORTEN) {
                if (offset==-1) return switch (id/8%4) {
                    case 0 -> Keys.NONE;
                    case 1 -> new Keys(1,0,false,false,false,yaw,0);
                    case 2 -> new Keys(-1,0,false,false,false,yaw,0);
                    default -> new Keys(1,0,false,sprint,false,yaw+180,0);
                };
                return new Keys(1,0,false,sprint,false,yaw,0);
            }
            if (launch==Launch.RUNUP) {
                // Three walking strides can put a five-tick run on the
                // corner of a single block without overrunning the lip.
                // A verified runway also needs a five-tick full sprint
                // between the four- and six-tick launch windows.
                boolean walk=!t.runout && t.gap!=null && id/32==5 && offset<=-3;
                return new Keys(1,0,false,sprint && !walk,false,yaw,0);
            }
            if (id/32==4) return Keys.NONE;
            if (id/32==5) return new Keys(-1,0,false,false,false,yaw,0);
            return new Keys(1,0,false,sprint,false,yaw,0);
        }
        if (offset==0) {
            if (bend!=null) {
                if (bend.counter>0) yaw=Frame.angle(ahead-bend.counter*b.vx,across-bend.counter*b.vz,ux,uz);
                return new Keys(1,0,true,bend.impulse && sprint,false,yaw,0);
            }
            if (late) {
                if (id>=21) return new Keys(-1,0,true,false,false,yaw,0);
                // Combine a short strafe with the impulse against the
                // approach. On dry ground the key acceleration is stronger.
                int sideTurn=(id&1)==1 ? 1:-1;
                int angle=launch==Launch.SIDE_ICE ? (id<19 ? 37:42) : (id<19 ? 52:44);
                float turn=Frame.angle(-b.vx,-b.vz,-ux,-uz)+sideTurn*angle;
                return new Keys(1,sideTurn,true,true,false,turn,0);
            }
            if (launch==Launch.REVERSE) {
                float turn=Frame.angle(-b.vx,-b.vz,-ux,-uz);
                int strafe=id==29 ? 1 : id==30 ? -1 : 0;
                return new Keys(1,strafe,true,true,false,turn-strafe*3,0);
            }
            if (launch==Launch.REVERSE_ICE) {
                // Spend the sprint impulse against the incoming velocity.
                // Two oblique options keep a little more forward momentum
                // at the expense of a sideways correction in the air.
                float brake=switch(id) {
                    case 29 -> Frame.angle(-b.vx,-b.vz,-ux,-uz)-30;
                    case 30 -> Frame.angle(-b.vx,-b.vz,-ux,-uz)+30;
                    default -> Frame.angle(ux*.09-b.vx,uz*.09-b.vz,-ux,-uz);
                };
                return new Keys(1,0,true,true,false,brake,0);
            }
            if (launch==Launch.SHORTEN) return new Keys(1,0,true,id%8==1 && sprint,false,yaw,0);
            int start=(id/8)%4;
            if (t.gap!=null && t.gap.fourByThree()) {
                // Aim into the near corner of a 4-by-3 landing. Spending
                // all the impulse on the center line barely clears one face.
                yaw+=Math.copySign(3f,(float)(ux*uz*(Math.abs(uz)-Math.abs(ux))));
            }
            return new Keys(start<2 ? 1 : start==2 ? 0 : -1,0,true,start==0 && sprint,false,yaw,0);
        }
        if (late && offset==1 && id>=21) {
            int sideTurn=id==21 ? 1 : id==22 ? -1 : 0;
            return new Keys(1,sideTurn,false,true,false,yaw+180+55*sideTurn,0);
        }
        int style=bend!=null ? bend.air : switch(launch) {
            case NORMAL -> id%8;
            case RUNUP -> id%8;
            case BACKSTEP -> id%2==0 ? 3:4;
            case REVERSE_ICE -> id==29 || id==30 ? 4 : id%8;
            default -> 3;
        };
        if (style==0) return new Keys(1,0,false,sprint,false,yaw,0);
        if (style==1) return Keys.NONE;
        double drag=b.airDrag(0.91f);
        int ticks=Math.max(1,flight-offset+1);
        double decay=Math.pow(drag,ticks);
        double span=drag==1 ? ticks : (1-decay)/(1-drag);
        double bias=switch(style) {
            case 2 -> -0.19;
            case 3 -> 0;
            case 4 -> 0.18;
            case 5 -> 0.35;
            case 6 -> -0.06;
            default -> 0.04;
        };
        if (t.surface.friction()>0.8 && style>=2 && style<=5) {
            // The farther the jump, the earlier we need the speed. Estimate
            // how far we can coast to rest if we start braking on the NEXT
            // tick. Accelerate now only to spend that remaining distance.
            // The full simulator still decides whether the keys are safe.
            double slide=1/(1-Math.min(0.96,drag*b.friction(t.surface.friction())));
            double n=ticks-1, future=0;
            if (n>0) {
                // Sum the displacements of the remaining air impulses.
                // A unit impulse i ticks before touchdown travels
                // (1-drag^i)/(1-drag) in air and drag^i*slide on ice.
                future=drag==1 ? n*(n+1)*0.5+n*slide
                        : n/(1-drag)+(span-1)*(slide-1/(1-drag));
            }
            span+=decay*slide;
            bias=switch(style) {
                case 2 -> -0.12;
                case 3 -> 0;
                case 4 -> 0.12;
                default -> 0.24;
            };
            double brake=0.0196*future;
            double x=ahead+ux*(bias+brake)-b.vx*span, z=across+uz*(bias+brake)-b.vz*span;
            if (x*x+z*z<0.00012*span*span) return Keys.NONE;
            boolean back=x*ux+z*uz<0;
            float aim=(float)Math.toDegrees(Math.atan2(back?x:-x,back?-z:z));
            return new Keys(back?-1:1,0,false,!back && sprint,false,aim,0);
        }
        // Some policies aim for touchdown, others include the subsequent glide.
        if (style>=6) span+=decay/(1-Math.min(0.96,drag*b.friction(t.surface.friction())));
        double x=ahead+ux*bias-b.vx*span, z=across+uz*bias-b.vz*span;
        if (x*x+z*z<0.00016*span*span) return Keys.NONE;
        boolean back=x*ux+z*uz<0;
        float aim=(float)Math.toDegrees(Math.atan2(back?x:-x,back?-z:z));
        return new Keys(back?-1:1,0,false,!back && sprint,false,aim,0);
    }

    private boolean corridor(double x,double y,double z,Body b,double support,Target target) {
        if (!guard.clear(x,y,z,b,support,target.precise)) return false;
        if (target.runout && !target.precise) {
            // This is a sprint over a step. Open air between isolated
            // supports still needs permission for a parkour jump.
            if (b.vertical && !b.ground || target.y<support && !guard.clear(x,y,z,b,target.y)) return false;
            int h=(int)Math.min(support,target.y);
            for (int i=(int)Math.floor(b.x-.3);i<=Math.floor(b.x+.3);i++) {
                for (int j=(int)Math.floor(b.z-.3);j<=Math.floor(b.z+.3);j++) {
                    Material m=world.at(i,h,j);
                    if (m!=STONE && (m!=AIR || world.at(i,h-1,j)!=STONE)) return false;
                }
            }
            return true;
        }
        if (!target.precise) return guard.floorNear(b.x,b.z,support);
        // A committed parkour edge can cross open air. Check the layer
        // below a tall support as well, even above the apex of the jump.
        double base=Math.min(target.y,support);
        if (base-Math.floor(base)>0.49 || base<support) {
            return guard.clear(x,y,z,b,Math.floor(base));
        }
        return true;
    }

    // A dry release normally stops in a few ticks. Blue ice carries a
    // quiet landing for several seconds. Both the labeler and the live
    // mouse check must see the whole slide, even if it starts very slowly.
    private static int releaseTicks(Target target) {
        return target.surface.friction()>0.8 ? 64 : 24;
    }

    public double evaluate(Body actual, Target goal, int id, Plan save) {
        return evaluate(actual,goal,id,save,null);
    }

    private double evaluate(Body actual, Target goal, int id, Plan save, Aim aim) {
        return evaluate(actual,goal,id,save,aim,-1);
    }

    private double evaluate(Body actual, Target goal, int id, Plan save, Aim aim, int sprintDelay) {
        double d=goal.distance(actual);
        if (!actual.ground || d<0.05 || d>(goal.gap==null ? 5:6.2) || actual.vy>0 || id<0 || id>=ACTIONS) return INF;
        if (goal.gap!=null && (!actual.canSprint() || goal.surface!=STONE || actual.y!=goal.y
                || id%32>=8 || goal.gap.momentum() && id>=8)) return INF;
        // For a running step rank only launches that preserve sprint.
        // The other impulses and air brakes are useful on small targets.
        if (goal.runout && (id%32>=8 || id%8==1 || goal.gap==null && (id/32==4 || id/32==5))) return INF;
        // Four and five run-up ticks fill the gap between the short
        // approaches and a six-tick sprint under a low staircase.
        boolean roof=id>=32 && coveredRise(actual,goal);
        boolean runup=(roof || goal.gap!=null) && (id/32==4 || id/32==5);
        int lead=runup ? id/32 : approach(id,goal);
        double ux=(goal.x-actual.x)/d, uz=(goal.z-actual.z)/d;
        Launch launch=goal.bent() ? Launch.NORMAL : launch(actual,goal,id,d,ux,uz);
        if (runup) launch=d<1.75 ? Launch.BACKSTEP : Launch.RUNUP;
        if (roof && !runup && (id%8==1 || id%8==7)) launch=Launch.SHORTEN;
        Body b=actual.copy();
        sim.reset(b);
        int duration=12;
        double floor=b.y, apex=b.y, smooth=0;
        float lastYaw=Frame.angle(ux,uz,0,1);
        if (save!=null) {
            save.sprintJump=false;
            save.setup=0;
            save.first=-1;
            save.point(0,b);
        }
        for (int t=0;t<HORIZON;t++) {
            if (t==lead) {
                if (goal.gap!=null && !takeoff(b,goal)) return INF;
                duration=airtime(b,goal.y-b.y,floorAt(world,b.x,b.y,b.z),!goal.precise && goal.y>b.y+.6);
                if (lead>0 && goal.bent()) {
                    double n=Math.max(.01,goal.distance(b));
                    ux=(goal.x-b.x)/n;
                    uz=(goal.z-b.z)/n;
                }
            }
            Keys k=keys(b,goal,id,t-lead,duration,ux,uz,launch);
            if (t<=sprintDelay && k.sprint()) k=new Keys(k.forward(),k.left(),k.jump(),false,k.sneak(),k.yaw(),0);
            if (save!=null) k=save.record(t,k,aim);
            if (goal.runout && (!k.sprint() || k.forward()!=1
                    || Math.abs(Math.IEEEremainder(k.yaw()-Frame.angle(ux,uz,0,1),360))>36)) return INF;
            if (!k.sprint()) b.sprint=false;
            double x=b.x,y=b.y,z=b.z;
            sim.step(k);
            if (save!=null) {
                save.point(t+1,b);
                if (t==lead) save.sprintJump=b.sprint;
            }
            if (k.forward()!=0) {
                double turn=Math.abs(Math.IEEEremainder(k.yaw()-lastYaw,360));
                smooth+=0.0008*turn+0.00004*Math.max(turn-20,0)*Math.max(turn-20,0);
                lastYaw=k.yaw();
            }
            apex=Math.max(apex,b.y);
            if (goal.runout && !b.sprint) return INF;
            if (b.horizontal || b.water || b.lava || b.climbing || b.y<floor-1.12 || !b.safeFall(apex-b.y,t+1)
                    || !corridor(x,y,z,b,floor,goal)) return INF;
            if (t<lead) {
                if (!b.ground || Math.abs(b.y-floor)>0.1251) return INF;
                continue;
            }
            if (t==lead && (b.ground || b.y<=floor)) return INF;
            if (k.forward()<0) smooth+=0.014;
            if (!b.ground) continue;
            if (b.vy>0 || Math.abs(b.y-goal.y)>0.025 || !touchdown(x,z,goal)
                    || !onBlock(b,goal,actual.x,floor,actual.z)) return INF;
            double xTouch=b.x, zTouch=b.z, speed=Math.hypot(b.vx,b.vz);
            double touchError=goal.distance(b);
            // A jump must also survive a pause or a delayed next decision.
            // Releasing the controls cannot slide off the post or into a wall.
            int release=releaseTicks(goal);
            for (int j=0;j<release;j++) {
                x=b.x; y=b.y; z=b.z;
                b.sprint=false;
                sim.step(Keys.NONE);
                if (!b.ground || b.horizontal || Math.abs(b.y-goal.y)>0.025 || b.water || b.lava || b.climbing
                        || !guard.clear(x,y,z,b,goal.y,goal.precise)) return INF;
                if (b.vx*b.vx+b.vz*b.vz<9e-6) break;
                if (j==release-1) return INF;
            }
            if (!validLanding(b,goal) || goal.runout && !goal.precise && !faster(actual,t+1,xTouch,zTouch,ux,uz)) return INF;
            double error=goal.distance(b);
            double nx=goal.nextX-goal.x,nz=goal.nextZ-goal.z;
            double span=Math.max(1,Math.hypot(nx,nz));
            boolean up=goal.nextY>goal.y+0.6;
            double flow=((xTouch-goal.x)*nx+(zTouch-goal.z)*nz)/span;
            double along=((b.x-xTouch)*nx+(b.z-zTouch)*nz)/span;
            // On a staircase, keep room for the next takeoff. On a runout
            // retain forward momentum. A precise stop rewards low exit speed.
            double cost=t+1+smooth+0.8*touchError+0.55*error;
            if (goal.terminal()) cost+=2.5*speed+1.8*error;
            else if (up) cost+=1.9*Math.abs(flow+0.15)+1.25*speed;
            else cost+=0.25*speed-2.3*along-0.45*flow;
            if (save!=null) {
                save.id=id;
                save.lead=lead;
                save.length=t+1;
                save.target=goal;
                save.cost=cost;
            }
            return cost;
        }
        return INF;
    }

    private boolean takeoff(Body b,Target g) {
        return b.ground && b.canSprint() && g.gap.overLip(b,g)
                && floorAt(world,g.x-g.gap.dx,g.y,g.z-g.gap.dz)==STONE;
    }

    // Vertical collision resolves before the last horizontal displacement.
    // Test the footprint at that instant, even if the next position would
    // have been over the ledge. Coasting must still end at the usual margin.
    private boolean touchdown(double x,double z,Target g) {
        return g.gap==null || floorAt(world,g.x,g.y,g.z)==STONE
                && Math.max(Math.abs(g.x-x),Math.abs(g.z-z))<=.70;
    }

    // A sliding player may touch down on the near half. Keep the center
    // over the landing block throughout the slide and demand the original
    // tighter margin at rest. The sides of a pane or a fence never qualify.
    private boolean onBlock(Body b,Target g,double startX,double startY,double startZ) {
        double dx=g.x-b.x, dz=g.z-b.z;
        if (g.runout && g.precise) return runout(b,g);
        if (g.surface.friction()>0.8 || g.gap!=null) return Math.max(Math.abs(dx),Math.abs(dz))<=0.465;
        if (validLanding(b,g)) return true;
        // Allow contact on the near part of a solid step only while moving
        // inward. Keep the lateral margin. The simulation of releasing the
        // keys must still stop inside the full goal margin on this block.
        if (g.precise || !g.terminal() || g.surface!=Material.STONE
                || g.y-startY<=0.6 || g.y-startY>1.063) return false;
        double x=g.x-startX, z=g.z-startZ;
        return Math.abs(x)>Math.abs(z)
                ? dx*x>0 && dx*b.vx>0 && Math.abs(dx)<=0.45 && Math.abs(dz)<=0.315
                : dz*z>0 && dz*b.vz>0 && Math.abs(dz)<=0.45 && Math.abs(dx)<=0.315;
    }

    // On level runout we can finish safely on the neighboring block,
    // provided the entire footprint is over solid ground. Keep a stopping
    // margin in front of the next bend or the exact end of the route.
    private boolean runout(Body b,Target t) {
        double u=t.nextX-t.x,v=t.nextZ-t.z,len=Math.hypot(u,v);
        double dx=b.x-t.x,dz=b.z-t.z,along=(dx*u+dz*v)/len;
        if (Math.abs(dx*v-dz*u)>.46*len || along < (t.precise ? -.2 : -1.8) || along>len-.66) return false;
        int h=(int)t.y-1;
        for (int x=(int)Math.floor(b.x-.3);x<=Math.floor(b.x+.3);x++) {
            for (int z=(int)Math.floor(b.z-.3);z<=Math.floor(b.z+.3);z++) {
                if (world.at(x,h,z)!=STONE || world.at(x,h+1,z)!=AIR) return false;
            }
        }
        return true;
    }

    // Compare at the same tick. A speed effect can make simply running
    // off a ledge quicker than spending fourteen ticks in the air.
    private boolean faster(Body start,int ticks,double x,double z,double ux,double uz) {
        Body stride=start.copy();
        sim.reset(stride);
        Keys run=new Keys(1,0,false,true,false,Frame.angle(ux,uz,0,1),0);
        for (int i=0;i<ticks;i++) sim.step(run);
        return (x-stride.x)*ux+(z-stride.z)*uz>.12;
    }

    private boolean validLanding(Body b, Target g) {
        if (g.runout) return runout(b,g);
        double margin=switch(g.surface) {
            case PANE -> 0.235;
            case FENCE -> 0.28;
            case WALL -> 0.33;
            default -> g.terminal() ? 0.315 : g.precise ? 0.39 : 0.465;
        };
        return Math.max(Math.abs(g.x-b.x),Math.abs(g.z-b.z))<=margin;
    }

    /** Rank by the network within each group of eligible launches. */
    public boolean choose(Body b, Target target, float[] scores, boolean diagonalSprint, Plan out) {
        return choose(b,target,scores,diagonalSprint,out,null);
    }

    public boolean choose(Body b, Target target, float[] scores, boolean diagonalSprint, Plan out, Supplier<Aim> mouse) {
        if (treadDelay>=0) {
            out.rank=0;
            if (scores[HELD_JUMP]!=Float.NEGATIVE_INFINITY && Double.isFinite(evaluate(b,target,HELD_JUMP,out,null,treadDelay))
                    && (mouse==null || Double.isFinite(evaluate(b,target,HELD_JUMP,out,mouse.get(),treadDelay)))
                    && (diagonalSprint || !out.diagonalLaunch())) return true;
            out.length=0;
            return false;
        }
        // A setup hop must be followed by an immediate sprint impulse.
        // Only the first eight actions share that takeoff.
        int count=target.gap!=null && target.gap.momentum() ? 8:ACTIONS;
        System.arraycopy(scores,0,ranks,0,count);
        // On ordinary through jumps prefer the model's best continuous
        // sprint before an arc that taps back or releases forward. Keep
        // the original ranking for braking, special surfaces and setups.
        // A step down right after the landing counts as level. We used to
        // coast over the top of every little crest. The stop is still
        // checked on the upper block.
        boolean level=target.nextY==target.y || !target.precise && target.y>b.y+.6 && target.nextY==target.y-1;
        boolean stair=solidRise(b,target) && target.nextY==target.y+1 && !covered(b,target.x,target.z)
                && Math.abs(target.nextX-target.x)+Math.abs(target.nextZ-target.z)==1;
        boolean carry=b.canSprint() && !target.terminal() && !target.bent() && target.surface==STONE
                && floorAt(world,b.x,b.y,b.z)==STONE && target.y>=b.y
                && (target.gap==null || target.runout) && level
                && (target.runout || Math.hypot(target.nextX-target.x,target.nextZ-target.z)<=1.5);
        // Action zero of each 32-action approach keeps forward held.
        // Ordinary jumps have leads 0..3. Long diagonal gaps also have
        // four-, five- and six-tick approaches.
        int continuous=carry ? Math.min(count,32*(target.gap==null ? 4:7)) : 0;
        // A full sprint jump can be too long for a short tread. Skipping
        // the impulse and holding forward still beats letting go of W
        // halfway up, which lands at half the speed.
        int held=target.gap==null && !target.runout && b.canSprint() && target.surface==STONE && !target.bent()
                && !target.terminal() && target.y>b.y+.6 && floorAt(world,b.x,b.y,b.z)==STONE
                && (level || stair) ? 128 : 0;
        out.length=0;
        for (int rank=0;rank<count;rank++) {
            int id=highestRank(continuous,0,32);
            if (id<0) {
                continuous=0;
                id=highestRank(held,8,32);
            }
            if (id<0) {
                held=0;
                id=highestRank(count,0,1);
            }
            if (id<0) break;
            ranks[id]=Float.NEGATIVE_INFINITY;
            if (!Double.isFinite(evaluate(b,target,id,out))) continue;
            // Only fork the mouse for an otherwise viable arc. Recompute
            // steering from the rounded takeoff and each new velocity.
            if (mouse!=null && !Double.isFinite(evaluate(b,target,id,out,mouse.get()))) continue;
            if (!diagonalSprint && out.diagonalLaunch()) continue;
            if (target.gap!=null && (!diagonalSprint || !margin(b,out))) continue;
            out.rank=rank;
            return true;
        }
        out.length=0;
        return false;
    }

    private int highestRank(int count,int first,int stride) {
        int id=-1;
        float best=Float.NEGATIVE_INFINITY;
        for (int i=first;i<count;i+=stride) {
            if (ranks[i]>best) {
                best=ranks[i];
                id=i;
            }
        }
        return id;
    }

    // Reject borderline long jumps even when the idealized arc would fit.
    // Keep the actual rounded keys after launch for both perturbed replays.
    private boolean margin(Body actual,Plan plan) {
        Body launch=actual.copy();
        sim.reset(launch);
        int at=plan.approach();
        for (int i=0;i<at;i++) {
            Keys k=plan.inputs[i];
            if (!k.sprint()) launch.sprint=false;
            sim.step(k);
        }
        launch.vx*=.97;
        launch.vz*=.97;
        Keys k=plan.inputs[at];
        for (int sign=-1;sign<=1;sign+=2) {
            Keys off=new Keys(k.forward(),k.left(),k.jump(),k.sprint(),k.sneak(),k.yaw()+YAW_MARGIN*sign,k.pitch());
            if (!safe(launch,plan,at,off,off.yaw(),actual.y)) return false;
        }
        return true;
    }

    /**
     * Abort an approach before the gap jump. Momentum can carry a player
     * over the edge even after letting go. Find a short braking sequence
     * that coasts to a supported stop on the runway, then recheck it from
     * the next measured state. Never request a second jump to recover.
     */
    public Keys stopShort(Body actual,Target target,Supplier<Aim> mouse) {
        Gap gap=target.gap;
        if (gap==null) return null;
        double x=target.x-gap.dx,z=target.z-gap.dz;
        for (int n=0;n<=8;n++) {
            Body b=actual.copy();
            sim.reset(b);
            double apex=b.y+b.fallDistance;
            Aim aim=mouse==null || n==0 ? null:mouse.get();
            double dx=b.x-x+2*b.vx,dz=b.z-z+2*b.vz;
            if (!b.ground) {
                // Before the setup hop comes down, aim against incoming
                // motion and cancel lateral drift toward the void.
                dx=Math.abs(gap.dx)==5 ? b.vx*4 : b.x-x+6*b.vx;
                dz=Math.abs(gap.dz)==5 ? b.vz*4 : b.z-z+6*b.vz;
            }
            Keys brake=new Keys(-1,0,false,false,false,Frame.angle(dx,dz,gap.dx,gap.dz),0);
            for (int i=0;i<32;i++) {
                Keys k=i<n ? brake:Keys.NONE;
                if (aim!=null && i<n) k=new Keys(-1,0,false,false,false,aim.turn(k),0);
                double px=b.x,py=b.y,pz=b.z;
                b.sprint=false;
                sim.step(k);
                apex=Math.max(apex,b.y);
                if (b.horizontal || b.water || b.lava || b.climbing || b.y<target.y-.01
                        || !b.safeFall(apex-b.y,i+1) || !guard.clear(px,py,pz,b,target.y,true)) break;
                if (!b.ground || i<n || b.vx*b.vx+b.vz*b.vz>=9e-6) continue;
                if (b.y==target.y && floorAt(world,b.x-.12,b.y,b.z-.12)==STONE
                        && floorAt(world,b.x+.12,b.y,b.z-.12)==STONE
                        && floorAt(world,b.x-.12,b.y,b.z+.12)==STONE
                        && floorAt(world,b.x+.12,b.y,b.z+.12)==STONE) return n==0 ? Keys.NONE:brake;
                break;
            }
        }
        return null;
    }

    /**
     * If the direct approach fails, try a single adjustment on a 4-by-3
     * takeoff or up to two walking strides before a rise. Preserve the jump
     * ranking and check each new position and speed, including mouse turns.
     */
    public boolean setup(Body b,Target goal,Frame frame,float[] actions,float[] jumps,
                         boolean diagonalSprint,Plan out,Supplier<Aim> mouse) {
        out.length=0;
        out.setupChecks=0;
        boolean gap=goal.gap!=null && goal.gap.fourByThree() && !goal.runout && diagonalSprint
                && b.canSprint() && goal.gap.overLip(b,goal);
        if (!b.ground || b.water || b.climbing || !(gap || solidRise(b,goal))
                || floorAt(world,b.x,b.y,b.z)!=STONE) return false;
        int[] order=new int[ACTIONS];
        int n=0;
        for (int id=0;id<ACTIONS;id++) {
            if (!Float.isFinite(jumps[id]) || gap && id%32>=8) continue;
            int at=n++;
            while (at>0 && jumps[id]>jumps[order[at-1]]) {
                order[at]=order[at-1];
                at--;
            }
            order[at]=id;
        }
        if (gap) {
            // Too close to the edge for a straight run-up. Take one step back
            // along the long axis and across toward the takeoff corner.
            int dx=goal.gap.dx,dz=goal.gap.dz;
            boolean alongX=Math.abs(dx)==4;
            int side=Integer.signum(dx*dz)*(alongX ? -1:1);
            for (double across:new double[]{0,.5}) {
                float yaw=Frame.angle(Math.signum(dx)*(alongX ? 1:across),Math.signum(dz)*(alongX ? across:1),dx,dz);
                Keys shift=new Keys(-1,side,false,false,false,yaw,0);
                if (stride(b,goal,shift,null,order,n,true,out,mouse)) return true;
            }
            out.length=0;
            return false;
        }
        float[] votes=actions.clone();
        Keys[] requests=new Keys[6];
        int count=0;
        next:for (Action action;count<requests.length && (action=Action.take(votes))!=null;) {
            Keys request=action.keys(frame,b);
            if (request.jump() || request.sneak() || !action.usable(b,request,false)) continue;
            for (int i=0;i<count;i++) {
                Keys k=requests[i];
                if (k.forward()==request.forward() && k.sprint()==request.sprint()
                        && Math.abs(Math.IEEEremainder(k.yaw()-request.yaw(),360))<1.5) continue next;
            }
            requests[count++]=request;
        }
        // Bound the search on the client tick. Use the shorter list for stride pairs.
        int one=Math.min(n,128),two=Math.min(n,32);
        for (int i=0;i<count;i++) {
            if (stride(b,goal,requests[i],null,order,one,diagonalSprint,out,mouse)) return true;
        }
        for (int i=0;i<count && two>0;i++) for (int j=0;j<count;j++) {
            if (stride(b,goal,requests[i],requests[j],order,two,diagonalSprint,out,mouse)) return true;
        }
        out.length=0;
        return false;
    }

    private boolean stride(Body b,Target goal,Keys first,Keys second,int[] order,int limit,
                           boolean diagonalSprint,Plan out,Supplier<Aim> mouse) {
        Aim cursor=mouse==null ? null:mouse.get();
        Body mid=b.copy();
        Keys a=step(mid,goal,first,cursor);
        if (a==null) return false;
        Body start=mid;
        Keys c=null;
        if (second!=null) {
            start=mid.copy();
            c=step(start,goal,second,cursor);
            if (c==null) return false;
        }
        for (int rank=0;rank<limit;rank++) {
            int id=order[rank];
            out.setupChecks++;
            if (!Double.isFinite(evaluate(start,goal,id,out))) continue;
            if (mouse!=null) {
                Aim sequence=mouse.get();
                sequence.turn(first);
                if (second!=null) sequence.turn(second);
                if (!Double.isFinite(evaluate(start,goal,id,out,sequence))) continue;
            }
            if ((!diagonalSprint && out.diagonalLaunch()) || out.length+(second==null ? 1:2)>HORIZON) continue;
            if (goal.gap!=null && !margin(start,out)) continue;
            out.rank=rank;
            if (second!=null) out.prepend(mid,second,c);
            out.prepend(b,first,a);
            return true;
        }
        return false;
    }

    private Keys step(Body b,Target goal,Keys request,Aim aim) {
        Keys k=aim==null ? request : new Keys(request.forward(),request.left(),false,request.sprint(),false,
                aim.turn(request),0);
        double x=b.x,y=b.y,z=b.z;
        sim.reset(b);
        if (!k.sprint()) b.sprint=false;
        sim.step(k);
        if (!b.ground || b.y!=y || b.horizontal || b.water || b.lava
                || b.climbing || !corridor(x,y,z,b,y,goal)) return null;
        return k;
    }

    /** Recheck effective mouse quantization and the remaining flight every tick. */
    public boolean safe(Body actual, Plan plan, int at, Keys effective, float cameraYaw, double lastFloor) {
        Body b=actual.copy();
        sim.reset(b);
        double apex=b.y+b.fallDistance;
        int end=plan.length+releaseTicks(plan.target);
        for (int i=at;i<end;i++) {
            Keys k=i==at ? effective : i<plan.length ? plan.inputs[i] : Keys.NONE;
            if (plan.target.gap!=null && i==plan.approach() && !takeoff(b,plan.target)) return false;
            double x=b.x,y=b.y,z=b.z;
            if (!k.sprint()) b.sprint=false;
            sim.step(k,cameraYaw);
            apex=Math.max(apex,b.y);
            if (plan.target.runout && i<=plan.approach() && !b.sprint) return false;
            if (b.horizontal || b.water || b.lava || b.climbing || !b.safeFall(apex-b.y,i-at+1)
                    || !corridor(x,y,z,b,i<plan.length?lastFloor:plan.target.y,plan.target)) return false;
            if (plan.setupHop() && i>=plan.firstJump() && i<plan.approach()-1) {
                if (b.ground || b.vertical || b.y<=lastFloor) return false;
            } else if (i<plan.approach()) {
                if (!b.ground || Math.abs(b.y-lastFloor)>0.1251) return false;
            } else if (i<plan.length-1) {
                if (b.ground || b.y<lastFloor-1.12) return false;
            } else {
                // Only the impact tick must hit the planned lip. After that,
                // recheck the actual footprint all the way to a safe stop.
                if (!b.ground || b.vy>0 || Math.abs(b.y-plan.target.y)>0.025
                        || i==plan.length-1 && !touchdown(x,z,plan.target)
                        || !onBlock(b,plan.target,plan.x[0],plan.y[0],plan.z[0])) return false;
                if (b.vx*b.vx+b.vz*b.vz<9e-6) return validLanding(b,plan.target);
            }
        }
        return false;
    }
}
