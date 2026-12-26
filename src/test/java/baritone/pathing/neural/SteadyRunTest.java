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

    private record Drop(int height,Material landing) implements MotionWorld {
        public Material at(int x,int y,int z) {
            if (z<1) return y==-1 ? STONE:AIR;
            return y==-1-height ? (z==2 ? landing:STONE):AIR;
        }

        public void boxes(int x,int y,int z,BoxList boxes) {
            if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
        }
    }

    @Test public void runOffCheckedLedgesAndLandWithoutJumping() {
        for (int height:new int[]{2,3}) {
            Guide g=new Guide(13);
            g.start(.5,0,.5);
            for (int i=1;i<=12;i++) g.add(.5,-height,i+.5);
            Drop lane=new Drop(height,STONE);
            Frame f=new Frame();
            MotionGuard guard=new MotionGuard(lane,true,g,3);
            Body b=running(.49);
            b.z=.23;
            MotionSim sim=new MotionSim(lane);
            sim.reset(b);
            float[] scores=new float[Action.ALL.length];
            scores[Action.SPRINT.ordinal()]=1;
            for (int i=0;i<20 && b.y>-height;i++) {
                g.update(b,lane,f,true);
                scores[Action.WALK.ordinal()]=2;
                scores[Action.COAST.ordinal()]=i%2==0 ? 0:3;
                if (b.ground) assertEquals(Action.SPRINT,guard.downhill(b,f,g,scores));
                Keys k=Action.SPRINT.keys(f,b);
                assertNotEquals(REJECT,guard.assess(b,k,0,0,g));
                sim.step(k);
                assertTrue(b.sprint && !b.horizontal);
            }
            assertTrue(b.ground && b.y==-height && b.z>2);
        }
    }

    @Test public void neverOverrideAnUnsafeDropOrDeliberateBrake() {
        Guide g=new Guide(10);
        g.start(.5,0,.5);
        for (int i=1;i<=9;i++) g.add(.5,-3,i+.5);
        Body b=running(.5);
        Frame f=new Frame();
        float[] scores=new float[Action.ALL.length];
        scores[Action.WALK.ordinal()]=1;
        for (Material hazard:new Material[]{LAVA,UNKNOWN,AIR,WATER,SLIME,ICE}) {
            Drop lane=new Drop(3,hazard);
            g.update(b,lane,f,true);
            assertNull(new MotionGuard(lane,true,g,3).downhill(b,f,g,scores));
        }
        Drop lane=new Drop(3,STONE);
        g.update(b,lane,f,true);
        assertNull(new MotionGuard(lane,true,g,2).downhill(b,f,g,scores));
        MotionGuard guard=new MotionGuard(lane,true,g,3);
        b.safeFallDistance=2;
        assertNull(guard.downhill(b,f,g,scores));
        b.safeFallDistance=3;
        assertNotNull(guard.downhill(b,f,g,scores));
        b.sprintAllowed=false;
        assertNull(guard.downhill(b,f,g,scores));
        b.sprintAllowed=true;
        scores[Action.BRAKE.ordinal()]=2;
        assertNull(guard.downhill(b,f,g,scores));
    }

    @Test public void shoulderCanGrazeVinesButNeverTreatThemAsFloorOrAir() {
        Guide g=straight(12);
        MotionWorld vines=new MotionWorld() {
            public Material at(int x,int y,int z) {
                return y==-1 ? STONE : x<0 && y>=0 && y<3 ? VINE:AIR;
            }
            public void boxes(int x,int y,int z,BoxList boxes) {
                if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
            }
        };
        MotionGuard guard=new MotionGuard(vines,true,g,3);
        Body b=running(.12);
        assertEquals(RELEASE,guard.assess(b,new Keys(1,0,false,true,false,0,0),0,0,g));
        assertEquals(REJECT,guard.assess(b,new Keys(1,0,false,true,false,90,0),0,0,g));
        assertFalse(MotionGuard.dry(VINE));
    }

    @Test public void noStraightSprintThroughATurnOrDownAVineFace() {
        Drop lane=new Drop(3,STONE);
        Body b=running(.5);
        Frame f=new Frame();
        float[] scores=new float[Action.ALL.length];
        scores[Action.COAST.ordinal()]=1;
        Guide g=new Guide(10);
        g.start(.5,0,.5);
        g.add(.5,-3,1.5);
        for (int i=1;i<9;i++) g.add(.5+i,-3,1.5);
        g.update(b,lane,f,true);
        assertNull(new MotionGuard(lane,true,g,3).downhill(b,f,g,scores));
        MotionWorld hanging=new MotionWorld() {
            public Material at(int x,int y,int z) {
                return z==1 && y>=-3 && y<0 ? VINE:lane.at(x,y,z);
            }
            public void boxes(int x,int y,int z,BoxList boxes) {
                lane.boxes(x,y,z,boxes);
            }
        };
        g.start(.5,0,.5);
        for (int i=1;i<=9;i++) g.add(.5,-3,.5+i);
        g.update(b,hanging,f,true);
        assertNull(new MotionGuard(hanging,true,g,3).downhill(b,f,g,scores));
    }

    @Test public void dryFootprintCanReturnFromShoreOrLedge() {
        Guide g=straight(12);
        for (Material side:new Material[]{WATER,AIR}) {
            Lane lane=new Lane(side,0);
            Body b=running(side==WATER ? .24:.06);
            Frame f=new Frame();
            g.update(b,lane,f,true);
            MotionGuard guard=new MotionGuard(lane,true,g,3,new Passages(lane,g));
            assertEquals(RELEASE,guard.assess(b,Action.SPRINT.keys(f,b),0,0,g));
            assertEquals(REJECT,guard.assess(b,new Keys(1,0,false,true,false,80,0),0,0,g));
        }
        for (Material side:new Material[]{LAVA,UNKNOWN}) {
            MotionGuard guard=new MotionGuard(new Lane(side,0));
            assertEquals(REJECT,guard.assess(running(.24),Keys.NONE,0,0,g));
        }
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
        assertTrue(guard.steadyRun(b,f,g,0,Action.WALK,0).sprint());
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

    // Minecraft 26.4 samples just before a hard wall contact and a one-tick
    // release over dry ground on the same approach beside water.
    @Test public void holdDiagonalUntilPastInsideCorner() {
        for (Material side:new Material[]{STONE,WATER}) {
            Lane lane=new Lane(side,7);
            Guide g=new Guide(14);
            g.start(-.15,0,5.18);
            for (int i=0;i<=11;i++) g.add(.41+.124*i,0,5.96+.992*i);
            Body b=running(0);
            b.ground=false;
            if (side==STONE) {
                b.x=.037952; b.y=.495201; b.z=6.188232;
                b.vx=.154195; b.vy=-.373904; b.vz=.234520;
            } else {
                b.x=-.321088; b.y=1.024424; b.z=5.683017;
                b.vx=.156085; b.vy=-.227688; b.vz=.239004;
            }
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
}
