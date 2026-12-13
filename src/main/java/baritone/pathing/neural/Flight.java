/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.Arrays;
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
    private static final double INF=Double.POSITIVE_INFINITY;
    private final MotionWorld world;
    private final MotionSim sim;
    private final MotionGuard guard;
    private final float[] observation=new float[INPUTS];
    private final float[] ranks=new float[ACTIONS];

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
        if (footing==Material.SLIME || footing==Material.HONEY || footing.friction()>0.8) return false;
        for (int i=route.index()+1;i<=Math.min(route.last(),route.index()+6);i++) {
            double x=route.x(i),y=route.y(i),z=route.z(i);
            double d=Math.hypot(x-b.x,z-b.z);
            if (d>5) break;
            double span=Math.hypot(x-route.x(i-1),z-route.z(i-1));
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
                if (!route.shallow(i) && !parkour || !b.canSprint() || surface==Material.SLIME
                        || surface==Material.HONEY || surface.friction()>0.8 || Math.abs(b.y-route.y(i-1))>0.1
                        || Math.hypot(b.x-route.x(i-1),b.z-route.z(i-1))>1.1) return false;
                return accept.test(Target.of(route,i,!route.shallow(i),world));
            }
            if (y<b.y-0.51) return false;
            if (y<=b.y+b.step+0.001 || surface==Material.STAIRS) continue;
            // A full block above a village path is 1 + 1/16 higher.
            if (y>b.y+1.063 || surface!=Material.STONE || d>(b.canSprint()?3.2:2.05)) return false;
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
            // A long runout is useful only if the launch clears the front face.
            // Close to the lip, also let the model aim at the nearer cells with
            // a smaller impulse. Otherwise an impossible far target leaves the
            // ground actor trying a full sprint jump straight into the step.
            for (int choice=target;choice>=i;choice--) {
                if (accept.test(Target.of(route,choice,false,world))) return true;
            }
            return false;
        }
        return false;
    }

    /** A single landing. The following waypoint only sets the desired exit momentum. */
    public record Target(double x, double y, double z, double nextX, double nextY, double nextZ,
                         boolean precise, Material surface) {
        public static Target of(Guide guide, int i, boolean precise, MotionWorld world) {
            int next=Math.min(guide.last(),i+1);
            double x=guide.x(i), y=guide.y(i), z=guide.z(i);
            return new Target(x,y,z,guide.x(next),guide.y(next),guide.z(next),precise,floorAt(world,x,y,z));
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

    public static final class Plan {
        public final Keys[] inputs=new Keys[HORIZON];
        public final double[] x=new double[HORIZON+1],y=new double[HORIZON+1],z=new double[HORIZON+1];
        public int length,id,rank;
        public boolean sprintJump;
        public double cost;
        public Target target;
        private void point(int i, Body b) {
            x[i]=b.x;
            y[i]=b.y;
            z[i]=b.z;
        }
        public double difference(int i, Body b) {
            double dx=b.x-x[i], dy=b.y-y[i], dz=b.z-z[i];
            return Math.sqrt(dx*dx+dy*dy+dz*dz);
        }
        public int approach() { return Flight.approach(id); }
    }

    public static int approach(int id) {
        int a=id/32;
        return switch(a) {
            case 4,5 -> 1;
            case 6 -> 6;
            case 7 -> 9;
            default -> a;
        };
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
        a[8]=t.precise ? 1 : 0;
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
            a[i++]=world.at((int)Math.floor(x),(int)Math.floor(b.y+2.01),(int)Math.floor(z))==AIR ? 0 : 1;
        }
        return a;
    }

    // Predict the height crossing to time air steering. Collision and the
    // actual landing are still determined by MotionSim, including ceilings.
    private static int airtime(Body b, double height, Material floor) {
        double y=0, v=b.jumpPower(floor);
        for (int i=1;i<=HORIZON;i++) {
            y+=v;
            if (v<0 && y<=height+1e-7) return i;
            v=(v-(v<=0 && b.slowFall ? Math.min(b.gravity,0.01) : b.gravity))*b.airDrag(0.98f);
        }
        return HORIZON;
    }

    private static Keys keys(Body b, Target t, int id, int offset, int flight, double ux, double uz) {
        boolean sprint=b.canSprint();
        double ahead=t.x-b.x, across=t.z-b.z;
        double distance=ahead*ux+across*uz;
        double cross=ahead*uz-across*ux, lateral=b.vx*uz-b.vz*ux;
        double side=cross-Math.min(5,Math.max(1,flight))*lateral;
        float yaw=Frame.angle(ux*Math.max(0.25,distance)+uz*side,uz*Math.max(0.25,distance)-ux*side,ux,uz);
        if (offset<0) {
            if (id/32==4) return Keys.NONE;
            if (id/32==5) return new Keys(-1,0,false,false,false,yaw,0);
            return new Keys(1,0,false,sprint,false,yaw,0);
        }
        if (offset==0) {
            int start=(id/8)%4;
            return new Keys(start<2 ? 1 : start==2 ? 0 : -1,0,true,start==0 && sprint,false,yaw,0);
        }
        int style=id%8;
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
        if (!target.precise) return guard.floorNear(b.x,b.z,support);
        // A committed parkour edge can cross open air. Check the layer
        // below a tall support as well, even above the apex of the jump.
        double base=Math.min(target.y,support);
        if (base-Math.floor(base)>0.49 || base<support) {
            return guard.clear(x,y,z,b,Math.floor(base));
        }
        return true;
    }

    public double evaluate(Body actual, Target goal, int id, Plan save) {
        double d=goal.distance(actual);
        if (!actual.ground || d<0.05 || d>5 || actual.vy>0 || id<0 || id>=ACTIONS) return INF;
        int lead=approach(id);
        double ux=(goal.x-actual.x)/d, uz=(goal.z-actual.z)/d;
        Body b=actual.copy();
        sim.reset(b);
        int duration=12;
        double floor=b.y, apex=b.y, smooth=0;
        float lastYaw=Frame.angle(ux,uz,0,1);
        if (save!=null) save.sprintJump=false;
        if (save!=null) save.point(0,b);
        for (int t=0;t<HORIZON;t++) {
            if (t==lead) duration=airtime(b,goal.y-b.y,floorAt(world,b.x,b.y,b.z));
            Keys k=keys(b,goal,id,t-lead,duration,ux,uz);
            if (save!=null) save.inputs[t]=k;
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
            if (b.horizontal || b.water || b.lava || b.climbing || b.y<floor-1.12 || !b.safeFall(apex-b.y,t+1)
                    || !corridor(x,y,z,b,floor,goal)) return INF;
            if (t<lead) {
                if (!b.ground || Math.abs(b.y-floor)>0.1251) return INF;
                continue;
            }
            if (t==lead && (b.ground || b.y<=floor)) return INF;
            if (k.forward()<0) smooth+=0.014;
            if (!b.ground) continue;
            if (b.vy>0 || Math.abs(b.y-goal.y)>0.025 || !validLanding(b,goal)) return INF;
            double xTouch=b.x, zTouch=b.z, speed=Math.hypot(b.vx,b.vz);
            double touchError=goal.distance(b);
            // A jump must also survive a pause or a delayed next decision.
            // Releasing the controls cannot slide off the post or into a wall.
            for (int j=0;j<24;j++) {
                x=b.x; y=b.y; z=b.z;
                b.sprint=false;
                sim.step(Keys.NONE);
                if (!b.ground || b.horizontal || Math.abs(b.y-goal.y)>0.025 || b.water || b.lava || b.climbing
                        || !guard.clear(x,y,z,b,goal.y,goal.precise)) return INF;
                if (b.vx*b.vx+b.vz*b.vz<9e-6) break;
                if (j==23) return INF;
            }
            if (!validLanding(b,goal)) return INF;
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
                save.length=t+1;
                save.target=goal;
                save.cost=cost;
            }
            return cost;
        }
        return INF;
    }

    private static boolean validLanding(Body b, Target g) {
        double margin=switch(g.surface) {
            case PANE -> 0.235;
            case FENCE -> 0.28;
            case WALL -> 0.33;
            default -> g.terminal() ? 0.315 : g.precise ? 0.39 : 0.465;
        };
        return Math.max(Math.abs(g.x-b.x),Math.abs(g.z-b.z))<=margin;
    }

    /** Rank by the network, not by the oracle costs used to train it. */
    public boolean choose(Body b, Target target, float[] scores, boolean diagonalSprint, Plan out) {
        System.arraycopy(scores,0,ranks,0,ACTIONS);
        out.length=0;
        for (int rank=0;rank<ACTIONS;rank++) {
            int id=-1;
            float best=Float.NEGATIVE_INFINITY;
            for (int i=0;i<ranks.length;i++) {
                if (ranks[i]>best) {
                    id=i;
                    best=ranks[i];
                }
            }
            if (id<0) break;
            ranks[id]=Float.NEGATIVE_INFINITY;
            if (!Double.isFinite(evaluate(b,target,id,out))) continue;
            Keys jump=out.inputs[out.approach()];
            if (!diagonalSprint && out.sprintJump && Math.abs(Math.IEEEremainder(jump.yaw(),90))>10) continue;
            out.rank=rank;
            return true;
        }
        out.length=0;
        return false;
    }

    /** Recheck effective mouse quantization and the remaining flight every tick. */
    public boolean safe(Body actual, Plan plan, int at, Keys effective, float cameraYaw, double lastFloor) {
        Body b=actual.copy();
        sim.reset(b);
        double apex=b.y+b.fallDistance;
        for (int i=at;i<plan.length+24;i++) {
            Keys k=i==at ? effective : i<plan.length ? plan.inputs[i] : Keys.NONE;
            double x=b.x,y=b.y,z=b.z;
            if (!k.sprint()) b.sprint=false;
            sim.step(k,cameraYaw);
            apex=Math.max(apex,b.y);
            if (b.horizontal || b.water || b.lava || b.climbing || !b.safeFall(apex-b.y,i-at+1)
                    || !corridor(x,y,z,b,i<plan.length?lastFloor:plan.target.y,plan.target)) return false;
            if (i<plan.approach()) {
                if (!b.ground || Math.abs(b.y-lastFloor)>0.1251) return false;
            } else if (i<plan.length-1) {
                if (b.ground || b.y<lastFloor-1.12) return false;
            } else {
                if (!b.ground || b.vy>0 || Math.abs(b.y-plan.target.y)>0.025 || !validLanding(b,plan.target)) return false;
                if (b.vx*b.vx+b.vz*b.vz<9e-6) return true;
            }
        }
        return false;
    }
}
