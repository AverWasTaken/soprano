/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;

/** Mirrored dry ledges and interruption checks using the shipped launch actor. */
final class GapCheck {
    private final GridWorld grid=new GridWorld(-12,-6,-12,26,18,26);
    private final MotionSim sim=new MotionSim(grid);
    private final MotionSim emergency=new MotionSim(grid);
    private final Guide line=new Guide(12);
    private final Flight jump=new Flight(grid,line);
    private final Flight.Plan plan=new Flight.Plan();
    private final RunUp approach=new RunUp(grid,jump);
    private final CadenceModel.Session actor;
    private int flights,stops;

    GapCheck(CadenceModel.Session actor) {
        this.actor=actor;
    }

    private static Flight.Aim mouse() {
        return k -> Math.round(k.yaw()/.15f)*.15f;
    }

    private void checkStop(Body actual,Flight.Target t,int tick) {
        Body b=actual.copy();
        emergency.reset(b);
        for (int i=0;i<40;i++) {
            Keys k=jump.stopShort(b,t,GapCheck::mouse);
            if (k==null || k.jump()) break;
            boolean stopped=b.ground && k==Keys.NONE;
            b.sprint=false;
            emergency.step(new Keys(k.forward(),0,false,false,false,mouse().turn(k),0));
            if (b.horizontal || b.y<0) break;
            if (!stopped) continue;
            for (int j=0;j<24;j++) emergency.step(Keys.NONE);
            if (!b.ground || b.y!=0 || Flight.floorAt(grid,b.x,b.y,b.z)!=STONE) break;
            stops++;
            return;
        }
        throw new AssertionError("Could not brake before "+t.gap()+" tick "+tick);
    }

    private void trial(int dx,int dz,int runway,double speed) {
        trial(dx,dz,runway,speed,0,0);
    }

    private void trial(int dx,int dz,int runway,double speed,double offsetX,double offsetZ) {
        grid.clear();
        int ux=dx/5,uz=dz/5;
        for (int j=0;j<=Math.max(3,runway);j++) grid.put(-j*ux,-1,-j*uz,STONE);
        grid.put(dx,-1,dz,STONE);
        Body b=new Body();
        b.x=.5-runway*ux;
        b.z=.5-runway*uz;
        b.ground=b.vertical=true;
        b.vy=-.08*.98f;
        b.safeFallDistance=3;
        b.walkSpeed=speed;
        line.start(b.x,0,b.z);
        // A* starts at the block center. The player can be much closer to the lip.
        b.x+=offsetX;
        b.z+=offsetZ;
        for (int j=runway-1;j>=0;j--) line.add(.5-j*ux,0,.5-j*uz);
        line.add(.5+dx,0,.5+dz);
        Flight.Target t=Flight.Target.of(line,line.last(),true,grid);
        String name=t.gap()+" runway="+runway+" speed="+speed+" start="+b.x+","+b.z;
        if (t.gap()==null || jump.targets(b,line,false,candidate->true)) throw new AssertionError(name);
        if (t.gap().momentum()) {
            if (!t.equals(RunUp.ahead(b,line,grid))) throw new AssertionError("Missing runway "+name);
            Body slow=b.copy();
            slow.walkSpeed=.085;
            if (approach.choose(slow,t,actor,plan,GapCheck::mouse)) throw new AssertionError("Slowness "+name);
            Body boost=b.copy();
            boost.jumpBoost=1;
            if (approach.choose(boost,t,actor,plan,GapCheck::mouse)) throw new AssertionError("Jump Boost "+name);
            Body floating=b.copy();
            floating.slowFall=true;
            if (approach.choose(floating,t,actor,plan,GapCheck::mouse)) throw new AssertionError("Slow Falling "+name);
            grid.put(-2*ux,-1,-2*uz,AIR);
            if (approach.choose(b,t,actor,plan,GapCheck::mouse)) throw new AssertionError("Broken runway "+name);
            grid.put(-2*ux,-1,-2*uz,STONE);
            if (!approach.choose(b,t,actor,plan,GapCheck::mouse) || !plan.setupHop()
                    || plan.approach()-plan.firstJump()!=12) throw new AssertionError("Setup hop "+name);
        } else {
            float[] ranks=actor.logits(jump.observe(b,t));
            Frame frame=new Frame();
            line.update(b,grid,frame,true);
            float[] walks=new float[Action.ALL.length];
            if (jump.choose(b,t,ranks,false,plan) || jump.setup(b,t,frame,walks,ranks,false,plan,GapCheck::mouse)
                    || !jump.targets(b,line,true,candidate->jump.choose(b,candidate,ranks,true,plan,GapCheck::mouse)
                    || jump.setup(b,candidate,frame,walks,ranks,true,plan,GapCheck::mouse)) || plan.setupHop()) {
                throw new AssertionError("Single jump "+name);
            }
        }
        sim.reset(b);
        int count=0;
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            if (i<=plan.approach()) {
                grid.put(dx,-1,dz,AIR);
                if (jump.safe(b,plan,i,k,0,0)) throw new AssertionError("Missing landing "+name);
                checkStop(b,t,i);
                grid.put(dx,-1,dz,STONE);
            }
            if (!jump.safe(b,plan,i,k,0,0)) throw new AssertionError("Arc changed "+name+" tick "+i);
            if (k.jump()) count++;
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
            if (b.horizontal || b.y<0) throw new AssertionError("Impact "+name);
        }
        if (!b.ground || count!=(plan.setupHop()?2:1)) throw new AssertionError("Touchdown "+name);
        b.sprint=false;
        for (int j=0;j<24;j++) sim.step(Keys.NONE);
        if (!b.ground || b.y!=0 || Math.max(Math.abs(b.x-t.x()),Math.abs(b.z-t.z()))>.315)
            throw new AssertionError("Overshoot "+name);
        flights++;
    }

    void check() {
        for (int[] pair:new int[][]{{3,2},{4,1},{3,3},{4,2},{4,3},{5,1}}) {
            for (int side=0;side<(pair[0]==pair[1]?4:8);side++) {
                int dx=((side&1)==0 ? 1:-1)*pair[side>>2];
                int dz=((side&2)==0 ? 1:-1)*pair[1-(side>>2)];
                trial(dx,dz,0,.1f);
                if (pair[0]==4 && pair[1]==3) {
                    // Both reported ravine starts, reflected and rotated with the gap.
                    for (double[] offset:new double[][]{{.21654,.11553},{.39904,.27603}}) {
                        trial(dx,dz,0,.1f,Math.copySign(offset[side>>2],dx),Math.copySign(offset[1-(side>>2)],dz));
                    }
                }
                if (pair[0]==5) {
                    for (int runway=1;runway<=5;runway++) trial(dx,dz,runway,.1f);
                    trial(dx,dz,0,.12);
                    trial(dx,dz,0,.14);
                }
            }
        }
        System.out.println(flights+" wide jumps and "+stops+" pre-launch landing removals passed");
    }
}
