/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.function.Supplier;

import static baritone.pathing.neural.Material.*;

/**
 * A neo is a jump around a wall. Run out to one side of the starting
 * block, turn in the air, land and bring the whole body back onto a ledge.
 * The network chooses the run-up and the timing of both changes of direction.
 */
public final class Neo {
    public static final int SCHEMA=45, INPUTS=32, ACTIONS=512;
    private static final double INVALID=Double.POSITIVE_INFINITY;
    private final MotionWorld world;
    private final MotionSim sim;
    private final MotionGuard guard;
    private final float[] inputs=new float[INPUTS], ranks=new float[ACTIONS];
    private final Keys[] requested=new Keys[Flight.HORIZON];

    /** A fresh copy of the live aim processor for one candidate. */
    @FunctionalInterface
    public interface Aim {
        float turn(float yaw);
    }

    // The player requests this direction. The verified plan and preview
    // contain the resulting mouse steps, including future aim offsets.
    public Keys requested(int tick) { return requested[tick]; }

    public Neo(MotionWorld world,Guide original) {
        this.world=world;
        sim=new MotionSim(world);
        guard=new MotionGuard(world,false,original);
    }

    // Local U runs along the wall. V points away from the wall over air.
    public record Edge(int x,int y,int z,int ux,int uz,int vx,int vz,int span,Flight.Target goal) {
        double u(Body b) { return (b.x-x-.5)*ux+(b.z-z-.5)*uz; }
        double v(Body b) { return (b.x-x-.5)*vx+(b.z-z-.5)*vz; }
        double du(Body b) { return b.vx*ux+b.vz*uz; }
        double dv(Body b) { return b.vx*vx+b.vz*vz; }
        double margin(Body b) { return Math.max(v(b)-.8,Math.max(.2-u(b),u(b)-span+.2)); }
    }

    private Material cell(Edge e,int u,int h,int v) {
        return world.at(e.x+e.ux*u+e.vx*v,e.y+h,e.z+e.uz*u+e.vz*v);
    }

    private boolean clear(Edge e) {
        if (cell(e,0,-1,0)!=STONE || cell(e,e.span,-1,0)!=STONE) return false;
        for (int i=0;i<=e.span;i++) {
            boolean wall=i>0 && i<e.span;
            if (wall && (cell(e,i,0,0)!=STONE || cell(e,i,1,0)!=STONE || cell(e,i,-1,1)!=AIR)) return false;
            for (int h=0;h<=3;h++) {
                if (cell(e,i,h,1)!=AIR || !wall && cell(e,i,h,0)!=AIR) return false;
            }
            for (int h=-2;h<=-1;h++) if (!MotionGuard.dry(cell(e,i,h,1))) return false;
        }
        return true;
    }

    public Edge next(Body b,Guide line,boolean otherSide) {
        if (!b.ground || b.vy>0 || b.water || b.climbing || b.crouch || b.height!=1.8f || !b.canSprint()
                || b.jumpBoost!=0 || b.slowFall || b.jumpStrength!=.42f || b.gravity!=.08 || b.levitation>0
                || b.walkSpeed<.083 || b.walkSpeed>.143 || b.step>=1 || b.jumpDelay>3 || b.y!=Math.floor(b.y)) return null;
        for(int i=line.index();i<=Math.min(line.index()+2,line.last()-1);i++) {
            if (line.y(i)!=b.y || line.y(i+1)!=b.y) return null;
            double dx=line.x(i+1)-line.x(i),dz=line.z(i+1)-line.z(i);
            if (Math.hypot(dx,dz)<1.5) continue;
            double d=Math.abs(dx)+Math.abs(dz);
            if (dx*dz!=0 || d!=2 && d!=3 || line.shallow(i+1)) return null;
            int x=(int)Math.floor(line.x(i)),z=(int)Math.floor(line.z(i));
            if (line.x(i)!=x+.5 || line.z(i)!=z+.5) return null;
            int ux=(int)(dx/d),uz=(int)(dz/d);
            int side=(b.x-x-.5+b.vx)*uz-(b.z-z-.5+b.vz)*ux<0 ? -1:1;
            if (otherSide) side=-side;
            if (world.at(x+ux,(int)b.y,z+uz)!=STONE) return null;
            Edge e=new Edge(x,(int)b.y,z,ux,uz,side*uz,-side*ux,(int)d,Flight.Target.of(line,i+1,true,world));
            return e.u(b)>=-1.3 && e.u(b)<=.201 && Math.abs(e.v(b))<=.55 && clear(e) ? e:null;
        }
        return null;
    }

    public float[] observe(Body b,Edge e) {
        double u=e.u(b),v=e.v(b),du=e.du(b),dv=e.dv(b);
        float[] f=inputs;
        f[0]=(float)u; f[1]=(float)v*2;
        f[2]=(float)du*6; f[3]=(float)dv*8;
        f[4]=e.span-2;
        f[5]=(float)(b.walkSpeed*10-1);
        f[6]=b.sprint ? 1:0;
        f[7]=b.previousForward ? 1:0;
        f[8]=(float)(u+2.2*du); f[9]=(float)(v+2.2*dv);
        f[10]=(float)(Math.atan2(.83-v,-u)/Math.PI);
        f[11]=(float)(Math.hypot(u,.835-v)*.1/b.speed(true));
        f[12]=(float)(u+du); f[13]=(float)(v+dv);
        f[14]=(float)(b.speed(true)*(.2-u)*10);
        f[15]=(float)(b.speed(true)*(.83-v)*10);
        f[16]=b.jumpDelay*.25f;
        f[17]=b.horizontal?1:0;
        f[18]=b.minor?1:0;
        f[19]=e.goal.terminal()?1:0;
        double a=e.goal.nextX()-e.goal.x(),c=e.goal.nextZ()-e.goal.z();
        f[20]=(float)(a*e.ux+c*e.uz);
        f[21]=(float)(a*e.vx+c*e.vz);
        f[22]=cell(e,-1,-1,0)==STONE?1:0;
        f[23]=cell(e,-1,-1,1)==STONE?1:0;
        f[24]=cell(e,0,-1,1)==STONE?1:0;
        f[25]=cell(e,0,0,-1)==AIR?1:0;
        f[26]=cell(e,e.span,-1,1)==STONE?1:0;
        f[27]=cell(e,e.span+1,0,1)==AIR?1:0;
        f[28]=cell(e,e.span+1,-1,0)==STONE?1:0;
        f[29]=cell(e,e.span,0,-1)==AIR?1:0;
        f[30]=(float)((.8-v)/(b.speed(true)+Math.max(0,dv)));
        f[31]=(float)(e.span/Math.max(.1,b.speed(true)*10));
        return f;
    }

    private static Keys move(Edge e,double u,double v,boolean jump) {
        float yaw=(float)Math.toDegrees(Math.atan2(-(u*e.ux+v*e.vx),u*e.uz+v*e.vz));
        return new Keys(1,0,jump,true,false,yaw,0);
    }

    public static int lead(int id) { return 3+(id>>6); }

    private static Keys keys(Body b,Edge e,int id,int t,boolean landed) {
        double u=e.u(b),v=e.v(b),du=e.du(b),dv=e.dv(b);
        int h=(id>>3)&7, k=id&7;
        if (t<0) {
            int bend=(h&3)+1;
            int stage=e.span==2 ? (h<4?3:5) : (h<4?5:6);
            if (k>=4) stage=e.span==2 ? (h<4?0:6) : (h<4?4:7);
            double a=t<-bend ? -.16-.12*(bend-1) : (stage-4)*.155;
            double side=t<-bend ? .70:.88;
            return move(e,a-u-du*.8,side-v-dv*.8,false);
        }
        int level=switch (k&3) {case 1 -> 0;case 2 -> 2;default -> 1;};
        if (t==0) {
            if (v<.55 || v>1.14 || u>.2 || !b.ground) return null;
            // Cancel slide into or away from the wall at takeoff.
            double correction=((.815+level*.025-v)*.8-dv)/(.2+.98*b.speed(true));
            if (Math.abs(correction)>.9) return null;
            return move(e,Math.sqrt(1-correction*correction),correction,true);
        }
        if (landed) return move(e,e.span-u-du*2.2,-v-dv*2.2,false);
        double when=switch (k&3) {case 0 -> 2;case 1 -> 1.5;default -> 2.5;};
        if (e.span-.195-u<du*when) {
            return move(e,Math.max(-.65,Math.min(.4,e.span-u-du*7)),-.78,false);
        }
        double correction=((.818+level*.027-v)*.51-dv)/.0255;
        double side=Math.max(-.95,Math.min(.95,correction));
        return move(e,Math.sqrt(1-side*side),side,false);
    }

    private boolean step(Body b,Edge e,Keys k,float camera) {
        double x=b.x,y=b.y,z=b.z;
        if (!k.sprint()) b.sprint=false;
        sim.step(k,camera);
        return !b.horizontal && !b.water && !b.lava && !b.climbing && b.y>=e.y-.001 && b.y<=e.y+1.3
                && (b.ground || e.margin(b)>.002) && guard.clear(x,y,z,b,e.y-1);
    }

    private static boolean inside(Edge e,Body b,double limit) {
        return b.ground && b.y==e.y && Math.max(Math.abs(e.u(b)-e.span),Math.abs(e.v(b)))<limit;
    }

    private static boolean centered(Edge e,Body b) {
        return inside(e,b,.31) && Math.max(Math.abs(e.u(b)-e.span+2.21*e.du(b)),Math.abs(e.v(b)+2.21*e.dv(b)))<.31;
    }

    private boolean stops(Body b,Edge e,float camera) {
        if (!inside(e,b,.36)) return false;
        for (int i=0;i<20;i++) {
            if (!step(b,e,Keys.NONE,camera) || !inside(e,b,.36)) return false;
            if (b.vx*b.vx+b.vz*b.vz<9e-6) return true;
        }
        return false;
    }

    public double evaluate(Body actual,Edge e,int id,Flight.Plan out) {
        return evaluate(actual,e,id,out,null);
    }

    private double evaluate(Body actual,Edge e,int id,Flight.Plan out,Aim aim) {
        Body b=actual.copy();
        sim.reset(b);
        boolean landed=false;
        int lead=lead(id);
        double buffer=.14,swivel=0;
        float yaw=Frame.angle(e.ux,e.uz,0,1);
        for (int j=0;j<Flight.HORIZON;j++) {
            int t=j-lead;
            Keys k=keys(b,e,id,t,landed);
            if (k==null) return INVALID;
            if (out!=null) {
                requested[j]=k;
                if (aim!=null) k=new Keys(k.forward(),k.left(),k.jump(),k.sprint(),k.sneak(),aim.turn(k.yaw()),0);
                out.inputs[j]=k;
                out.x[j]=b.x; out.y[j]=b.y; out.z[j]=b.z;
            }
            double diff=Math.IEEEremainder(k.yaw()-yaw,360);
            swivel+=diff*diff;
            yaw=k.yaw();
            if (!step(b,e,k,yaw) || t<0 && !b.ground || t==0 && b.ground || landed && !b.ground) return INVALID;
            if (!b.ground) buffer=Math.min(buffer,e.margin(b));
            if (t<=0 || !b.ground) continue;
            if (!inside(e,b,.76)) return INVALID;
            if (!landed) buffer=Math.min(buffer,.80-Math.abs(e.v(b)));
            landed=true;
            if (!centered(e,b)) continue;
            if (out!=null) {
                out.length=j+1; out.id=id; out.target=e.goal; out.sprintJump=true;
                out.x[j+1]=b.x; out.y[j+1]=b.y; out.z[j+1]=b.z;
            }
            if (!stops(b,e,yaw)) return INVALID;
            return j+1+.000019*swivel+1.3*e.goal.distance(b)+40*Math.max(0,.036-buffer);
        }
        return INVALID;
    }

    public boolean choose(Body b,Edge e,float[] scores,Flight.Plan out) {
        return choose(b,e,scores,out,null);
    }

    public boolean choose(Body b,Edge e,float[] scores,Flight.Plan out,Supplier<Aim> mouse) {
        System.arraycopy(scores,0,ranks,0,ACTIONS);
        for (int rank=0;rank<ACTIONS;rank++) {
            int id=-1;
            for (int i=0;i<ACTIONS;i++) {
                if (Float.isFinite(ranks[i]) && (id<0 || ranks[i]>ranks[id])) id=i;
            }
            if (id<0) break;
            ranks[id]=Float.NEGATIVE_INFINITY;
            if (Double.isFinite(evaluate(b,e,id,out,mouse==null?null:mouse.get()))) {
                out.rank=rank;
                return true;
            }
        }
        out.length=0;
        return false;
    }

    public boolean safe(Body actual,Edge e,Flight.Plan plan,int at,Keys effective,float camera) {
        if (!clear(e)) return false;
        Body b=actual.copy();
        sim.reset(b);
        int lead=lead(plan.id);
        boolean landed=at>lead && b.ground;
        for (int i=at;i<plan.length;i++) {
            Keys k=i==at?effective:plan.inputs[i];
            if (!step(b,e,k,camera) || i<lead && !b.ground || i==lead && b.ground || landed && !b.ground) return false;
            if (i>lead && b.ground) {
                if (!inside(e,b,.77)) return false;
                landed=true;
            }
        }
        return landed && stops(b,e,camera);
    }
}
