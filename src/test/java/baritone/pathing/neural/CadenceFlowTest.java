/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import org.junit.Test;

import static baritone.pathing.neural.Material.*;
import static org.junit.Assert.*;

/** Keep sprint through a jump, and keep both feet down beside a bend. */
public class CadenceFlowTest {
    /** The floor rises a block at z=3. Tread is how many blocks follow before 'after' takes over. */
    private static class Step implements MotionWorld {
        int tread=8;
        boolean wall, roof;
        Material side=STONE;

        public Material at(int x,int y,int z) {
            if (z<3) return y==-1 ? STONE : roof && y==2 ? STONE : AIR;
            if (z<3+tread) return y==0 ? x==0 ? STONE : side : y==-1 ? STONE : roof && y==3 ? STONE : AIR;
            return wall && y<4 ? STONE : AIR;
        }

        public void boxes(int x,int y,int z,BoxList boxes) {
            if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static Guide climb(int tread) {
        Guide g=new Guide(24);
        g.start(.5,0,.5);
        for (int z=1;z<3+tread;z++) g.add(.5,z<3 ? 0 : 1,z+.5);
        return g;
    }

    private static Body runner(double z,double speed) {
        Body b=new Body();
        b.x=.5;
        b.z=z;
        b.vz=speed;
        b.vy=-.0784;
        b.sprint=b.ground=b.previousForward=true;
        return b;
    }

    // Rank a backward tap first, that is what used to win.
    private static float[] braking() {
        float[] scores=new float[Flight.ACTIONS];
        scores[3]=10;
        return scores;
    }

    private static boolean launch(MotionWorld w,Body b,Guide g,Flight.Plan plan) {
        Flight f=new Flight(w,g);
        return f.targets(b,g,false,t -> f.choose(b,t,braking(),true,plan));
    }

    private static double fly(MotionWorld w,Body b,Flight.Plan plan,Flight f) {
        MotionSim sim=new MotionSim(w);
        sim.reset(b);
        double start=b.y;
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            assertTrue(f.safe(b,plan,i,k,0,start));
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
            assertFalse(b.horizontal);
            if (i>plan.approach()) assertTrue("tick "+i,k.forward()==1 && b.sprint);
        }
        assertTrue(b.ground && b.y==start+1);
        return b.vz;
    }

    @Test public void sprintThroughARiseOntoALongTread() {
        for (double z:new double[]{.35,.45,.55}) for (double speed:new double[]{.265,.286}) {
            Step w=new Step();
            Guide g=climb(8);
            Body b=runner(z,speed);
            Flight.Plan plan=new Flight.Plan();
            assertTrue(launch(w,b,g,plan));
            assertTrue(plan.target.runout());
            for (int i=0;i<plan.length;i++) assertTrue(plan.inputs[i].sprint() && plan.inputs[i].forward()==1);
            assertTrue(fly(w,b,plan,new Flight(w,g))>.25);
        }
    }

    @Test public void useTheLastCellOnlyWithNoLipBehindIt() {
        Step w=new Step();
        w.tread=3;
        Guide g=climb(3);
        Body b=runner(.65,.286);
        double[] end={0};
        Flight f=new Flight(w,g);
        w.wall=true;
        f.targets(b,g,false,t -> {if (t.runout()) end[0]=t.nextZ(); return false;});
        assertEquals(6,end[0],0);
        w.wall=false;
        f.targets(b,g,false,t -> {if (t.runout()) end[0]=t.nextZ(); return false;});
        assertEquals(5.5,end[0],0);
    }

    @Test public void changedFloorStillCancelsTheJump() {
        Step w=new Step();
        Guide g=climb(8);
        Body b=runner(.45,.286);
        Flight.Plan plan=new Flight.Plan();
        assertTrue(launch(w,b,g,plan));
        Flight f=new Flight(w,g);
        assertTrue(f.safe(b,plan,0,plan.inputs[0],0,0));
        w.tread=1;
        assertFalse(f.safe(b,plan,0,plan.inputs[0],0,0));
        w.tread=8;
        b.x=.4;
        assertTrue(f.safe(b,plan,0,plan.inputs[0],0,0));
        w.side=LAVA;
        assertFalse(f.safe(b,plan,0,plan.inputs[0],0,0));
    }

    @Test public void holdForwardWhenTheImpulseIsTooMuch() {
        // one block to land on and a second to slide over, then a lip
        Step w=new Step();
        w.tread=2;
        Guide g=climb(2);
        g.add(.5,0,5.5);
        int held=0;
        for (int i=0;i<12;i++) {
            Body b=runner(.6+.05*i,.2);
            Flight.Plan plan=new Flight.Plan();
            Flight f=new Flight(w,g);
            Flight.Target to=Flight.Target.of(g,3,false,w);
            assertFalse(to.terminal());
            if (!f.choose(b,to,braking(),true,plan) || plan.id%32!=8) continue;
            held++;
            assertFalse(plan.sprintJump);
            fly(w,b,plan,f);
        }
        assertTrue(held>0);
    }

    @Test public void holdForwardOverACrest() {
        // same bump, now the network wants to coast and the far side drops
        Step w=new Step() {
            @Override public Material at(int x,int y,int z) {
                return z>=5 && y==-1 ? STONE : super.at(x,y,z);
            }
        };
        w.tread=2;
        Flight f=new Flight(w,climb(2));
        int held=0;
        for (int i=0;i<12;i++) {
            Body b=runner(.6+.05*i,.2);
            Flight.Plan plan=new Flight.Plan();
            Flight.Target to=new Flight.Target(.5,1,4.5,.5,0,5.5,false,STONE);
            if (!f.choose(b,to,braking(),true,plan) || plan.id%32!=0 && plan.id%32!=8) continue;
            held++;
            fly(w,b,plan,f);
            assertTrue(b.z<5);
        }
        assertTrue(held>0);
    }

    @Test public void twoBlockTreadsCanUseTheNearCellWithoutBraking() {
        Step w=new Step();
        w.tread=2;
        w.wall=true;
        Guide g=climb(2);
        g.add(.5,2,5.5);
        // Relative position and speed at the first landing in the doubledeep course.
        Body b=runner(1.262,.202);
        Flight.Plan plan=new Flight.Plan();
        assertTrue(launch(w,b,g,plan));
        assertEquals(3.5,plan.target.z(),0);
        assertTrue(fly(w,b,plan,new Flight(w,g))>.14);
        assertTrue(b.z<4);
    }

    @Test public void sprintUnderTheLastBeamWithRoomToCoast() {
        // Last steproof takeoff. The beam covers the lip and two approach cells.
        Step w=new Step() {
            @Override public Material at(int x,int y,int z) {
                return y==3 && z>=1 && z<=3 ? STONE : super.at(x,y,z);
            }
        };
        Guide g=climb(8);
        Body b=runner(.77341,.271146);
        Flight.Plan plan=new Flight.Plan();
        assertTrue(launch(w,b,g,plan));
        for (int i=0;i<plan.length;i++) {
            assertEquals(1,plan.inputs[i].forward());
            assertTrue(plan.inputs[i].sprint());
        }
        fly(w,b,plan,new Flight(w,g));
    }

    @Test public void speedTwoStillHoldsForwardAcrossShortTreads() {
        // Second rise of stepspeed. The sprint impulse would hit the next face.
        Step w=new Step() {
            @Override public Material at(int x,int y,int z) {
                return y<Math.min(4,Math.max(0,(z-1)/2)) ? STONE : AIR;
            }
        };
        Guide g=new Guide(20);
        g.start(.5,0,.5);
        for (int z=1;z<17;z++) g.add(.5,Math.min(4,(z-1)/2),z+.5);
        Body b=runner(1.36453,.226731);
        b.walkSpeed=.14;
        g.update(b,w,new Frame(),true);
        Flight.Plan plan=new Flight.Plan();
        assertTrue(launch(w,b,g,plan));
        assertFalse(plan.sprintJump);
        fly(w,b,plan,new Flight(w,g));
    }

    @Test public void repeatedShortTreadsKeepForwardAndClearTheNextFace() {
        Step w=new Step() {
            @Override public Material at(int x,int y,int z) {
                return y<Math.min(14,Math.max(0,(z-1)/2)) ? STONE : AIR;
            }
        };
        for (double speed:new double[]{.197,.202,.207}) {
            Guide g=new Guide(48);
            g.start(.5,0,.5);
            for (int z=1;z<38;z++) g.add(.5,Math.min(14,(z-1)/2),z+.5);
            Flight f=new Flight(w,g);
            Flight.Plan plan=new Flight.Plan();
            Body b=runner(1.262,speed);
            MotionSim sim=new MotionSim(w);
            sim.reset(b);
            Frame frame=new Frame();
            for (int rise=0;rise<12;rise++) {
                g.update(b,w,frame,true);
                assertTrue("takeoff "+rise,f.targets(b,g,false,t -> f.choose(b,t,braking(),true,plan)));
                assertEquals(0,plan.approach());
                for (int i=0;i<plan.length;i++) {
                    Keys k=plan.inputs[i];
                    assertEquals("forward "+rise,1,k.forward());
                    assertTrue(f.safe(b,plan,i,k,0,rise));
                    if (!k.sprint()) b.sprint=false;
                    sim.step(k);
                    assertFalse("wall "+rise,b.horizontal);
                }
                assertTrue("landing "+rise,b.ground && b.sprint && b.y==rise+1);
            }
        }
    }

    @Test public void sprintOffHungerAndRoofStillWin() {
        for (int i=0;i<3;i++) {
            Step w=new Step();
            Guide g=climb(8);
            Body b=runner(.45,.286);
            if (i==0) b.sprintAllowed=false;
            if (i==1) b.food=6;
            if (i==2) w.roof=true;
            Flight.Plan plan=new Flight.Plan();
            Flight f=new Flight(w,g);
            boolean[] runout={false};
            boolean found=f.targets(b,g,false,t -> {
                runout[0]|=t.runout();
                return f.choose(b,t,braking(),true,plan);
            });
            if (i<2) assertFalse(runout[0]);
            if (found && i<2) for (int j=0;j<plan.length;j++) assertFalse(plan.inputs[j].sprint());
            if (found) assertTrue(f.safe(b,plan,0,plan.inputs[0],0,0));
        }
    }

    /** Down a lane, around the block at (1,0,3) and out along X. */
    private static class Bend implements MotionWorld {
        boolean block=true, headOnly;

        public Material at(int x,int y,int z) {
            if (y==-1) return STONE;
            return block && x>0 && z<4 && y<3 && y>(headOnly ? 0 : -1) ? STONE : AIR;
        }

        public void boxes(int x,int y,int z,BoxList boxes) {
            if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static Guide around(boolean diagonal) {
        Guide g=new Guide(24);
        g.start(.5,0,.5);
        for (int z=1;z<4;z++) g.add(.5,0,z+.5);
        if (!diagonal) g.add(.5,0,4.5);
        for (int x=1;x<10;x++) g.add(x+.5,0,4.5);
        return g;
    }

    private static boolean rubs(MotionWorld w,Guide g,double x,double z) {
        Body b=runner(z,.13);
        b.x=x;
        return new Corner(w,g).rubbing(b,g,g.nearestNode(b));
    }

    @Test public void stayOnTheGroundUntilTheInsideBlockIsBehindUs() {
        for (boolean diagonal:new boolean[]{true,false}) {
            Bend w=new Bend();
            Guide g=around(diagonal);
            assertFalse(rubs(w,g,.5,.6));
            assertTrue(rubs(w,g,.5,3.2));
            assertTrue(rubs(w,g,.5,4.3));
            // where it used to take off in tightl, tightvine and tightstep
            assertTrue(rubs(w,g,1.23,4.5));
            assertTrue(rubs(w,g,1.46,4.5));
            assertTrue(rubs(w,g,2.2,4.5));
            assertFalse(rubs(w,g,2.35,4.5));
            w.headOnly=true;
            assertTrue(rubs(w,g,1.4,4.5));
            w.block=false;
            assertFalse(rubs(w,g,1.4,4.5));
        }
    }

    @Test public void straightWallsStepsAndWaterAreNotBends() {
        Bend w=new Bend();
        Guide wall=new Guide(12);
        wall.start(.5,0,-3.5);
        for (int z=-3;z<4;z++) wall.add(.5,0,z+.5);
        assertFalse(rubs(w,wall,.35,.5));
        Guide up=new Guide(12);
        up.start(.5,0,2.5);
        up.add(.5,0,3.5);
        up.add(1.5,1,4.5);
        up.add(2.5,1,4.5);
        assertFalse(rubs(w,up,.5,3.5));
        Guide g=around(true);
        Body b=runner(3.5,.13);
        assertTrue(new Corner(w,g).rubbing(b,g,3));
        b.water=true;
        assertFalse(new Corner(w,g).rubbing(b,g,3));
        b.water=false;
        b.ground=false;
        assertFalse(new Corner(w,g).rubbing(b,g,3));
    }
}
