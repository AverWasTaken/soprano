/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.function.Supplier;
import static baritone.pathing.neural.Material.STONE;

/**
 * A flat four-block gap with a one-block offset needs a setup hop. Search
 * for the last stride and the bearing of that hop on the approach strip.
 * Ask Flight for an immediate second jump from the predicted touchdown.
 * Neither takeoff is sent until the entire sequence has been verified.
 */
public final class RunUp {
    private static final int[] ANGLES={9,12,0,6,15,18,3,-4,20,24,-10};
    // One bit per stride, starting at the low bit. Set bits walk instead
    // of sprinting to shift the launch point by a fraction of a block.
    private static final int[] WALK={0,1,3,7,15,2,4};
    private static final int MAX_SCORES=5;
    private final MotionWorld world;
    private final Flight flight;
    private final MotionSim sim;
    private final Flight.Plan prefix=new Flight.Plan();
    private int ux,uz,vx,vz;
    private double lipX,lipZ;
    private int checks;

    public RunUp(MotionWorld world,Flight flight) {
        this.world=world;
        this.flight=flight;
        this.sim=new MotionSim(world);
    }

    // This maneuver needs a normal twelve-tick setup hop and full sprint
    // speed. Reject incompatible effects in A* and again at the runway.
    public static boolean regularHop(double walkSpeed,boolean jumpBoost,boolean slowFall) {
        return walkSpeed>=.0999 && !jumpBoost && !slowFall;
    }

    /** Look only along an uninterrupted flat approach. Never jump across
     * an earlier parkour edge or a walking turn. */
    public static Flight.Target ahead(Body b,Guide line,MotionWorld world) {
        if (!b.ground || b.y!=line.y(line.index()) || !b.canSprint()) return null;
        for (int i=line.index()+1;i<=Math.min(line.last(),line.index()+6);i++) {
            if (line.y(i)!=b.y || line.shallow(i) || line.corner(i)) return null;
            double dx=line.x(i)-line.x(i-1),dz=line.z(i)-line.z(i-1);
            if (dx*dx+dz*dz<=2) continue;
            if (dx*dx+dz*dz!=26) return null;
            Flight.Target t=Flight.Target.of(line,i,true,world);
            if (t.gap()==null || !t.gap().momentum()) return null;
            for (int j=line.index();j<i-1;j++) {
                if (line.x(j+1)-line.x(j)!=t.gap().dx()/5 || line.z(j+1)-line.z(j)!=t.gap().dz()/5) return null;
            }
            return t;
        }
        return null;
    }

    private double distance(Body b) {
        return (lipX-b.x)*ux+(lipZ-b.z)*uz;
    }

    private double side(Body b) {
        return (b.x-lipX)*vx+(b.z-lipZ)*vz;
    }

    private float bearing(double ahead,double lateral) {
        return Frame.angle(ahead*ux+lateral*vx,ahead*uz+lateral*vz,ux,uz);
    }

    private static double sprintImpulse(Body b) {
        return .2+.98*b.speed(true);
    }

    public boolean choose(Body actual,Flight.Target t,CadenceModel.Session actor,Flight.Plan out,Supplier<Flight.Aim> mouse) {
        out.length=0;
        if (t.gap()==null || !t.gap().momentum() || !actual.ground || !actual.canSprint() || actual.height<1.8f || actual.step>=1
                || actual.vy>0 || actual.water || actual.lava || actual.climbing || actual.levitation>0
                || !regularHop(actual.walkSpeed,actual.jumpBoost>0,actual.slowFall)
                || actual.y!=t.y() || t.surface()!=STONE) return false;
        ux=t.gap().dx()/5;
        uz=t.gap().dz()/5;
        vx=t.gap().dx()%5;
        vz=t.gap().dz()%5;
        lipX=t.x()-t.gap().dx();
        lipZ=t.z()-t.gap().dz();
        double d=distance(actual);
        if (d>5.5 || d<-.55 || Math.abs(side(actual))>.55) return false;
        for (int j=0;j<=3;j++) if (Flight.floorAt(world,lipX-j*ux,t.y(),lipZ-j*uz)!=STONE) return false;
        checks=0;
        // Prefer keeping the incoming sprint. A start right at the lip
        // needs space to turn around and build speed from rest.
        int coast=actual.vx==0 && actual.vz==0 ? 0:1;
        if (d>2) for (int idle=0;idle<=coast;idle++) {
            for (int walk:WALK) if (run(actual,t,actor,out,mouse,0,walk,idle)) return true;
        }
        // Leave room to brake even on a runway exactly three blocks long.
        double back=d<3.11 ? 3.11:3.28;
        if (d<back) for (int brake=0;brake<=3;brake++) {
            for (int walk:WALK) if (run(actual,t,actor,out,mouse,back,walk,brake)) return true;
        }
        out.length=0;
        return false;
    }

    private boolean run(Body actual,Flight.Target t,CadenceModel.Session actor,Flight.Plan out,
                        Supplier<Flight.Aim> mouse,double back,int walk,int brake) {
        if (checks>=MAX_SCORES) return false;
        Body b=actual.copy();
        Flight.Aim aim=mouse==null ? null:mouse.get();
        sim.reset(b);
        boolean reversing=back>0;
        for (int i=0;i<=Flight.PLAN_TICKS-24;i++) {
            double d=distance(b), speed=b.vx*ux+b.vz*uz, drift=b.vx*vx+b.vz*vz;
            if (reversing && d>=back) {
                if (i<brake) return false; // Same reverse strides as a shorter brake.
                reversing=false;
            }
            if (!reversing) {
                if (d<2) break;
                // After twelve ticks the initial velocity contributes
                // 4.917 ticks of travel and air acceleration adds 1.266
                // blocks. Include the actual Speed modifier in the impulse.
                // Only the collision simulation can approve a launch.
                double estimate=1.266+4.917*(speed+sprintImpulse(b))-d;
                // Until the last walking stride each partial sequence is
                // identical to one already tested with a shorter mask.
                if (walk==0 && estimate>.55 && estimate<.83) {
                    for (int turn:ANGLES) {
                        if (checks>=MAX_SCORES) return false;
                        if (hop(actual,b,t,actor,out,mouse,i,turn)) return true;
                    }
                    sim.reset(b);
                }
            }
            float yaw=bearing(reversing ? -1:1,-side(b)-drift*2);
            prefix.point(i,b);
            boolean sprint=reversing ? i>=brake : (walk&1)==0;
            boolean coast=back==0 && i<brake;
            if (!reversing && !coast) walk>>=1;
            Keys k=prefix.record(i,coast ? Keys.NONE:new Keys(1,0,false,sprint,false,yaw,0),aim);
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
            if (!b.ground || b.y!=t.y() || b.horizontal || b.water || b.lava || b.climbing
                    || Math.abs(side(b))>.56 || reversing && distance(b)>3.4) return false;
        }
        return false;
    }

    private Flight.Aim cursor(Supplier<Flight.Aim> mouse,int ticks) {
        if (mouse==null) return null;
        Flight.Aim aim=mouse.get();
        for (int i=0;i<ticks;i++) aim.turn(prefix.requested[i]);
        return aim;
    }

    private boolean hop(Body actual,Body start,Flight.Target t,CadenceModel.Session actor,Flight.Plan out,
                        Supplier<Flight.Aim> mouse,int launch,int turn) {
        Body b=start.copy();
        Flight.Aim aim=cursor(mouse,launch);
        sim.reset(b);
        for (int j=0;j<12;j++) {
            double drift=b.vx*vx+b.vz*vz;
            float yaw=j==0 ? bearing(1,Math.tan(Math.toRadians(turn)))
                    : bearing(Math.max(.2,distance(b)+.60),.25-side(b)-Math.min(6,12-j)*drift);
            prefix.point(launch+j,b);
            Keys k=prefix.record(launch+j,new Keys(1,0,j==0,true,false,yaw,0),aim);
            sim.step(k);
            if (b.horizontal || b.water || b.lava || b.climbing || !b.sprint || b.ground!=(j==11)) return false;
        }
        if (b.y!=t.y() || distance(b)>-.55 || distance(b)<-.63 || side(b)<.04 || side(b)>.43) return false;
        // Reserve actor evaluations for hops with enough forward carry
        // after aiming across the offset. Before the landing collision
        // there are 1 + .546 * sum(.91^i, i=0..9) = 4.704 ticks of carry.
        // At 97% velocity that gives 4.56. Air acceleration contributes
        // up to 1.083 blocks toward the required 4.30. Aim for 3.24 from
        // carry and impulse, leaving a small cushion for air steering.
        double angle=Math.atan2(1-side(b),5+distance(b))+Math.toRadians(Flight.YAW_MARGIN);
        double carry=4.56*(b.vx*ux+b.vz*uz)-distance(b);
        if (carry+4.704*sprintImpulse(b)*Math.cos(angle)<3.24) return false;
        // With no extra stride between jumps the predicted velocity, not
        // the speed of the original approach, is the actor observation.
        checks++;
        int relay=launch+12;
        if (!flight.choose(b,t,actor.logits(flight.observe(b,t)),true,out,mouse==null ? null:()->cursor(mouse,relay))
                || out.approach()!=0 || out.length+relay>Flight.PLAN_TICKS) return false;
        out.runUp(prefix,launch,relay);
        return flight.safe(actual,out,0,out.inputs[0],out.inputs[0].yaw(),actual.y);
    }
}
