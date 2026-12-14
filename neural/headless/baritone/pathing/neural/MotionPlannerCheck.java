/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.nio.file.Files;
import java.nio.file.Path;
import static baritone.pathing.neural.Material.*;

/** Exercise the live planner with real model weights and deterministic terrain. */
final class MotionPlannerCheck {
    private final GridWorld grid=new GridWorld(-16,-6,-16,40,18,40);
    private final MotionSim sim=new MotionSim(grid);
    private final Guide path=new Guide(48);
    private final MotionPlanner planner=new MotionPlanner(grid,path,Long.MAX_VALUE);

    private static void check(boolean valid,String message) {
        if (!valid) throw new AssertionError(message);
    }

    private Body start() {
        Body b=new Body();
        b.x=b.z=.5;
        b.ground=b.vertical=true;
        b.vy=-.08*.98f;
        b.safeFallDistance=3;
        return b;
    }

    private void runway(int side,CadenceModel.Session actor) {
        grid.clear();
        for (int x=-5;x<=5;x++) for (int z=-2;z<=5;z++) grid.put(x,-1,z,STONE);
        grid.put(6*side,-1,10,STONE);
        path.start(.5,0,.5);
        for (int j=1;j<=5;j++) path.add(.5+side*j,0,.5+j);
        path.add(.5+6*side,0,10.5);
        Body b=start();
        MotionPlanner.Runway plan=planner.runway(b);
        check(plan!=null && plan.target().gap().momentum(),"missing approach");
        check(path.index()==0 && b.x==.5 && !b.sprint,"mutated live state");
        Body moving=b.copy();
        moving.vz=.15;
        moving.sprint=moving.previousForward=true;
        MotionPlanner.Runway rolling=planner.runway(moving);
        check(rolling!=null && rolling.stride(moving).yaw()!=plan.stride(b).yaw(),"ignored arrival velocity");
        check(new MotionPlanner(grid,path,System.nanoTime()-1).runway(b)==null,"deadline");
        Body tired=b.copy();
        tired.food=6;
        check(planner.runway(tired)==null && !MotionPlanner.ready(tired),"food");
        tired=b.copy();
        tired.jumpBoost=1;
        check(planner.runway(tired)==null,"jump boost");
        tired=b.copy();
        tired.sprintAllowed=false;
        check(planner.runway(tired)==null,"no sprint");
        grid.put(5*side,-1,3,LAVA);
        check(planner.runway(b)==null,"lava on the runway");
        grid.put(5*side,-1,3,STONE);
        for (int z=-1;z<=2;z++) grid.put(3*side,0,z,STONE);
        check(planner.runway(b)==null,"blocked approach");
        for (int z=-1;z<=2;z++) grid.put(3*side,0,z,AIR);

        MotionGuard guard=new MotionGuard(grid,true,path);
        sim.reset(b);
        for (int i=0;i<plan.ticks();i++) {
            Keys k=plan.stride(b);
            check(guard.assess(b,k,k.yaw(),0,path)!=MotionGuard.Exit.REJECT,"vetoed stride");
            sim.step(k);
            check(b.ground && !b.horizontal,"missed runway");
        }
        check(plan.aligned(b),"missed entry");
        Flight flight=new Flight(grid,path);
        RunUp jump=new RunUp(grid,flight);
        Flight.Plan hops=new Flight.Plan();
        check(jump.choose(b,plan.target(),actor,hops,()->k->Math.round(k.yaw()/.15f)*.15f),"unusable entry");
        check(hops.setupHop() && hops.firstJump()<10,"backtracked at the lip");
        grid.put(6*side,-1,10,AIR);
        check(!flight.safe(b,hops,0,hops.inputs[0],0,0),"missing landing");
        grid.put(6*side,-1,10,STONE);
        for (int i=0;i<hops.length;i++) {
            Keys k=hops.inputs[i];
            check(flight.safe(b,hops,i,k,k.yaw(),0),"unsafe jump");
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
        }
        check(b.ground && b.y==0 && Math.floor(b.z)==10,"missed jump");
        path.start(.5+5*side,0,.5);
        for (int j=1;j<=5;j++) path.add(.5+5*side,0,.5+j);
        path.add(.5+6*side,0,10.5);
        b=start();
        b.x+=5*side;
        check(planner.runway(b)==null,"replaced a straight runway");
    }

    private void rise(int side) {
        grid.clear();
        int step=side==0 ? 3 : 2;
        for (int x=-14;x<=14;x++) for (int z=-3;z<=14;z++) grid.put(x,z<step ? -1:0,z,STONE);
        path.start(.5,0,.5);
        for (int i=1;i<=10;i++) path.add(.5+side*i,i<step ? 0:1,.5+i);
        Flight flight=new Flight(grid,path);
        Flight.Plan jump=new Flight.Plan();
        for (double offset:new double[]{0,.1,.2,.3,.4,.5}) {
            Body b=start();
            b.x+=offset*side;
            b.z+=offset;
            b.vz=.153/Math.hypot(side,1);
            b.vx=side*b.vz;
            b.sprint=b.previousForward=true;
            if (side!=0) check(!flight.sprintRise(b,path,false,jump,null),"disabled diagonal");
            check(flight.sprintRise(b,path,true,jump,()->k->Math.round(k.yaw()/.15f)*.15f),"missed rise "+side+" "+offset);
            sim.reset(b);
            for (int t=0;t<jump.length;t++) {
                Keys k=jump.inputs[t];
                check(k.sprint() && flight.safe(b,jump,t,k,k.yaw(),0),"unsafe rise");
                sim.step(k);
                check(b.sprint && !b.horizontal,"lost sprint on rise");
            }
            check(b.ground && b.y==1 && Math.hypot(b.vx,b.vz)>.22,"slow landing");
        }
        Body b=start();
        b.vz=.153/Math.hypot(side,1);
        b.vx=side*b.vz;
        b.previousForward=b.sprint=true;
        grid.put(4*side,0,4,LAVA);
        check(!flight.sprintRise(b,path,true,jump,null),"lava past landing");
        grid.put(4*side,0,4,STONE);
        grid.put(side,3,1,STONE);
        check(!flight.sprintRise(b,path,true,jump,null),"low roof");
        grid.put(side,3,1,AIR);
        path.start(.5,0,.5);
        for (int i=1;i<=step;i++) path.add(.5+side*i,i<step ? 0:1,.5+i);
        check(!flight.sprintRise(b,path,true,jump,null),"short landing");
    }

    private void ground(CadenceModel.Session actor) {
        grid.clear();
        for (int x=-8;x<=8;x++) for (int z=-1;z<=18;z++) grid.put(x,-1,z,STONE);
        path.start(.5,0,.5);
        for (int i=1;i<=16;i++) path.add(.5+Math.min(4,Math.min(i,16-i)),0,.5+i);
        path.add(.5,0,21.5);
        Body b=start();
        b.vx=.14;
        Frame level=new Frame();
        level.floor=STONE;
        level.remaining=level.riseIn=level.gapIn=level.dropIn=8;
        check(Action.BOUND.paced(level,b)==Action.BOUND,"changed ordinary sprint jump");
        b.paceSprint=true;
        check(Action.BOUND.paced(level,b)==Action.LINE && Action.LEAP.paced(level,b)==Action.SPRINT,
                "missed level escape pace");
        check(Action.BRAKE.paced(level,b)==Action.BRAKE,"changed a brake");
        level.gapIn=3;
        check(Action.BOUND.paced(level,b)==Action.BOUND,"changed a gap approach");
        level.gapIn=8;
        level.riseIn=2;
        check(Action.LEAP.paced(level,b)==Action.LEAP,"changed a jump up");
        b.paceSprint=false;
        Guide choice=planner.refine(path,b,actor,true);
        check(choice.length()<path.length(),"missed a shorter bend");
        check(choice.z(choice.last()-1)==16.5 && choice.z(choice.last())==21.5,"moved the gap");
        check(path.index()==0 && b.vx==.14 && b.x==.5,"probe changed live movement");
        for (int x=-8;x<=8;x++) grid.put(x,-1,8,UNKNOWN);
        // The clear prefix may still change. Rejoin before the unknown row
        // and preserve every subsequent waypoint including the gap.
        Guide clipped=planner.refine(path,b,actor,true);
        for (int i=path.last();i>=7;i--) {
            int j=clipped.last()-(path.last()-i);
            check(clipped.x(j)==path.x(i) && clipped.z(j)==path.z(i),"unknown terrain");
        }
        grid.put(4,-1,8,STONE);
        for (int x=-8;x<=3;x++) grid.put(x,-1,8,LAVA);
        check(planner.refine(path,b,actor,false)==path,"shortcut across lava");
        Guide longRun=new Guide(44);
        longRun.start(.5,0,.5);
        for (int i=1;i<=36;i++) longRun.add(.5,0,i+.5);
        check(MotionPlanner.nextReview(longRun,36)==Integer.MAX_VALUE,"rebuilt a flat straight");
        longRun.add(1.5,0,41.5);
        check(MotionPlanner.nextReview(longRun,36)==28,"missed distant runway");
    }

    private void ledge(int depth,int end) {
        grid.clear();
        path.start(.5,0,.5);
        for (int i=-2;i<=end;i++) {
            int y=i<3 ? 0:-depth;
            for (int x=-3;x<=3;x++) grid.put(x,y-1,i,STONE);
            if (i>0) path.add(.5,y,.5+i);
        }
    }

    private void chaseChecks() {
        // The player's current block is nearby, but the runner is moving away.
        ledge(0,12);
        path.start(.5,0,.5);
        for (int i=1;i<=3;i++) path.add(.5,0,.5+i);
        Frame f=new Frame();
        Body b=start();
        b.vz=.153;
        b.sprint=b.previousForward=true;
        path.update(b,grid,f,true);
        MotionGuard guard=new MotionGuard(grid,true,path,3);
        check(guard.catchUp(b,f,path,Action.LINE,true)==Action.BOUND,"missed moving runner");
        check(guard.catchUp(b,f,path,Action.BOUND,true)==Action.BOUND,"missed actor's chase jump");
        check(guard.catchUp(b,f,path,Action.BRAKE,true)==null,"changed a chase brake");
        f.remaining=1.9;
        check(guard.catchUp(b,f,path,Action.SPRINT,true)==Action.LEAP,"braked for old path end");
        grid.put(0,-1,5,LAVA);
        check(guard.catchUp(b,f,path,Action.LINE,true)==null,"unsafe chase landing");
        check(guard.catchUp(b,f,path,Action.BOUND,true)==null,"carried actor jump into lava");
        grid.put(0,-1,5,STONE);
        grid.put(0,2,2,STONE);
        path.update(b,grid,f,true);
        check(guard.catchUp(b,f,path,Action.SPRINT,true)==null,"low chase ceiling");
    }

    private void downhillChecks() {
        Body b=start();
        b.z=2.1;
        b.vz=.153;
        b.planDescents=b.sprint=b.previousForward=true;
        Frame f=new Frame();
        float[] scores=new float[Action.ALL.length];
        scores[Action.WALK.ordinal()]=1;
        MotionGuard guard=new MotionGuard(grid,true,path,3);
        for (int depth:new int[]{1,2}) {
            ledge(depth,16);
            path.update(b,grid,f,true);
            check(guard.planDescent(b,f,path,scores,null)==Action.SPRINT,"missed drop "+depth);
            check(guard.planDescent(b,f,path,scores,()->k->90)==null,"aim deflection");
            grid.put(0,-depth-1,4,LAVA);
            check(guard.planDescent(b,f,path,scores,null)==null,"changed landing");
        }
        ledge(2,16);
        path.update(b,grid,f,true);
        check(new MotionGuard(grid,true,path,1).planDescent(b,f,path,scores,null)==null,"fall limit");
        b.planDescents=false;
        check(guard.planDescent(b,f,path,scores,null)==null,"planner off");
        b.planDescents=true;
        b.food=6;
        check(guard.planDescent(b,f,path,scores,null)==null,"hunger");
        b.food=20;
        scores[Action.BRAKE.ordinal()]=2;
        check(guard.planDescent(b,f,path,scores,null)==null,"overrode braking");
        scores[Action.BRAKE.ordinal()]=0;
        ledge(2,4);
        path.update(b,grid,f,true);
        check(guard.planDescent(b,f,path,scores,null)==null,"short landing");
        for (int i=1;i<=3;i++) {
            grid.put(i,-3,4,STONE);
            path.add(.5+i,-2,4.5);
        }
        path.update(b,grid,f,true);
        check(guard.planDescent(b,f,path,scores,null)==null,"turn after drop");
    }

    // Replay the same two-block walk-off with the bundled movement actor.
    // Compare time to a fixed point well beyond touchdown.
    private int descend(CadenceModel.Session actor,double offset,boolean enabled) {
        ledge(2,20);
        MotionGuard guard=new MotionGuard(grid,true,path,3,new Passages(grid,path));
        Frame frame=new Frame();
        Body b=start();
        b.z=offset;
        b.vz=.153;
        b.sprint=b.previousForward=true;
        b.planDescents=enabled;
        sim.reset(b);
        double floor=b.y;
        for (int t=1;t<=50;t++) {
            path.update(b,grid,frame,true);
            if (b.ground) floor=b.y;
            float[] scores=actor.logits(frame.vector);
            Action a=guard.planDescent(b,frame,path,scores,()->k->Math.round(k.yaw()/.15f)*.15f);
            if (a==null) a=guard.downhill(b,frame,path,scores);
            if (a==null) a=Action.take(scores);
            Keys k=a.keys(frame,b);
            check(guard.assess(b,k,k.yaw(),floor,path)!=MotionGuard.Exit.REJECT,"refused descent");
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
            check(!b.horizontal && b.y>=-2 && (!enabled || b.sprint),"lost sprint or footing");
            if (b.z>=9.5) return t;
        }
        throw new AssertionError("stalled on descent");
    }

    public static void main(String[] args) throws Exception {
        Path root=Path.of("src/main/resources/assets/soprano/cadence");
        try (var f=Files.newInputStream(root.resolve("Cadence-1-Flight.bin"));
             var l=Files.newInputStream(root.resolve("Cadence-1-Line.bin"));
             var a=Files.newInputStream(root.resolve("Cadence-1.bin"))) {
            MotionPlannerCheck check=new MotionPlannerCheck();
            CadenceModel flight=CadenceModel.readFlight(f);
            for (int side:new int[]{1,-1}) check.runway(side,flight.new Session());
            check.ground(CadenceModel.readLineTime(l).new Session());
            check.chaseChecks();
            check.downhillChecks();
            for (int side:new int[]{0,1,-1}) check.rise(side);
            CadenceModel actor=CadenceModel.read(a);
            for (double z:new double[]{.25,.4,.5,.65,.8}) {
                int off=check.descend(actor.new Session(),z,false);
                int on=check.descend(actor.new Session(),z,true);
                check(on<off,"no gain at "+z+" ("+off+" vs "+on+")");
            }
            System.out.println("Planner checks passed for both approaches, jumps, terrain, permissions and fallback");
        }
    }
}
