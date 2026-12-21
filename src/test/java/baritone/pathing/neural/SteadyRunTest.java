/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import org.junit.Test;

import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.MotionGuard.Exit.*;
import static org.junit.Assert.*;

public class SteadyRunTest {
    // The lane is x=0. The wall, shoreline or drop starts to its left.
    private record Lane(Material side,int start) implements MotionWorld {
        public Material at(int x,int y,int z) {
            if (x<0 && z>=start) {
                if (y==-1) return side;
                if (side==STONE && y>=0 && y<=2) return STONE;
            }
            return y==-1 ? STONE:AIR;
        }

        public void boxes(int x,int y,int z,BoxList boxes) {
            if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static Guide straight(int length) {
        Guide guide=new Guide(length+3);
        guide.start(.5,0,.5);
        for (int i=1;i<=length;i++) guide.add(.5,0,.5+i);
        return guide;
    }

    private static Body running(double x) {
        Body b=new Body();
        b.x=x;
        b.z=.5;
        b.vz=.15;
        b.vy=-.0784;
        b.sprint=b.ground=b.previousForward=true;
        return b;
    }

    @Test public void steerOffWallInsteadOfWalkingHop() {
        Guide g=straight(12);
        Lane lane=new Lane(STONE,0);
        Frame f=new Frame();
        Body b=running(.3f);
        b.horizontal=true;
        g.update(b,lane,f,true);
        MotionGuard guard=new MotionGuard(lane);
        Keys k=guard.steadyRun(b,f,g,0,Action.HOP,0);
        assertNotNull(k);
        assertTrue(k.sprint() && !k.jump() && k.forward()>0);
        assertEquals(RELEASE,guard.assess(b,k,0,0,g));
        MotionSim sim=new MotionSim(lane);
        sim.reset(b);
        sim.step(k,0);
        assertTrue(b.x>.3f && !b.horizontal && b.ground);
        // Vanilla still drops the old sprint on a hard collision.
        assertFalse(b.sprint);
        sim.step(k,0);
        assertTrue(b.sprint);
    }

    @Test public void counterSidewaysDriftBeforeHittingWallOrCoastingOffEdge() {
        for (Material side:new Material[]{STONE,AIR}) {
            Lane lane=new Lane(side,0);
            Guide g=straight(12);
            Frame f=new Frame();
            Body b=running(side==STONE ? .32:.06);
            b.vx=-.06;
            g.update(b,lane,f,true);
            MotionGuard guard=new MotionGuard(lane);
            Keys k=guard.steadyRun(b,f,g,0,Action.SPRINT,0);
            assertNotNull(k);
            assertEquals(RELEASE,guard.assess(b,k,0,0,g));
            MotionSim sim=new MotionSim(lane);
            sim.reset(b);
            sim.step(k,0);
            assertTrue(b.ground && b.sprint && !b.horizontal && b.vx>=0);
        }
    }

    @Test public void keepSprintOnlyOnOrdinaryRunouts() {
        Lane lane=new Lane(AIR,0);
        Guide g=straight(12);
        Body b=running(.5);
        MotionGuard guard=new MotionGuard(lane);
        Frame f=new Frame();
        g.update(b,lane,f,true);
        assertNull(guard.steadyRun(b,f,g,0,Action.WALK,0));
        assertNull(guard.steadyRun(b,f,g,0,Action.COAST,0));
        b.horizontal=true;
        assertNull(guard.steadyRun(b,f,g,0,Action.BRAKE,0));
        b.food=6;
        assertNull(guard.steadyRun(b,f,g,0,Action.WALK,0));
        b.food=20;
        b.sprintAllowed=false;
        assertNull(guard.steadyRun(b,f,g,0,Action.WALK,0));
        b.sprintAllowed=true;
        g=straight(1);
        g.update(b,lane,f,true);
        assertNull(guard.steadyRun(b,f,g,0,Action.WALK,0));
        g=straight(2);
        g.add(.5,0,5.5);
        g.add(.5,0,6.5);
        g.update(b,lane,f,true);
        assertNull(guard.steadyRun(b,f,g,0,Action.WALK,0));
    }

    // A sprint jump approaching the inside corner of a wall.
    @Test public void holdDiagonalUntilPastInsideCorner() {
        Lane lane=new Lane(STONE,7);
        Guide g=new Guide(14);
        g.start(-.15,0,5.18);
        for (int i=0;i<=11;i++) g.add(.41+.124*i,0,5.96+.992*i);
        Body b=running(0);
        b.ground=false;
        b.x=.037952; b.y=.495201; b.z=6.188232;
        b.vx=.154195; b.vy=-.373904; b.vz=.234520;
        MotionSim sim=new MotionSim(lane);
        sim.reset(b);
        Frame f=new Frame();
        MotionGuard guard=new MotionGuard(lane,true,g,3,new Passages(lane,g));
        for (int tick=0;tick<5;tick++) {
            g.update(b,lane,f,true);
            Action pick=g.index()==1 ? Action.SPRINT:Action.LINE;
            Keys steer=guard.steadyRun(b,f,g,0,pick,0);
            if (tick==0) assertNotNull(steer);
            Keys k=steer!=null ? steer:pick.keys(f,b);
            assertTrue(k.forward()>0 && k.sprint() && !k.jump());
            assertNotEquals(REJECT,guard.assess(b,k,0,0,g));
            sim.step(k,0);
            assertTrue(b.sprint && !b.horizontal && !b.water);
        }
        assertTrue(b.ground && b.x>.3 && b.z>6.7);
    }
}
