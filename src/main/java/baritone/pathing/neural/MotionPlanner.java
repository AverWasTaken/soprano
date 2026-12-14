/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;

/**
 * Compare approaches to the same point without merging their incoming velocities.
 * Only ordinary ground is replaceable. A* owns every gap and action after it.
 */
public final class MotionPlanner {
    private static final int LOOK=28;
    private final MotionWorld world;
    private final MotionSim sim;
    private final Guide advice;
    private final long deadline;
    private final LineTime clock=new LineTime();

    public MotionPlanner(MotionWorld world,Guide advice,long deadline) {
        this.world=world;
        this.advice=advice;
        this.deadline=deadline;
        sim=new MotionSim(world);
    }

    private boolean expired() { return System.nanoTime()-deadline>=0; }

    // Reconsider from a real, grounded route node before a distant bend,
    // elevation change or jump. A long straight needs no extra driver.
    public static int nextReview(Guide route,int window) {
        for (int i=2;i<=Math.min(route.last(),window+1);i++) {
            double dx=route.x(i)-route.x(i-1),dz=route.z(i)-route.z(i-1);
            if (dx*dx+dz*dz>2) {
                if (i>14 && dx*dx+dz*dz==26) return i-9;
                break;
            }
            if (i>LOOK && (route.y(i)!=route.y(i-1) || dx!=route.x(i-1)-route.x(i-2)
                    || dz!=route.z(i-1)-route.z(i-2))) return i-10;
        }
        return Integer.MAX_VALUE;
    }

    // The learned estimate already includes turns, slope, clearances, failures
    // and speed along the line. Simulate the lateral drift it can't see from
    // that projection. Only compare the first few flat strides before a rise.
    private double cost(Guide g,Body b,CadenceModel.Session actor) {
        double ticks=clock.estimate(g,b,actor,world);
        if (b.vx*b.vx+b.vz*b.vz<.001 || g.last()<2 || g.y(1)!=b.y || g.y(2)!=b.y) return ticks;
        double dx=g.x(2)-b.x,dz=g.z(2)-b.z;
        double span=Math.hypot(dx,dz);
        if (span<1) return ticks;
        Keys stride=new Keys(1,0,false,true,false,Frame.angle(dx,dz,1,0),0);
        Body probe=b.copy();
        sim.reset(probe);
        for (int i=0;i<5;i++) {
            sim.step(stride);
            if (!probe.ground || probe.horizontal || probe.y!=b.y || probe.water || probe.lava) return ticks+3;
        }
        double cross=Math.abs((probe.x-b.x)*dz-(probe.z-b.z)*dx)/span;
        return ticks+cross/(b.speed(true)*2.4);
    }

    /** Look for a continuous line through a bend that a symmetric side pass
     * misses. Compare the complete prefix up to the same rejoin point. */
    public Guide refine(Guide stock,Body b,CadenceModel.Session actor,boolean jumps) {
        if (!b.canSprint() || b.slowFall || b.jumpBoost>2 || b.walkSpeed<.07 || b.walkSpeed>.145
                || b.useSpeed<1 || !b.ground || b.water || b.climbing || b.y!=stock.y(0)) return stock;
        int end=Math.min(LOOK,stock.last());
        for (int i=1;i<=end;i++) {
            if (stock.shallow(i) || stock.corner(i)
                    || Math.hypot(stock.x(i)-stock.x(i-1),stock.z(i)-stock.z(i-1))>1.5
                    || Math.abs(stock.y(i)-stock.y(i-1))>1 || stock.y(i)!=Math.floor(stock.y(i))
                    || stock.y(i)-b.y>3 || stock.y(i)-b.y< -2
                    || Flight.floorAt(world,stock.x(i),stock.y(i),stock.z(i))!=STONE) {
                end=i-1;
                break;
            }
        }
        if (end<5 || expired()) return stock;
        double sx=stock.x(0),sz=stock.z(0),dx=stock.x(end)-sx,dz=stock.z(end)-sz;
        double span=Math.hypot(dx,dz);
        if (span<4.5) return stock;
        Guide prefix=new Guide(end+1);
        prefix.start(sx,b.y,sz);
        int pivot=0,grade=0;
        double widest=.6;
        for (int i=1;i<=end;i++) {
            prefix.add(stock.x(i),stock.y(i),stock.z(i));
            if (grade==0 && stock.y(i)!=stock.y(i-1)) grade=i;
            double deviation=Math.abs((stock.x(i)-sx)*dz-(stock.z(i)-sz)*dx)/span;
            if (i>=2 && i<=end-2 && deviation>widest) {
                widest=deviation;
                pivot=i;
            }
        }
        if (pivot==0 && (grade==0 || !jumps) || prefix.length()>1.8*span) return stock;
        RacingLine sweep=new RacingLine(world,stock,end);
        double best=cost(prefix,b,actor)-1.25;
        Guide winner=null;
        // On a straight climb or descent, also probe the shoulders on either
        // side of the first height change. On a bend, try cutting the apex.
        search:
        for (int shift:new int[]{0,-2,2}) {
            int at=Math.max(2,Math.min((pivot==0 ? grade:pivot)+shift,end-2));
            double u=stock.x(at),v=stock.z(at);
            double t=((u-sx)*dx+(v-sz)*dz)/(span*span);
            if (t<=0 || t>=1) continue;
            for (int side=0;side<2;side++) {
                if (expired()) break search;
                double x,z;
                if (pivot==0) {
                    double offset=(side==0 ? 1:-1)*Math.min(2.5,.2*span);
                    x=u+offset*dz/span;
                    z=v-offset*dx/span;
                } else {
                    x=u+(sx+dx*t-u)*.55*side;
                    z=v+(sz+dz*t-v)*.55*side;
                }
                Guide trial=new Guide(2*end+4);
                trial.start(sx,b.y,sz);
                if (!sweep.leg(trial,x,z,jumps) || !sweep.leg(trial,stock.x(end),stock.z(end),jumps)
                        || trial.y(trial.last())!=stock.y(end)) continue;
                boolean inside=true;
                for (int j=1;j<=trial.last();j++) {
                    if (advice.lateralSquared(trial.x(j),trial.z(j))>14.55*14.55) { inside=false; break; }
                }
                if (!inside) continue;
                if (expired()) break search;
                double ticks=cost(trial,b,actor);
                if (ticks<best) {
                    best=ticks;
                    winner=trial;
                }
            }
        }
        return winner==null ? stock:sweep.join(winner);
    }

    /** One dry approach to a gap already in the route. There is no new jump
     * permission here. Flight still has to prove both hops at the real entry. */
    public record Runway(Flight.Target target, double x,double z,int ticks) {
        public boolean aligned(Body b) {
            int ux=target.gap().dx()/5,uz=target.gap().dz()/5;
            double rx=target.x()-target.gap().dx()-b.x,rz=target.z()-target.gap().dz()-b.z;
            double back=rx*ux+rz*uz;
            return back>=2.55 && back<=5.45 && Math.abs(rx*uz-rz*ux)<=.45;
        }

        public Keys stride(Body b) {
            // Brake sideways drift before turning onto the straight runway.
            return new Keys(1,0,false,true,false,Frame.angle(x-b.x-2.2*b.vx,z-b.z-2.2*b.vz,
                    target.gap().dx()/5,target.gap().dz()/5),0);
        }
    }

    public static boolean ready(Body b) {
        return b.ground && b.canSprint() && !b.water && !b.lava && !b.climbing && b.vy<=0
                && b.height>=1.8f && b.step<1 && b.levitation==0 && b.useSpeed==1
                && RunUp.regularHop(b.walkSpeed,b.jumpBoost>0,b.slowFall);
    }

    public Runway runway(Body b) {
        if (!ready(b) || b.y!=Math.floor(b.y) || Flight.floorAt(world,b.x,b.y,b.z)!=STONE) return null;
        for (int i=1;i<=Math.min(advice.last(),14);i++) {
            if (advice.y(i)!=b.y || advice.shallow(i) || advice.corner(i)) return null;
            double dx=advice.x(i)-advice.x(i-1),dz=advice.z(i)-advice.z(i-1);
            if (dx*dx+dz*dz>2) {
                if (dx*dx+dz*dz!=26 || i<3) return null;
                Flight.Target target=Flight.Target.of(advice,i,true,world);
                if (target.gap()==null || !target.gap().momentum()) return null;
                return approach(b,i-1,target);
            }
            if (Flight.floorAt(world,advice.x(i),b.y,advice.z(i))!=STONE) return null;
        }
        return null;
    }

    private Runway approach(Body b,int lip,Flight.Target target) {
        int ux=target.gap().dx()/5,uz=target.gap().dz()/5;
        double x=advice.x(lip),z=advice.z(lip);
        double forward=(x-b.x)*ux+(z-b.z)*uz;
        if (forward<2.5 || Math.abs((x-b.x)*uz-(z-b.z)*ux)<1.25) return null;
        int straight=0;
        while (straight<lip && advice.x(lip-straight-1)==x-(straight+1)*ux
                && advice.z(lip-straight-1)==z-(straight+1)*uz) straight++;
        if (straight>=3) return null; // Already lined up by the original plan.
        RacingLine sweep=new RacingLine(world,advice,lip);
        Runway winner=null;
        double best=Double.POSITIVE_INFINITY;
        for (int back=3;back<=5;back++) {
            if (expired()) break;
            if (back>forward+.5) break;
            double px=x-back*ux,pz=z-back*uz;
            Guide trial=new Guide(32);
            trial.start(b.x,b.y,b.z);
            if (!sweep.leg(trial,px,pz,false) || !sweep.leg(trial,x,z,false)) continue;
            Runway entry=new Runway(target,px,pz,0);
            Body probe=b.copy();
            sim.reset(probe);
            for (int i=1;i<=36;i++) {
                sim.step(entry.stride(probe));
                if (!ready(probe) || probe.horizontal || probe.y!=b.y) break;
                if (!entry.aligned(probe)) continue;
                // Same two hops for every candidate. Compare time to entry,
                // remaining run and sideways momentum that must be cancelled.
                double remaining=(x-probe.x)*ux+(z-probe.z)*uz-3;
                double ticks=i+Math.max(0,remaining)/(b.speed(true)*2.16)
                        +Math.abs(probe.vx*uz-probe.vz*ux)/b.speed(true);
                if (ticks<best) {
                    best=ticks;
                    winner=new Runway(target,px,pz,i);
                }
                break;
            }
        }
        // A later probe exhausting the budget must not discard a completed
        // approach. No partial simulation can produce a winner.
        return winner;
    }
}
