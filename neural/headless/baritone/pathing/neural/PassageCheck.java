/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;

/** Drive a shallow crossing or ladder end to end with the deployed walking
 * actor. No instructor, forced action sequence, Flight or stock movement. */
final class PassageCheck {
    private final GridWorld world=new GridWorld(-5,-4,-4,11,16,41);
    private final Guide route=new Guide(48);
    private final Frame frame=new Frame();

    private void course(int height) {
        world.clear();
        route.start(0.5,0,0.5);
        for (int z=-3; z<=35; z++) {
            boolean wet=height==0 && z>=7 && z<=14;
            int y=wet ? -1 : z>=14 ? height : 0;
            for (int x=-3;x<=3;x++) {
                world.put(x,-2,z,STONE);
                world.put(x,-1,z,wet ? WATER : STONE);
                for (int i=0;i<y;i++) world.put(x,i,z,STONE);
            }
            if (height>0 && z==13) {
                for (int i=0;i<height;i++) {
                    world.put(0,i,z,LADDER);
                    route.add(0.5,i+1,z+0.5);
                }
            } else if (z>0 && z<=(height==0 ? 25:31)) {
                route.add(0.5,y,z+0.5);
            }
        }
    }

    private void traverse(CadenceModel.Session actor,int height,float efficiency) {
        course(height);
        Passages passages=new Passages(world,route);
        MotionGuard guard=new MotionGuard(world,true,route,3,passages);
        MotionSim sim=new MotionSim(world);
        Body b=new Body();
        b.x=b.z=0.5;
        b.ground=b.vertical=true;
        b.vy=-0.0784;
        b.waterEfficiency=efficiency;
        sim.reset(b);
        double floor=0,high=0;
        int contacts=0,inside=0;
        String label=height==0 ? "channel efficiency "+efficiency : "ladder height "+height;
        for (int t=0;t<190;t++) {
            if (b.ground || b.climbing) floor=b.y;
            if (b.water || b.climbing) inside++;
            if (b.horizontal) contacts++;
            if (b.climbing) {
                if (b.y<high-0.75) throw new AssertionError("slid back on "+label+" at "+t);
                high=Math.max(high,b.y);
            }
            route.update(b,world,frame,true);
            if (frame.settled(b)) {
                if (inside==0 || height==0 && contacts>0) {
                    throw new AssertionError(label+" inside="+inside+" contacts="+contacts);
                }
                return;
            }
            float[] scores=actor.logits(frame.vector);
            boolean stroke=guard.needsStroke(b,frame);
            Action candidate;
            Keys keys=null;
            while ((candidate=Action.take(scores))!=null) {
                Keys k=candidate.keys(frame,b);
                if (!candidate.usable(b,k,stroke) || guard.assess(b,k,0,floor,route)==MotionGuard.Exit.REJECT) continue;
                keys=k;
                break;
            }
            if (keys==null) throw new AssertionError("no input on "+label+" at "+t);
            if (!keys.sprint()) b.sprint=false;
            sim.step(keys,0);
        }
        throw new AssertionError("failed to settle on "+label+" at "+b.y+", "+b.z);
    }

    private void current(CadenceModel.Session actor,int direction,int depth,float efficiency) {
        world.clear();
        route.start(0.5,depth,0.5);
        for (int z=-3;z<=26;z++) {
            for (int x=-4;x<=4;x++) {
                for (int y=-1;y<(z<6?depth:0);y++) world.put(x,y,z,STONE);
                // An inlet under the approach must not be mistaken for
                // water at foot height. The bank above it is solid stone.
                if (depth==2 && z==5) world.put(x,0,z,WATER);
                if (z<6 || z>12) continue;
                int level=direction==0 ? z-5:4+direction*x;
                if (level<=7) world.put(x,0,z,WATER,Math.max(1,level));
            }
            if (z>0 && z<=19) route.add(0.5,z<6?depth:0,z+0.5);
        }
        Body b=new Body();
        b.x=b.z=0.5;
        b.y=depth;
        b.vy=-.0784;
        b.vertical=b.ground=true;
        b.waterEfficiency=efficiency;
        MotionSim sim=new MotionSim(world);
        sim.reset(b);
        MotionGuard guard=new MotionGuard(world,true,route,3,new Passages(world,route,true));
        int wet=0;
        double floor=depth;
        String label="ford direction="+direction+" drop="+depth+" efficiency="+efficiency;
        for (int i=0;i<300;i++) {
            if (b.ground) floor=b.y;
            route.update(b,world,frame,true);
            if (frame.settled(b)) {
                if (wet==0 || b.water) throw new AssertionError("missing current "+label);
                return;
            }
            float[] scores=actor.logits(frame.vector);
            boolean stroke=guard.needsStroke(b,frame);
            Action action;
            Keys keys=null;
            while ((action=Action.take(scores))!=null) {
                Keys k=action.keys(frame,b);
                if (!action.usable(b,k,stroke) || guard.assess(b,k,k.yaw(),floor,route)==MotionGuard.Exit.REJECT) continue;
                keys=k;
                break;
            }
            if (keys==null) throw new AssertionError("no input on "+label+" tick="+i);
            if (!keys.sprint()) b.sprint=false;
            sim.step(keys);
            if (b.water) wet++;
            if (b.y<0 || b.swim || b.horizontal) throw new AssertionError("bad landing "+label+" tick="+i);
        }
        throw new AssertionError("timed out on "+label+" at "+b.x+","+b.y+","+b.z);
    }

    static void check(CadenceModel actor) {
        var policy=actor.new Session();
        PassageCheck test=new PassageCheck();
        for (float efficiency:new float[]{0,1f/3,2f/3,1}) test.traverse(policy,0,efficiency);
        for (int height=2;height<=6;height++) test.traverse(policy,height,0);
        for (int dir:new int[]{0,-1,1}) {
            for (int drop=0;drop<=2;drop++) {
                for (float efficiency:new float[]{0,1f/3,2f/3,1}) test.current(policy,dir,drop,efficiency);
            }
        }
        System.out.println("Cadence cleared four banks and 36 currents without side contact and climbed five ladders");
    }
}
