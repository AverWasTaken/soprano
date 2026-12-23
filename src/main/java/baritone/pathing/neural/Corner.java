/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.function.Supplier;
import static baritone.pathing.neural.Material.*;

/**
 * Steer around an inside wall on level ground or between two ledges.
 * On a diagonal the trailing edge can still be on the first ledge as
 * the leading edge reaches the second. On continuous ground the same
 * footprint can catch a wall before the center enters a passage.
 * Commit only after checking the whole turn and stop.
 */
public final class Corner {
    public static final int SCHEMA=44, INPUTS=25, ACTIONS=128;
    private static final double INVALID=Double.POSITIVE_INFINITY;
    // a sprint hop covers about four and a half blocks
    private static final int HOP_LOOK=6;
    private final MotionWorld world;
    private final MotionSim sim;
    private final MotionGuard guard;
    private final float[] inputs=new float[INPUTS],ranks=new float[ACTIONS];

    public Corner(MotionWorld world,Guide original) {
        this.world=world;
        this.sim=new MotionSim(world);
        this.guard=new MotionGuard(world,false,original);
    }

    // U points from the start towards the opening, V from there to the landing.
    public record Turn(double x,double z,int ux,int uz,int vx,int vz,boolean ice,boolean supported,Flight.Target target) {
        double u(Body b) { return (b.x-x)*ux+(b.z-z)*uz; }
        double v(Body b) { return (b.x-x)*vx+(b.z-z)*vz; }
        double du(Body b) { return b.vx*ux+b.vz*uz; }
        double dv(Body b) { return b.vx*vx+b.vz*vz; }
    }

    private boolean open(int x,int y,int z) {
        for (int h=y-1;h<=y+1;h++) if (!world.at(x,h,z).clearFeet()) return false;
        // A dry lower shelf leaves the same clearance as open air. A turn
        // must still carry the player across without dropping onto it.
        Material below=world.at(x,y-2,z);
        return below.clearFeet() || below==STONE;
    }

    private static boolean block(Material m) {
        return m==STONE || m==ICE || m==PACKED_ICE || m==BLUE_ICE;
    }

    private boolean ledge(int x,int y,int z) {
        return block(world.at(x,y-1,z)) && world.at(x,y,z).clearFeet() && world.at(x,y+1,z)==AIR;
    }

    static boolean vineFloor(MotionWorld world,double x,double y,double z) {
        int i=(int)Math.floor(x),j=(int)y,k=(int)Math.floor(z);
        if (y!=j || world.at(i,j,k)!=VINE || world.at(i,j-1,k)!=STONE) return false;
        Material head=world.at(i,j+1,k);
        return head==AIR || head==VINE;
    }

    // Only the inside of a verified, level turn may cross a vine. Keep
    // the real velocity cap in MotionSim and never use it as support.
    public boolean crossingVine(Body b,Turn t) {
        return t!=null && t.supported && b.ground && b.y==t.target.y() && !b.horizontal
                && Math.abs(t.u(b)-1)<.5 && Math.abs(t.v(b))<.5 && vineFloor(world,b.x,b.y,b.z);
    }

    // A sprint hop can leave the player in the air until the opening
    // has already passed. Keep a grounded approach to a confined bend.
    public boolean approach(Body b,Guide route) {
        if (!b.ground || b.water || b.climbing || b.y!=Math.floor(b.y)) return false;
        for (int i=route.index()+1;i<=Math.min(route.index()+5,route.last()-1);i++) {
            if (route.y(i)!=b.y || route.shallow(i)) return false;
            double dx=route.x(i)-route.x(i-1),dz=route.z(i)-route.z(i-1);
            if (Math.abs(dx)+Math.abs(dz)!=1) return false;
            double x=route.x(i),z=route.z(i);
            if (Math.hypot(x-b.x,z-b.z)>4.65) return false;
            double vx=route.x(i+1)-x,vz=route.z(i+1)-z;
            if (Math.abs(vx)+Math.abs(vz)!=1 || dx*vx+dz*vz!=0 || route.y(i+1)!=b.y) continue;
            int px=(int)Math.floor(x),pz=(int)Math.floor(z),y=(int)b.y;
            if (!blocked(px-(int)dx+(int)vx,y,pz-(int)dz+(int)vz)) continue;
            return dry(px,y,pz) && blocked(px+(int)dx,y,pz+(int)dz) || vineFloor(world,x,b.y,z);
        }
        return false;
    }

    // Next to the inside block of a bend a hop gains nothing over running.
    // It only takes away the traction we need to get around. Wait until the
    // trailing side is past that block. A straight wall is not a bend, and
    // steps and gaps have to jump here no matter what.
    public boolean rubbing(Body b,Guide advice,int index) {
        return b.ground && !b.water && !b.climbing && rubs(b,b.y,advice,index-2,index+2);
    }

    // The takeoff can be clear of the block and the arc still go right past
    // it, or over it when it's one high. Fly the hop first. A step up right
    // ahead still gets its jump, one further out can wait for us to land.
    public boolean hopsBeside(Body actual,Keys hop,Guide advice,int index,float cameraYaw) {
        if (!actual.ground || actual.water || actual.climbing) return false;
        int end=beforeJump(actual,advice,index);
        if (end<Math.min(advice.last(),index+2)) return false;
        // most hops aren't near a bend at all, so ask that before flying anything
        if (!rubs(null,actual.y,advice,index-2,end)) return false;
        Body b=actual.copy();
        sim.reset(b);
        Keys carry=new Keys(hop.forward(),hop.left(),false,hop.sprint(),false,hop.yaw(),0);
        for (int t=0;t<20;t++) {
            if (rubs(b,actual.y,advice,index-2,end)) return true;
            if (t>0 && b.ground) return false;
            if (!hop.sprint()) b.sprint=false;
            sim.step(t==0 ? hop : carry,cameraYaw);
        }
        return false;
    }

    // Sprinting off a hill is optional too. That jump lands on the lower
    // ground, so it never counts as a level hop.
    public boolean dropsBeside(Body b,Flight.Target t,Guide advice,int index,float cameraYaw) {
        return !t.precise() && t.runout() && t.y()<b.y && hopsBeside(b,new Keys(1,0,true,b.canSprint(),false,
                Frame.angle(t.x()-b.x,t.z()-b.z,0,1),0),advice,index,cameraYaw);
    }

    // the last node we can run to before a gap or a step that has to be jumped
    private static int beforeJump(Body b,Guide advice,int index) {
        int end=Math.min(advice.last(),index+HOP_LOOK);
        for (int i=index+1;i<=end;i++) {
            boolean gap=Math.hypot(advice.x(i)-advice.x(i-1),advice.z(i)-advice.z(i-1))>1.5;
            if (gap || advice.y(i)>b.y+b.step) return i-1;
        }
        return end;
    }

    // without a body this only asks if there is a bend at all
    private boolean rubs(Body b,double feet,Guide advice,int from,int to) {
        for (int p=Math.max(1,from);p<=Math.min(advice.last(),to);p++) {
            if (bend(b,feet,advice,p)) return true;
        }
        return false;
    }

    private boolean bend(Body b,double feet,Guide advice,int p) {
        // paths, carpets and slabs still count as level, nobody jumps for those
        if (Math.abs(advice.y(p-1)-feet)>.6 || Math.abs(advice.y(p)-feet)>.6 || advice.shallow(p)) return false;
        double x=advice.x(p-1),z=advice.z(p-1),dx=advice.x(p)-x,dz=advice.z(p)-z;
        double vx=dx,vz=dz;
        if (p<advice.last()) {
            if (advice.y(p+1)>feet+.6 || advice.shallow(p+1)) return false;
            vx=advice.x(p+1)-advice.x(p);
            vz=advice.z(p+1)-advice.z(p);
        }
        int y=cell(advice.y(p-1));
        // the same two cells a diagonal paints purple
        if (Math.abs(dx)==1 && Math.abs(dz)==1) return beside(b,x+dx,y,z,vx,vz) || beside(b,x,y,z+dz,vx,vz);
        return Math.abs(dx)+Math.abs(dz)==1 && Math.abs(vx)+Math.abs(vz)==1 && dx*vx+dz*vz==0
                && beside(b,x+vx,y,z+vz,vx,vz);
    }

    // the path's feet cell. a slab or a dirt path is under it, a carpet is in it
    static int cell(double feet) {
        return (int)Math.ceil(feet-.13);
    }

    // .8 is half a block plus half a player. V points out of the bend.
    private boolean beside(Body b,double x,int y,double z,double vx,double vz) {
        if (b!=null) {
            double dx=b.x-x,dz=b.z-z;
            if (Math.max(Math.abs(dx),Math.abs(dz))>=1.25 || Math.max(dx*vx,dz*vz)>=.8) return false;
        }
        return blocked((int)Math.floor(x),y,(int)Math.floor(z));
    }

    private boolean blocked(int x,int y,int z) {
        return block(world.at(x,y,z)) || block(world.at(x,y+1,z));
    }

    public Turn next(Body b,Guide route) {
        Turn gap=overDrop(b,route);
        if (gap!=null || !b.ground || b.water || b.climbing || b.vy>0 || b.crouch || b.height!=1.8f
                || b.y!=Math.floor(b.y)) return gap;
        // The route cursor can already be inside the next cell while
        // the side of the player is still on the wrong side of the wall.
        int i=route.index();
        for (int p=Math.max(1,i);p<=i+1 && p<route.last();p++) {
            Turn turn=inside(b,route,p);
            if (turn!=null) return turn;
        }
        return null;
    }

    // A diagonal or a straight run turns into a corridor. Use the support
    // opposite the inside wall as the origin even when A* skipped it.
    private Turn inside(Body b,Guide route,int p) {
        if (route.y(p-1)!=b.y || route.y(p)!=b.y || route.y(p+1)!=b.y
                || route.shallow(p) || route.shallow(p+1)) return null;
        double x=route.x(p),z=route.z(p);
        if (x!=Math.floor(x)+.5 || z!=Math.floor(z)+.5) return null;
        double vx=route.x(p+1)-x,vz=route.z(p+1)-z;
        if (!(vx==0 && Math.abs(vz)==1 || vz==0 && Math.abs(vx)==1)) return null;
        double dx=x-route.x(p-1),dz=z-route.z(p-1);
        double ux=vx==0 ? dx : 0, uz=vz==0 ? dz : 0;
        double entry=dx*vx+dz*vz;
        if (Math.abs(ux)+Math.abs(uz)!=1 || entry!=0 && entry!=1) return null;
        double u=(b.x-x)*ux+(b.z-z)*uz+1,v=(b.x-x)*vx+(b.z-z)*vz;
        if (u<-.55 || u>=.8 || v<-.58 || v>.20) return null;
        int px=(int)Math.floor(x),pz=(int)Math.floor(z),h=(int)b.y;
        int sx=px-(int)ux,sz=pz-(int)uz,tx=px+(int)vx,tz=pz+(int)vz;
        if (!blocked(sx+(int)vx,h,sz+(int)vz) || !dry(sx,h,sz)
                || !(dry(px,h,pz) || vineFloor(world,x,b.y,z)) || !dry(tx,h,tz)) return null;
        return new Turn(x-ux,z-uz,(int)ux,(int)uz,(int)vx,(int)vz,false,true,
                Flight.Target.of(route,p+1,true,world));
    }

    private boolean dry(int x,int y,int z) {
        return world.at(x,y-1,z)==STONE && ledge(x,y,z);
    }

    private Turn overDrop(Body b,Guide route) {
        int i=route.index();
        // RacingLine inserts a steering point at the open side of a bend.
        // Compare the actual supports on either side of that point. A
        // one-block hurdle with a jump target stays with Flight.
        int next=i+1;
        if (next>route.last()) return null;
        if (route.corner(next)) next++;
        if (next>route.last() || route.shallow(next) || !b.ground || b.vy>0 || b.water || b.climbing
                || b.crouch || b.height!=1.8f || b.y!=route.y(i)
                || b.y!=route.y(next) && b.y-1!=route.y(next)
                || b.y!=Math.floor(b.y)) return null;
        double dx=route.x(next)-route.x(i),dz=route.z(next)-route.z(i);
        if (Math.abs(dx)!=1 || Math.abs(dz)!=1) return null;
        int x=(int)Math.floor(route.x(i)),z=(int)Math.floor(route.z(i)),y=(int)b.y;
        int tx=x+(int)dx,tz=z+(int)dz;
        int landing=(int)route.y(next);
        if (route.x(i)!=x+0.5 || route.z(i)!=z+0.5 || !ledge(x,y,z) || !dry(tx,landing,tz)
                || landing<y && (world.at(x,y-1,z)!=STONE || world.at(tx,y+1,tz)!=AIR)) return null;
        boolean firstX=open(tx,y,z) && block(world.at(x,y,tz));
        if (!firstX && !(open(x,y,tz) && block(world.at(tx,y,z)))) return null;
        Turn turn=new Turn(x+0.5,z+0.5,firstX?(int)dx:0,firstX?0:(int)dz,firstX?0:(int)dx,firstX?(int)dz:0,
                world.at(x,y-1,z).friction()>0.8, false,Flight.Target.of(route,next,true,world));
        return turn.u(b)>=-0.55 && turn.u(b)<0.8 && turn.v(b)>=-0.55 && turn.v(b)<=0.201 ? turn:null;
    }

    public float[] observe(Body b,Turn t) {
        double u=t.u(b),v=t.v(b),du=t.du(b),dv=t.dv(b);
        double a=t.target.nextX()-t.target.x(),c=t.target.nextZ()-t.target.z();
        float[] f=inputs;
        f[0]=(float)(u*2); f[1]=(float)(v*3);
        f[2]=(float)(du*6); f[3]=(float)(dv*6);
        f[4]=(float)(b.walkSpeed*10-1);
        f[5]=b.canSprint()?1:0;
        f[6]=b.previousForward?1:0;
        f[7]=b.sprintTriggerTime>1?1:0;
        f[8]=(float)(a*t.ux+c*t.uz); f[9]=(float)(a*t.vx+c*t.vz);
        f[10]=(float)(t.target.nextY()-b.y);
        f[11]=t.target.terminal()?1:0;
        f[12]=(float)((0.8-u)/b.speed(b.canSprint())/10);
        f[13]=(float)((0.2-v)/b.speed(b.canSprint())/5);
        f[14]=(float)(u+2*du); f[15]=(float)(v+2*dv);
        f[16]=(float)(Math.hypot(du,dv)*5);
        f[17]=(float)(Math.atan2(0.15-v,0.8-u)/Math.PI);
        int x=(int)Math.floor(t.x),y=(int)b.y,z=(int)Math.floor(t.z);
        f[18]=ledge(x-t.ux,y,z-t.uz)?1:0;
        f[19]=ledge(x-t.vx,y,z-t.vz)?1:0;
        f[20]=ledge(x+t.ux-t.vx,y,z+t.uz-t.vz)?1:0;
        f[21]=ledge(x+2*t.ux+t.vx,y,z+2*t.uz+t.vz)?1:0;
        f[22]=ledge(x+t.ux+2*t.vx,y,z+t.uz+2*t.vz)?1:0;
        f[23]=b.sprint?1:0;
        // Negative means the turn has continuous support. Otherwise
        // retain the ledge observation, including positive ice friction.
        f[24]=t.supported ? -1 : t.ice ? (world.at(x,y-1,z).friction()-0.6f)*2.5f : 0;
        return f;
    }

    private static Keys keys(Body b,Turn t,int id,boolean pivot) {
        int mode=id/32, profile=(id/4)%8;
        boolean sprint=b.canSprint() && (mode==0 || mode==1 && !pivot || mode==2 && pivot);
        double u=t.u(b),v=t.v(b);
        double du=t.du(b),dv=t.dv(b);
        double side=0.19-profile*0.032;
        double exitLead=1.1+0.55*(id%4);
        double x=pivot ? 1-u-du*exitLead : 0.85-u-0.85*du;
        double z=pivot ? 1-v-dv*exitLead : side-v-1.75*dv;
        if (!pivot) x=Math.max(x,0.13);
        // Ice has poor traction. Choose a target velocity on approach
        // and cancel lateral slide before the wall. Once the landing is
        // under the player, normal ground steering works again.
        if (t.ice && mode!=0 && (!pivot || v<=0.24)) {
            double pace=(mode==3?0.047:0.077)+0.021*(profile/2);
            double lateral=(mode==3?0.195:0.193)-0.033*(profile%2);
            double a=(pivot ? 0.98:0.835)-u,c=(pivot ? 0.97:lateral)-v;
            double factor=pace/Math.max(0.138,Math.hypot(a,c));
            x=a*factor-du;
            z=c*factor-dv;
            if (!pivot && v<.11 && Math.abs(c)>0.048 && u>0.4) x-=Math.min(0.1,0.5*Math.abs(c));
        } else if (pivot && z<0.05 && Math.abs(x)<0.14) return Keys.NONE;
        if (t.ice && mode!=0) sprint=b.canSprint() && (mode!=2 || pivot);
        return new Keys(1,0,false,sprint,false,Frame.angle(x*t.ux+z*t.vx,x*t.uz+z*t.vz,t.ux,t.uz),0);
    }

    private boolean clear(double x,double y,double z,Body b,double start,double landing,Turn turn) {
        // A descending diagonal can pass above the lower outside shoulder.
        // Check down to the actual landing, never accept a lower touchdown.
        return !b.horizontal && !b.water && !b.lava && (!b.climbing || crossingVine(b,turn))
                && b.y>=landing-0.09 && b.y<=start+1e-5
                && guard.clear(x,y,z,b,landing);
    }

    private static boolean inside(Flight.Target g,Body b,double margin) {
        return b.ground && b.y==g.y() && Math.max(Math.abs(b.x-g.x()),Math.abs(b.z-g.z()))<margin;
    }

    // Also replay the coast after the final press. Releasing the controller
    // for a pause or a block interaction must leave both feet on the exit.
    private boolean stops(Body b,Flight.Target g,float cameraYaw) {
        if (!inside(g,b,0.455)) return false;
        for (int j=0;j<20;j++) {
            double x=b.x,y=b.y,z=b.z;
            b.sprint=false;
            sim.step(Keys.NONE,cameraYaw);
            if (!inside(g,b,0.47) || !clear(x,y,z,b,g.y(),g.y(),null)) return false;
            if (b.vx*b.vx+b.vz*b.vz<9e-6) return inside(g,b,0.355);
        }
        return false;
    }

    public double evaluate(Body actual,Turn t,int id,Flight.Plan out) {
        return evaluate(actual,t,id,out,null);
    }

    private double evaluate(Body actual,Turn t,int id,Flight.Plan out,Flight.Aim mouse) {
        Body b=actual.copy();
        sim.reset(b);
        boolean pivot=false;
        double turns=0;
        double clearance=.14;
        float aim=Frame.angle(t.ux,t.uz,0,1);
        for (int j=0;j<(t.ice?26:20);j++) {
            double u=t.u(b),v=t.v(b);
            pivot |= u+Math.max(0,t.du(b))*(0.7+0.28*(id%4))>=0.805;
            Keys k=keys(b,t,id,pivot);
            if (out!=null) {
                k=out.record(j,k,mouse);
                out.x[j]=b.x; out.y[j]=b.y; out.z[j]=b.z;
            }
            if (k.forward()!=0) {
                double diff=Math.abs(Math.IEEEremainder(aim-k.yaw(),360));
                turns+=diff*diff;
                aim=k.yaw();
            }
            if (!k.sprint()) b.sprint=false;
            double x=b.x,y=b.y,z=b.z;
            sim.step(k);
            if (!clear(x,y,z,b,actual.y,t.target.y(),t) || t.u(b)>1.48 || t.v(b)>1.46
                    || (t.u(b)<u-0.12 && !pivot) || t.v(b)<v-0.17) return INVALID;
            // In turn coordinates the inside wall ends at u=.5 and starts
            // at v=.5. Account for the .3 half-width throughout the stride,
            // including the axis that vanilla moves first around the corner.
            if (t.supported) {
                double gap=Math.max(t.u(b)-.8,.2-t.v(b));
                double elbow=Math.abs(t.du(b))>=Math.abs(t.dv(b))
                        ? Math.max(t.u(b)-.8,.2-v) : Math.max(u-.8,.2-t.v(b));
                clearance=Math.min(clearance,Math.min(gap,elbow));
            }
            if (!pivot || t.v(b)<0.61 || !inside(t.target,b,0.42)) continue;
            if (out!=null) {
                out.length=j+1; out.id=id; out.target=t.target; out.sprintJump=false;
                out.x[j+1]=b.x; out.y[j+1]=b.y; out.z[j+1]=b.z;
            }
            double speed=Math.hypot(b.vx,b.vz);
            double forward=b.vx*(t.target.nextX()-b.x)+b.vz*(t.target.nextZ()-b.z);
            if (!stops(b,t.target,aim)) return INVALID;
            return j+1+0.00005*turns+1.8*t.target.distance(b)+10*(.14-Math.max(0,clearance))
                    +(t.target.terminal()?speed*5:-Math.min(0.18,forward)*6);
        }
        return INVALID;
    }

    public boolean choose(Body b,Turn t,float[] scores,Flight.Plan out) {
        return choose(b,t,scores,out,null);
    }

    public boolean choose(Body b,Turn t,float[] scores,Flight.Plan out,Supplier<Flight.Aim> mouse) {
        System.arraycopy(scores,0,ranks,0,ACTIONS);
        if (t.supported && !t.target.terminal() && b.canSprint() && b.sprint && !b.climbing) {
            // Compare the model's sprinting turns while we still have room
            // to steer out. Keep tight lines available in a narrow passage.
            int best=-1;
            double cost=INVALID;
            for (int i=0;i<32;i++) {
                if (!Float.isFinite(scores[i])) continue;
                double c=evaluate(b,t,i,null);
                if (c<cost || c==cost && best>=0 && scores[i]>scores[best]) {
                    best=i;
                    cost=c;
                }
            }
            if (best>=0) ranks[best]=Float.MAX_VALUE;
        }
        for (int rank=0;rank<ACTIONS;rank++) {
            int id=-1;
            for (int i=0;i<ranks.length;i++) {
                if (Float.isFinite(ranks[i]) && (id<0 || ranks[i]>ranks[id])) id=i;
            }
            if (id<0) break;
            ranks[id]=Float.NEGATIVE_INFINITY;
            if (Double.isFinite(evaluate(b,t,id,out))
                    && (mouse==null || Double.isFinite(evaluate(b,t,id,out,mouse.get())))) {
                out.rank=rank;
                return true;
            }
        }
        out.length=0;
        return false;
    }

    public boolean safe(Body actual,Turn turn,Flight.Plan plan,int at,Keys effective,float cameraYaw) {
        int sx=(int)Math.floor(turn.x),sz=(int)Math.floor(turn.z),h=(int)plan.y[0];
        int px=sx+turn.ux,pz=sz+turn.uz;
        if (!dry(px+turn.vx,(int)turn.target.y(),pz+turn.vz)) return false;
        if (turn.supported ? !dry(px,h,pz) && !vineFloor(world,px,h,pz) : !open(px,h,pz)) return false;
        Body b=actual.copy();
        sim.reset(b);
        double floor=plan.target.y();
        for (int i=at;i<plan.length;i++) {
            Keys k=i==at?effective:plan.inputs[i];
            if (!k.sprint()) b.sprint=false;
            double x=b.x,y=b.y,z=b.z;
            sim.step(k,cameraYaw);
            if (!clear(x,y,z,b,h,floor,turn)) return false;
        }
        return stops(b,plan.target,cameraYaw);
    }
}
