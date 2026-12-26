/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.MotionGuard.Exit.REJECT;

/** No game or model required. These checks also exercise the inference-time simulator. */
public final class SafetyCheck {
    private final GridWorld world = new GridWorld(-3,-4,-8,7,14,30);
    private final MotionGuard guard = new MotionGuard(world);
    private final Guide route = new Guide(20);
    private final Keys jump = new Keys(1,0,true,true,false,0,0);
    private final Keys run = new Keys(1,0,false,true,false,0,0);
    private final Body body = new Body();
    private int checks;

    public static void main(String[] args) {
        new SafetyCheck().runAll();
    }

    private void reset(int gap, Material floor) {
        world.clear();
        route.start(0.5,0,0.5);
        for (int z=-3; z<=16; z++) {
            if (z>=1 && z<=gap) continue;
            world.put(0,-1,z,floor);
            if (z>0) route.add(0.5,0,z+0.5);
        }
        body.x=body.z=0.5;
        body.y=0;
        body.vz=0.153;
        body.vy=-0.0784;
        body.sprint=body.ground=body.vertical=true;
    }

    private void check(String name, Keys keys, boolean accepted) {
        double z=body.z, speed=body.vz;
        MotionGuard.Exit exit=guard.assess(body,keys,0,body.y,route);
        if ((exit!=REJECT)!=accepted || body.z!=z || body.vz!=speed || body.jumpDelay!=0) {
            throw new AssertionError(name+" ("+exit+")");
        }
        checks++;
    }

    private void inputEdges() {
        reset(0,STONE);
        Keys walk = new Keys(1,0,false,false,false,0,0);
        for (int window : new int[]{0,2,3,7}) {
            Body b = body.copy();
            b.sprint = false;
            b.sprintWindow = window;
            MotionSim live = new MotionSim(world);
            live.reset(b);
            live.step(walk);
            live.step(Keys.NONE);
            Body restored = b.copy();
            MotionSim forecast = new MotionSim(world);
            forecast.reset(restored);
            forecast.step(walk);
            live.step(walk);
            if (restored.sprint != (window>2) || restored.z!=b.z || restored.vz!=b.vz) {
                throw new AssertionError("Double tap window "+window);
            }
            checks++;
        }
        Body held = body.copy();
        held.sprint=false;
        held.previousForward=true;
        held.sprintTriggerTime=5;
        MotionSim forecast = new MotionSim(world);
        forecast.reset(held);
        forecast.step(walk);
        if (held.sprint) throw new AssertionError("Held forward is not a second tap");
        checks++;

        reset(0,SLIME);
        Body landing = body.copy();
        landing.sprint=false;
        landing.previousSneak=true;
        landing.height=1.5f;
        landing.sprintTriggerTime=5;
        forecast.reset(landing);
        forecast.step(jump);
        if (landing.ground || landing.sprint || !landing.crouch || landing.sprintTriggerTime!=0
                || landing.vz>=0.2) throw new AssertionError("First jump after a cushioned landing");
        forecast.reset(landing);
        forecast.step(run);
        if (!landing.sprint || landing.crouch) throw new AssertionError("Sprint after releasing sneak");
        checks+=2;
    }

    private boolean reachesGoal(Body b, Keys k) {
        return guard.stopsAtGoal(guard.assess(b,k,0,0,route),route);
    }

    // Enter at the exact moment the connected player refused acceleration.
    // Only the first approach can coast to a precise stop. The others need
    // one brake at the bearing of travel. Each has two A* edges remaining.
    private void iceTurn(Trials.IceStart start) {
        world.clear();
        start.floor().build((x,y,z,m,level) -> world.put(x,y,z,m,level));
        Body b = new Body();
        b.ground=b.vertical=true;
        b.sprint=b.previousForward=start.name().equals("direct");
        b.x=start.x();
        b.z=start.z();
        b.vx=start.vx();
        b.vy=-0.08*0.98f;
        b.vz=start.vz();
        route.start(start.half()==2 ? -1.5 : -0.5,0,0.5);
        route.add(-0.5,0,1.5);
        route.add(0.5,0,2.5);
        Frame frame = new Frame();
        route.update(b,world,frame,true);
        Keys steer = new Keys(1,0,false,true,false,start.yaw(),0);
        if (frame.finalEdge() || guard.assess(b,steer,0,0,route)!=REJECT) {
            throw new AssertionError("Unexpected approach " + start.name());
        }
        boolean coast=reachesGoal(b,Keys.NONE);
        if (coast!=start.name().equals("distilled")) throw new AssertionError("Wrong glide " + start.name());
        Keys input=coast ? Keys.NONE : Action.BRAKE.keys(frame,b);
        if (!reachesGoal(b,input)) throw new AssertionError("Missed a safe stop " + start.name());
        if (!coast && reachesGoal(b,new Keys(-1,0,false,false,false,90,0))) {
            throw new AssertionError("The effective yaw matters when braking");
        }
        Body moving=b.copy();
        MotionSim sim=new MotionSim(world);
        sim.reset(moving);
        moving.sprint=false;
        sim.step(input);
        for (int t=1; t<64; t++) sim.step(Keys.NONE);
        if (!moving.ground || Math.hypot(moving.x-0.5,moving.z-2.5)>0.32) {
            throw new AssertionError("Failed to stop at the goal " + start.name());
        }
        world.put(0,-1,2,AIR);
        if (reachesGoal(b,input)) throw new AssertionError("Missing landing");
        world.put(0,-1,2,BLUE_ICE);
        route.start(-0.5,0,1.5);
        route.add(0.5,1,2.5);
        if (reachesGoal(b,input)) throw new AssertionError("Wrong goal height");
        checks+=coast ? 6 : 7;
    }

    // An actual second approach to the narrow ice finish. Also mirror the
    // lateral offset and velocity to check the opposite turn.
    private void iceDrift(int side) {
        Trials.IceStart start=Trials.OFFSET;
        world.clear();
        start.floor().build((x,y,z,m,level) -> world.put(x,y,z,m,level));
        Body b=new Body();
        b.ground=b.vertical=b.sprint=b.previousForward=true;
        b.x=0.5+side*(start.x()-0.5);
        b.z=start.z();
        b.vx=side*start.vx();
        b.vy=-0.08*0.98f;
        b.vz=start.vz();
        route.start(0.5-side,0,0.5);
        route.add(0.5-side,0,1.5);
        route.add(0.5,0,2.5);
        Frame frame=new Frame();
        route.update(b,world,frame,true);
        Keys refused=new Keys(1,0,false,true,false,side*start.yaw(),0);
        if (guard.assess(b,refused,0,0,route)!=REJECT || reachesGoal(b,Keys.NONE)) {
            throw new AssertionError("Offset approach should need a correction");
        }
        Keys steer=guard.steerAfterCoast(b,route);
        if (steer==null || Math.abs(side*steer.yaw()+107.01516)>0.001 || reachesGoal(b,Action.BRAKE.keys(frame,b))
                || !reachesGoal(b,steer)) throw new AssertionError("Failed to correct lateral drift");
        b.sprintAllowed=false;
        reachesGoal(b,Keys.NONE);
        Keys walk=guard.steerAfterCoast(b,route);
        if (walk==null || walk.sprint() || reachesGoal(b,walk)) throw new AssertionError("Sprint permission");
        world.put(0,-1,2,AIR);
        if (reachesGoal(b,steer)) throw new AssertionError("Steering over missing support");
        checks+=5;
    }

    private void fastIceDrift() {
        Trials.Trial trial=Trials.roofApproach("coast", t -> Keys.NONE);
        world.clear();
        trial.terrain().build((x,y,z,m,level) -> world.put(x,y,z,m,level));
        Body b=new Body();
        b.ground=b.vertical=b.sprint=b.previousForward=true;
        b.x=trial.x();
        b.z=trial.z();
        b.vx=trial.initialVx();
        b.vy=trial.initialVy();
        b.vz=trial.initialVz();
        route.start(-0.5,0,-4.5);
        for (int z=-4; z<2; z++) route.add(-0.5,0,z+0.5);
        route.add(0.5,0,2.5);
        Frame frame=new Frame();
        route.update(b,world,frame,true);
        if (guard.assess(b,jump,0,0,route)!=REJECT || reachesGoal(b,Keys.NONE)) {
            throw new AssertionError("Unsafe jump at tunnel exit");
        }
        Keys steer=guard.steerAfterCoast(b,route);
        if (steer==null || Math.abs(steer.yaw()+105.342)>0.001) throw new AssertionError("Missing steer");
        MotionGuard.Exit first=guard.assess(b,steer,0,0,route);
        double error=guard.stopError(route);
        if (guard.stopsAtGoal(first,route) || !guard.canAlignTwice(first,b,steer,0,0,route)
                || guard.stopError(route)!=error || guard.canAlignTwice(REJECT,b,steer,0,0,route)) {
            throw new AssertionError("Each steering input needs its own safe exit");
        }
        MotionSim sim=new MotionSim(world);
        sim.reset(b);
        sim.step(steer);
        route.update(b,world,frame,true);
        if (reachesGoal(b,Keys.NONE)) throw new AssertionError("One correction should stop short");
        Keys next=guard.steerAfterCoast(b,route);
        if (next==null || !reachesGoal(b,next)) throw new AssertionError("Second correction missed");
        world.put(0,-1,2,LAVA);
        if (guard.assess(b,next,0,0,route)!=REJECT) throw new AssertionError("Missed a changed landing");
        checks+=8;
    }

    private void slowIceDrift() {
        Trials.Trial trial=Trials.slowApproach("coast", t -> Keys.NONE);
        world.clear();
        trial.terrain().build((x,y,z,m,level) -> world.put(x,y,z,m,level));
        Body b=new Body();
        b.ground=b.vertical=true;
        b.x=trial.x();
        b.z=trial.z();
        b.vx=trial.initialVx();
        b.vy=trial.initialVy();
        b.vz=trial.initialVz();
        route.start(0.5,0,1.5);
        route.add(0.5,0,2.5);
        Frame frame=new Frame();
        route.update(b,world,frame,true);
        if (!frame.finalEdge() || reachesGoal(b,Keys.NONE)
                || guard.stopError(route)<0.5) throw new AssertionError("Slow drift out of the goal");
        Keys brake=guard.goalBrake(b,route);
        if (brake==null || !reachesGoal(b,brake)) throw new AssertionError("Missed the last safe brake");
        b.z-=0.1;
        guard.assess(b,Keys.NONE,0,0,route);
        if (guard.goalBrake(b,route)!=null) throw new AssertionError("Unnecessary slow correction inside the goal");
        b.z=2.1;
        b.vz=-0.03;
        guard.assess(b,Keys.NONE,0,0,route);
        brake=guard.goalBrake(b,route);
        if (brake==null || guard.assess(b,brake,0,0,route)==REJECT || guard.stopError(route)>=0.5) {
            throw new AssertionError("Reverse slide");
        }
        b.z=1.5;
        b.vz=0.03;
        guard.assess(b,Keys.NONE,0,0,route);
        if (guard.goalBrake(b,route)!=null) throw new AssertionError("Still approaching the goal");
        checks+=5;
    }

    // LocalPlayer at tick 264 of the 26.4 horseshoe trip, translated to
    // the origin. The jump clears a step but then sinks into a pocket one
    // block below takeoff, two below its rim. The fourth side is a ravine.
    private void raisedCorner(int sign) {
        world.clear();
        for (int x=-3; x<0; x++) world.put(x,-1,0,STONE);
        for (int x=0; x<=2; x++) {
            for (int h=-2; h<=0; h++) {
                if (x!=1 || h==-2) world.put(x,h,0,STONE);
                world.put(x,h,sign,STONE);
            }
        }
        route.start(-1.5,0,0.5);
        route.add(-0.5,0,0.5);
        route.add(0.5,1,0.5);
        route.add(1.5,1,0.5+sign);
        route.add(2.5,1,0.5);
        route.add(3.5,1,0.5-sign);
        Body b = new Body();
        b.x=-1.08276134976455;
        b.z=0.5+sign*0.01852195759676;
        b.vx=0.1360236386168566;
        b.vy=-0.0784000015258789;
        b.vz=sign*0.00164503450839027;
        b.ground=b.vertical=b.previousForward=true;
        Keys leap = new Keys(1,0,true,true,false,-90f-sign*1.46f,0);
        if (guard.assess(b,leap,-45,0,route)!=REJECT) throw new AssertionError("Landing in a pocket below the bend");
        world.put(1,-2,-sign,STONE);
        if (guard.assess(b,leap,-45,0,route)==REJECT) throw new AssertionError("Blocked a shortcut with a flat exit");
        world.put(1,-1,-sign,STONE);
        if (guard.assess(b,leap,-45,0,route)==REJECT) throw new AssertionError("Blocked an ordinary step out");
        Body pocket = new Body();
        pocket.x=1.5;
        pocket.y=-1;
        pocket.z=0.5;
        pocket.ground=true;
        world.put(1,1,0,STONE);
        if (guard.assess(pocket,Keys.NONE,0,-1,route)!=REJECT) throw new AssertionError("Jump out through a low roof");
        world.put(1,1,0,AIR);
        world.put(1,-1,-sign,LAVA);
        if (guard.assess(b,leap,-45,0,route)!=REJECT) throw new AssertionError("Lava as the only exit");
        checks+=5;
    }

    private void plannedDrops() {
        for (int depth=2;depth<=3;depth++) {
            world.clear();
            route.start(0.5,0,0.5);
            world.put(0,-1,0,STONE);
            for (int i=1;i<=12;i++) {
                world.put(0,-1-depth,i,STONE);
                route.add(0.5,-depth,i+0.5);
            }
            Body b=new Body();
            b.ground=true;
            b.x=0.5;
            b.z=0.99;
            b.vz=0.153;
            b.vy=-0.0784;
            MotionGuard permitted=new MotionGuard(world,true,route,depth);
            Body lip=b.copy();
            lip.z=0.776;
            lip.vz=0;
            Keys walk=new Keys(1,0,false,false,false,0,0);
            if (permitted.assess(lip,walk,0,0,route)!=MotionGuard.Exit.STEP) throw new AssertionError("stuck above "+depth);
            MotionSim sim=new MotionSim(world);
            sim.reset(lip);
            for (int t=0;t<32;t++) {
                Keys k=lip.ground && lip.y==0 ? walk : Keys.NONE;
                if (permitted.assess(lip,k,0,0,route)==REJECT) throw new AssertionError("walk-off lost at tick "+t);
                sim.step(k,0);
            }
            if (!lip.ground || lip.y!=-depth || lip.z<=1) throw new AssertionError("missed walk-off");
            checks+=2;
            if (permitted.assess(b,run,0,0,route)==REJECT) throw new AssertionError("planned walk-off "+depth);
            world.put(0,-depth,1,SNOW_1);
            if (permitted.assess(b,run,0,0,route)==REJECT) throw new AssertionError("thin snow on walk-off "+depth);
            if (new MotionGuard(world,true,route,depth-1).assess(b,run,0,0,route)!=REJECT) {
                throw new AssertionError("fall exceeds limit");
            }
            world.put(0,-depth,1,SNOW_2);
            if (permitted.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("raised landing under snow");
            world.put(0,-depth,1,AIR);
            checks+=2;
            if (permitted.assess(b,jump,0,0,route)!=REJECT) throw new AssertionError("jump above fall limit");
            for (Material surface:new Material[]{AIR, LAVA, WATER, UNKNOWN, SLIME, FENCE}) {
                world.put(0,-depth-1,1,surface);
                if (permitted.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("changed ledge "+surface);
                Body rest=b.copy();
                rest.z=0.776;
                rest.vz=0;
                if (permitted.assess(rest,walk,0,0,route)!=REJECT) throw new AssertionError("step over "+surface);
                checks++;
            }
            world.put(0,-depth-1,1,STONE);
            world.put(0,-depth,1,LAVA);
            if (permitted.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("lava in landing");
            checks+=10;
        }
    }

    // Reproduce the three narrow, two-block drops at the forest ravine.
    private void cascade() {
        GridWorld stairs=new GridWorld(-3,-9,-3,7,16,16);
        Guide line=new Guide(9);
        line.start(0.5,0,0.5);
        for (int i=0;i<=7;i++) {
            int y=-2*Math.min(i,3);
            for (int j=-8;j<y;j++) stairs.put(0,j,i,STONE);
            if (i>0) line.add(0.5,y,i+0.5);
        }
        MotionGuard safety=new MotionGuard(stairs,true,line,3);
        MotionSim sim=new MotionSim(stairs);
        for (int s=0;s<10;s++) {
            Body b=new Body();
            b.x=0.5;
            b.z=0.7+s*0.02;
            b.ground=true;
            b.vy=-0.0784;
            Guide path=line.fork();
            sim.reset(b);
            Frame frame=new Frame();
            int ledges=0;
            double floor=0;
            for (int tick=0;tick<75 && ledges!=3;tick++) {
                path.update(b,stairs,frame,true);
                Keys step=null;
                for (Action a:new Action[]{Action.WALK,Action.SPRINT,Action.COAST,Action.BRAKE}) {
                    Keys candidate=a.keys(frame,b);
                    if (safety.assess(b,candidate,0,floor,path)!=REJECT) {
                        step=candidate;
                        break;
                    }
                }
                if (step==null) throw new AssertionError("no exit on descent "+s+" at "+b.z);
                if (!step.sprint()) b.sprint=false;
                sim.step(step,0);
                if (b.ground && b.y<floor) {
                    if (b.y!=floor-2) throw new AssertionError("skipped ledge");
                    floor=b.y;
                    ledges++;
                }
            }
            if (ledges!=3) throw new AssertionError("stalled on descent "+s+" at "+b.z);
            checks++;
        }
    }

    private void current() {
        // Seven naturally draining levels on a flat bed. Even from rest
        // the current alone carries the player most of the way across.
        world.clear();
        route.start(0.5,0,0.5);
        for (int z=0;z<=13;z++) {
            world.put(0,-1,z,STONE);
            if (z>0) route.add(0.5,0,z+0.5);
            if (z>0 && z<=7) world.put(0,0,z,WATER,z);
        }
        Body b=new Body();
        b.x=0.5;
        b.z=1.5;
        b.water=b.ground=b.vertical=true;
        b.vy=-0.005;
        MotionGuard plain=new MotionGuard(world,true,route,3,new Passages(world,route));
        Passages passage=new Passages(world,route,true);
        MotionGuard ford=new MotionGuard(world,true,route,3,passage);
        if (plain.assess(b,Keys.NONE,0,0,route)!=REJECT || ford.assess(b,Keys.NONE,0,0,route)!=MotionGuard.Exit.RELEASE
                || ford.stopError(route)>6.5) throw new AssertionError("project the entire current");
        checks+=3;
        for (Material m:new Material[]{WATER,AIR,LAVA,HONEY,UNKNOWN,SLIME}) {
            world.put(0,-1,6,m);
            if (ford.assess(b,Keys.NONE,0,0,route)!=REJECT) throw new AssertionError("drifting toward "+m);
            checks++;
        }
        world.put(0,-1,6,STONE);
        for (int level:new int[]{0,3,7,8,MotionWorld.BUBBLE_UP,MotionWorld.BUBBLE_DOWN}) {
            world.put(0,0,5,WATER,level);
            if (ford.assess(b,Keys.NONE,0,0,route)!=REJECT) throw new AssertionError("changed current "+level);
            checks++;
        }
        world.put(0,0,5,WATER,5);
        for (Material m:new Material[]{LAVA,UNKNOWN,WATER,STONE}) {
            world.put(0,1,6,m);
            if (ford.assess(b,Keys.NONE,0,0,route)!=REJECT) throw new AssertionError("flooded channel "+m);
            checks++;
        }
        world.put(0,1,6,AIR);
        b.z=8.4; // Already over the bank when the tick ends.
        if (!ford.wading(b,0.5,0,8.2) || ford.wading(b,0.5,0,9.5)) throw new AssertionError("last wet tick");
        world.put(0,-1,8,AIR);
        if (ford.wading(b,0.5,0,8.2)) throw new AssertionError("missing bank");
        checks+=3;

        // At rest against the far wall, the only escape is along the
        // last wet strip to the bank. Removing its floor must veto it.
        world.clear();
        route.start(0.5,0,0.5);
        for (int z=0;z<=11;z++) {
            if (z>0) route.add(0.5,0,z+0.5);
            for (int x=-1;x<=2;x++) {
                world.put(x,-1,z,STONE);
                if (z>=1 && z<=7) world.put(x,0,z,WATER,5+x);
            }
            world.put(3,0,z,STONE);
            world.put(3,1,z,STONE);
        }
        b.x=2.7;
        b.z=4.5;
        b.waterEfficiency=1;
        MotionGuard side=new MotionGuard(world,true,route,3,new Passages(world,route,true));
        if (side.assess(b,Keys.NONE,0,0,route)!=MotionGuard.Exit.RELEASE) throw new AssertionError("side bank");
        for (int z:new int[]{2,6}) world.put(2,-1,z,AIR);
        if (side.assess(b,Keys.NONE,0,0,route)!=REJECT) throw new AssertionError("isolated on wet strip");
        checks+=2;
    }

    private void shallowWater() {
        world.clear();
        route.start(0.5,0,0.5);
        for (int i=-1;i<=16;i++) {
            boolean wet=i>0 && i<=9;
            world.put(0,wet ? -2 : -1,i,STONE);
            if (wet) world.put(0,-1,i,WATER);
            if (i>0) route.add(0.5,wet ? -1:0,i+0.5);
        }
        Body b=new Body();
        b.x=0.5;
        b.z=0.8;
        b.ground=true;
        b.vy=-0.0784;
        b.vz=0.14;
        Passages channel=new Passages(world,route);
        MotionGuard wade=new MotionGuard(world,true,route,3,channel);
        if (guard.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("incidental water");
        if (wade.assess(b,run,0,0,route)==REJECT) throw new AssertionError("shallow crossing");
        world.put(0,-1,1,WATER,3);
        if (wade.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("flowing water");
        world.put(0,-1,1,WATER);
        for (Material m:new Material[]{WATER,AIR,LAVA,SLIME,UNKNOWN}) {
            world.put(0,-2,1,m);
            if (wade.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("lost channel floor "+m);
            checks++;
        }
        world.put(0,-2,1,STONE);
        world.put(0,0,1,WATER);
        if (wade.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("flooded");
        world.put(0,0,1,AIR);
        world.put(0,1,1,STONE);
        if (wade.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("water under low roof");
        checks+=5;
    }

    private void ladders() {
        for (int height=2; height<=6; height++) {
            world.clear();
            route.start(0.5,0,0.5);
            world.put(0,-1,0,STONE);
            world.put(0,-1,1,STONE);
            for (int i=0;i<height;i++) {
                world.put(0,i,1,LADDER);
                world.put(0,i,2,STONE);
                route.add(0.5,i+1,1.5);
            }
            for (int z=2;z<=6;z++) {
                world.put(0,height-1,z,STONE);
                route.add(0.5,height,z+0.5);
            }
            Passages shaft=new Passages(world,route);
            MotionGuard climb=new MotionGuard(world,true,route,3,shaft);
            Body b=new Body();
            b.x=0.5;
            b.z=0.82;
            b.ground=true;
            b.vy=-0.0784;
            b.vz=0.11;
            if (guard.assess(b,run,0,0,route)!=REJECT) throw new AssertionError("unplanned ladder");
            if (climb.assess(b,run,0,0,route)==REJECT) throw new AssertionError("ladder approach "+height);
            b.z=1.5;
            b.y=height-0.55;
            b.ground=false;
            b.climbing=true;
            b.vy=0.1176;
            if (!climb.onLadder(b) || !shaft.rung(0,height-1,1)
                    || shaft.rung(0,height,1) || shaft.rung(1,0,1)) throw new AssertionError("rung extent");
            // Measured at the last rung in 26.4. Releasing the stroke
            // here leaves the center over the shaft and loses the climb.
            b.climbing=false;
            b.z=2-0.1875-0.3f;
            b.y=height+0.1168;
            b.vy=0.0368;
            b.vz=0;
            if (climb.assess(b,run,0,height-0.0008,route)==REJECT) throw new AssertionError("top exit "+height);
            checks+=4;
            for (int[] cell:new int[][]{{1,1},{-1,1},{0,2},{height-1,2},{height,1},{height+1,2}}) {
                int y=cell[0],z=cell[1];
                Material before=world.at(0,y,z);
                world.put(0,y,z,before==AIR ? STONE : AIR);
                if (climb.onLadder(b) || new Passages(world,route).aboveRung(b)) {
                    throw new AssertionError("broken ladder at "+y+","+z);
                }
                world.put(0,y,z,before);
                checks++;
            }
        }
    }

    private void iceLip() {
        for (Material ice : new Material[]{ICE, PACKED_ICE, BLUE_ICE}) {
            reset(3,ice);
            Body b=body.copy();
            b.z=1.21;
            MotionSim live=new MotionSim(world);
            live.reset(b);
            live.step(run);
            if (!b.ground || !b.supported || b.z<=1.3 || b.supportZ!=0) {
                throw new AssertionError("last contact on "+ice);
            }
            // The player no longer overlaps the lip. A new forecast must
            // still receive the same last tick of ice acceleration and drag.
            MotionSim sim=new MotionSim(world);
            Body next=b.copy();
            sim.reset(next);
            sim.step(run);
            live.step(run);
            if (b.ground || next.supported || next.vz!=b.vz || next.z!=b.z || next.y!=b.y) {
                throw new AssertionError("lost ground friction on "+ice);
            }
            checks+=2;
        }
    }

    private void runAll() {
        iceLip();
        reset(0,DIRT_PATH);
        body.y=-1.0/16;
        check("sprint on a dirt path",run,true);
        check("jump on a dirt path",jump,true);
        reset(0,FARMLAND);
        body.y=-1.0/16;
        check("walk across farmland",run,true);
        check("do not trample farmland",jump,false);
        for (Material cover:new Material[]{CARPET,SNOW_1,SNOW_2,SNOW_3}) {
            reset(0,STONE);
            for (int i=1;i<8;i++) world.put(0,0,i,cover);
            check("enter "+cover,run,cover!=SNOW_3);
        }
        reset(0,STONE);
        ladders();
        shallowWater();
        current();
        cascade();
        plannedDrops();
        raisedCorner(1);
        raisedCorner(-1);
        slowIceDrift();
        for (Trials.IceStart start : Trials.ICE_STOPS) iceTurn(start);
        iceDrift(1);
        iceDrift(-1);
        fastIceDrift();
        inputEdges();
        reset(0,STONE);
        check("sprint jump with clear landing",jump,true);
        check("normal walking",run,true);
        check("turn over void",new Keys(1,0,true,true,false,90,0),false);
        for (int z=1;z<17;z++) world.put(0,-1,z,AIR);
        check("no landing",jump,false);
        check("momentum over lip",run,false);
        reset(0,STONE);
        world.put(0,-1,1,AIR);
        check("unplanned pit",jump,false);
        reset(2,STONE);
        check("approved gap and runway",jump,true);
        if (guard.assess(body,run,0,0,route)!=MotionGuard.Exit.BRAKE) {
            throw new AssertionError("Last safe approach tick requires a brake");
        }
        body.z=0.78;
        check("walking over approved gap",run,false);
        body.z=0.5;
        world.put(0,-1,2,LAVA);
        check("jump over lava",jump,false);
        reset(0,STONE);
        world.put(1,-1,1,LAVA);
        check("clear lane beside lava",run,true);
        body.x=.63;
        check("too close to lava while crossing",run,false);
        reset(0,STONE);
        Body rise=body.copy();
        MotionSim proof=new MotionSim(world);
        proof.reset(rise);
        double apex=0;
        for(int i=0;i<12;i++) {
            proof.step(i==0?jump:run,0);
            apex=Math.max(apex,rise.y);
        }
        if (Math.abs(apex-1.2522)>.0001) throw new AssertionError("jump apex "+apex);
        for(int drop=-1;drop<=3;drop++) {
            if(Body.safeJumpDrop(drop)!=rise.safeFall(apex+drop,18)) throw new AssertionError("drop "+drop);
            checks++;
        }
        reset(0,STONE);
        world.put(0,0,2,UNKNOWN);
        check("unloaded or avoided cell",jump,false);
        reset(0,STONE);
        world.put(0,0,1,COBWEB);
        check("contact with a web",run,false);
        reset(0,SLIME);
        check("cushioned slime landing",jump,true);
        if (guard.assess(body,jump,0,0,route)!=MotionGuard.Exit.CUSHION) {
            throw new AssertionError("Jump needs to suppress the rebound");
        }
        reset(0,ICE);
        body.vz=0.27;
        check("ice with room to stop",run,true);
        for (int z=3;z<17;z++) world.put(0,-1,z,AIR);
        check("slide beyond the destination",run,false);
        reset(0,BLUE_ICE);
        route.start(0.5,0,0.5);
        route.add(0.5,0,1.5);
        body.z=0.93;
        body.vz=0.125;
        check("entering a goal while sliding",Keys.NONE,true);
        double drift=guard.stopError(route);
        if (guard.goalBrake(body,route)==null || drift<=0.5) throw new AssertionError("Missed a slide through the goal");
        check("blue ice goal brake",new Keys(-1,0,false,false,false,0,0),true);
        if (guard.stopError(route)>=drift) throw new AssertionError("Brake should reduce the slide");
        reset(0,STONE);
        world.put(0,-1,1,SLAB);
        body.z=0.93;
        check("stop on a lower slab",run,true);
        reset(0,STONE);
        route.start(0.5,0,0.5);
        for (int z=1;z<=16;z++) {
            int y=-Math.min(z,2);
            world.put(0,-1,z,AIR);
            world.put(0,y-1,z,STONE);
            route.add(0.5,y,z+0.5);
        }
        body.z=2.34;
        body.y=-0.4;
        body.fallDistance=0.4;
        body.vy=-0.304;
        body.ground=false;
        if (guard.assess(body,run,0,0,route)==REJECT
                || new MotionGuard(world,false).assess(body,run,0,0,route)!=REJECT) {
            throw new AssertionError("A second descent requires permission");
        }
        checks+=2;
        body.fallDistance=1.6;
        if (guard.assess(body,run,0,0,route)!=REJECT) throw new AssertionError("Lost the fall before this tick");
        body.fallDistance=0.4;
        route.start(0.5,0,0.5);
        for (int z=1;z<=16;z++) route.add(0.5,0,z+0.5);
        if (guard.assess(body,run,0,0,route)!=REJECT) throw new AssertionError("Unplanned second drop");
        checks+=2;
        // A safe shortcut can put the player on the other side of a pillar
        // from an advisory waypoint. It must still see the clear exit.
        world.clear();
        for (int x=-2; x<=3; x++) for (int z=-1; z<=6; z++) world.put(x,-1,z,STONE);
        world.put(0,0,0,STONE);
        world.put(0,1,0,STONE);
        Body corner = new Body();
        corner.x = 1+0.3f;
        corner.z = 0.5;
        corner.ground = true;
        Frame observation = new Frame();
        observation.point(0,-0.5,0,-0.5);
        observation.point(1,-0.5,0,0.5);
        observation.point(2,-0.5,0,1.5);
        observation.point(3,0.5,0,2.5);
        observation.point(4,1.5,0,3.5);
        observation.point(5,2.5,0,4.5);
        observation.observe(corner,world,5,true);
        if (observation.line != 5) throw new AssertionError("Blocked an exit away from the pillar");
        observation.observe(corner,world,3,true);
        if (observation.line != 1) throw new AssertionError("Cut through a pillar");
        checks+=2;
        // Below an outside stair corner, the nearest horizontal segment
        // is on the upper level. It becomes reachable after the jump.
        world.clear();
        for (int x=-2; x<=1; x++) world.put(x,-1,0,STONE);
        world.put(0,0,1,STONE);
        world.put(-1,1,1,STONE);
        route.start(0.5,0,0.5);
        route.add(0.5,1,1.5);
        route.add(-0.5,2,1.5);
        route.add(-1.5,2,1.5);
        corner.x=-0.46;
        corner.z=0.7;
        route.update(corner,world,observation,false);
        if (route.index()!=0) throw new AssertionError("Lost the lower stair");
        corner.y=1.15;
        corner.ground=false;
        route.update(corner,world,observation,false);
        if (route.index()!=0) throw new AssertionError("Skipped a stair before crossing its edge");
        corner.x=0.5;
        corner.y=1;
        corner.z=1.5;
        corner.ground=true;
        route.update(corner,world,observation,false);
        if (route.index()!=1) throw new AssertionError("Did not advance after climbing");
        checks+=3;
        // An elbow with two rises needs the boost toward the landing.
        // On level corners and in midair LEAP keeps its normal bearing.
        for (int sign : new int[]{-1,1}) {
            reset(0,STONE);
            world.put(sign,0,1,STONE);
            world.put(sign*2,1,1,STONE);
            observation.point(0,0.5,0,0.5);
            observation.point(1,0.5,0,1.5);
            observation.point(2,0.5+sign,1,1.5);
            observation.point(3,0.5+sign*2,2,1.5);
            observation.observe(body,world,3,true);
            if (Action.LEAP.keys(observation,body).yaw()*sign > -45) throw new AssertionError("Missed stair turn");
            body.ground=false;
            if (Action.LEAP.keys(observation,body).yaw()!=observation.yaw) throw new AssertionError("Turned boost in flight");
            body.ground=true;
            observation.point(3,0.5+sign*2,1,1.5);
            observation.observe(body,world,3,true);
            if (Action.LEAP.keys(observation,body).yaw()!=observation.yaw) throw new AssertionError("Unexpected single-rise turn");
            checks+=3;
        }
        System.out.println(checks+" landing and hazard checks passed");
    }
}
