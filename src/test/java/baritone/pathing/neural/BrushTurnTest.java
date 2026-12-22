/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import org.junit.Test;

import static baritone.pathing.neural.Material.*;
import static org.junit.Assert.*;

/** The diagonal from (0,-1) to (1,0) highlights (1,-1) in the path renderer. */
public class BrushTurnTest {
    private static class Bend implements MotionWorld {
        boolean vines, missing, headOnly, open;

        public Material at(int x,int y,int z) {
            if (y==-1) return missing && x==0 && z==0 ? AIR : STONE;
            if (y<0 || y>2) return AIR;
            if (x==0 && z==0 && vines) return VINE;
            if (x>0 && z<0) return headOnly && y==0 ? AIR : STONE;
            return !open && (x<0 || z>0) ? STONE : AIR;
        }

        public void boxes(int x,int y,int z,BoxList boxes) {
            if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static Guide diagonal(int n) {
        Guide guide=new Guide(n+12);
        guide.start(.5,0,.5-n);
        for (int z=1-n;z<0;z++) guide.add(.5,0,.5+z);
        for (int x=1;x<9;x++) guide.add(.5+x,0,.5);
        return guide;
    }

    private static Body running(double z) {
        Body b=new Body();
        b.x=.5;
        b.z=z;
        b.vz=.153;
        b.vy=-.0784;
        b.sprint=b.ground=b.previousForward=true;
        return b;
    }

    @Test public void saveTheJumpOnlyNearAConfinedTurn() {
        Bend bend=new Bend();
        for (int n:new int[]{2,4,7}) {
            Guide original=diagonal(n);
            Corner c=new Corner(bend,original);
            Guide route=RacingLine.corners(bend,original);
            assertEquals(original.last()+1,route.last());
            assertEquals(n<5,c.approach(running(.5-n),route));
            bend.open=true;
            assertFalse(c.approach(running(.5-n),route));
            bend.open=false;
        }
    }

    @Test public void steerPastHeadOrFeetWithoutTouchingTheWall() throws Exception {
        Bend bend=new Bend();
        replay(bend);
        bend.headOnly=true;
        replay(bend);
    }

    @Test public void clearTheTrailingSideAfterARecessedShoulder() {
        clearShoulder(.14545,.44907,.13309,.02443);
        clearShoulder(.11423,.44405,.13260,.02627);
    }

    private static void clearShoulder(double x,double z,double vx,double vz) {
        Bend bend=new Bend() {
            @Override public Material at(int x,int y,int z) {
                if (x==-1 && z==0) return y==-2 ? STONE : AIR;
                if (x!=0 && z>=1 && y>=0 && y<3) return STONE;
                return y==-1 ? STONE : AIR;
            }
        };
        Guide guide=new Guide(10);
        guide.start(.5,0,.5);
        for (int i=1;i<9;i++) guide.add(.5,0,i+.5);
        var guard=new MotionGuard(bend,true,guide);
        Body b=running(z);
        b.x=x;
        b.vx=vx;
        b.vz=vz;
        var f=new Frame();
        guide.update(b,bend,f,true);
        var steer=guard.steadyRun(b,f,guide,0,Action.SPRINT,0);
        assertNotNull(steer);
        var sim=new MotionSim(bend);
        sim.reset(b);
        for (int i=0;i<4;i++) {
            sim.step(i==0 ? steer : new Keys(1,0,false,true,false,0,0));
            if (i==0) assertTrue(b.x>.31);
            assertTrue(b.sprint && b.ground && !b.horizontal);
        }
    }

    @Test public void takeTheOpenLineWithSprintInsteadOfWalkingAroundTheWall() {
        Bend bend=new Bend();
        bend.open=true;
        Guide original=diagonal(1);
        Guide route=RacingLine.corners(bend,original);
        Corner c=new Corner(bend,original);
        // The second wall on brusharc, rotated so the exit is along X.
        Body b=running(.18);
        b.x=-.02;
        b.vx=.139;
        b.vz=.056;
        var t=c.next(b,route);
        assertNotNull(t);
        var plan=new Flight.Plan();
        float[] scores=new float[Corner.ACTIONS];
        scores[36]=100;
        assertTrue(c.choose(b,t,scores,plan));
        MotionSim sim=new MotionSim(bend);
        sim.reset(b);
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            assertTrue(k.sprint());
            assertTrue(c.safe(b,t,plan,i,k,67));
            sim.step(k,67);
            assertTrue(b.sprint && b.ground && !b.horizontal);
        }
        assertTrue(b.x>1);
    }

    @Test public void crossTheGroundedVineWithoutClimbing() throws Exception {
        Bend bend=new Bend();
        bend.vines=true;
        replay(bend);
    }

    private static void replay(Bend bend) throws Exception {
        Guide original=diagonal(1);
        Guide route=RacingLine.corners(bend,original);
        assertEquals(original.last()+1,route.last());
        Corner c=new Corner(bend,original);
        Body b=running(-.7);
        var t=c.next(b,route);
        assertNotNull(t);
        var plan=new Flight.Plan();
        try (var file=BrushTurnTest.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-Corner.bin")) {
            var actor=CadenceModel.readCorner(file).new Session();
            assertTrue(c.choose(b,t,actor.logits(c.observe(b,t)),plan));
        }
        bend.missing=true;
        assertFalse(c.safe(b,t,plan,0,plan.inputs[0],0));
        bend.missing=false;
        MotionSim sim=new MotionSim(bend);
        sim.reset(b);
        boolean crossed=false;
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            assertTrue(c.safe(b,t,plan,i,k,0));
            assertFalse(k.jump());
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
            assertTrue(b.ground && !b.horizontal && b.y==0);
            if (b.climbing) {
                crossed=true;
                assertTrue(c.crossingVine(b,t));
                Body airborne=b.copy();
                airborne.ground=false;
                assertFalse(c.crossingVine(airborne,t));
            }
        }
        assertEquals(bend.vines,crossed);
        assertTrue(b.x>=1 && !b.climbing);
    }
}
