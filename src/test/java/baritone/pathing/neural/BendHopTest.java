/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static baritone.pathing.neural.Material.*;
import static org.junit.Assert.*;

/** The block on the inside of a level diagonal is there to run around. One high is not an invitation. */
public class BendHopTest {
    /** A flat field with a few posts in it. The floor can be a dirt path, a sixteenth lower. */
    private static class Field implements MotionWorld {
        final Map<Long,Integer> posts=new HashMap<>();
        Material floor=STONE;

        Field post(int x,int z,int high) {
            posts.put((long)x<<32|z,high);
            return this;
        }

        public Material at(int x,int y,int z) {
            if (y==-1) return floor;
            return y<-1 || y>=0 && y<posts.getOrDefault((long)x<<32|z,0) ? STONE : AIR;
        }

        public void boxes(int x,int y,int z,BoxList boxes) {
            Material m=at(x,y,z);
            if (m!=AIR) boxes.add(x,y,z,x+1,y+(m==DIRT_PATH ? .9375 : 1),z+1);
        }
    }

    // cells as x,z pairs, all of them at y
    private static Guide path(double y,int... cells) {
        Guide g=new Guide(48);
        g.start(cells[0]+.5,y,cells[1]+.5);
        for (int i=2;i<cells.length;i+=2) line(g,y,cells[i],cells[i+1]);
        return g;
    }

    // fills in the straight or diagonal cells on the way there
    private static void line(Guide g,double y,int x,int z) {
        int cx=(int)Math.floor(g.x(g.last())),cz=(int)Math.floor(g.z(g.last()));
        while (cx!=x || cz!=z) {
            cx+=Integer.signum(x-cx);
            cz+=Integer.signum(z-cz);
            g.add(cx+.5,y,cz+.5);
        }
    }

    private static Field stairs(int high) {
        return new Field().post(11,4,high).post(12,5,high).post(13,6,high);
    }

    private static Guide stairs() {
        return path(0,10,1,10,4,13,7,13,13);
    }

    private static Field zigzag(int high) {
        return new Field().post(11,3,high).post(17,5,high);
    }

    private static Guide zigzag() {
        return path(0,10,1,10,3,11,4,17,4,18,5,18,13);
    }

    private static Body standing(Guide g) {
        Body b=new Body();
        b.x=g.x(0);
        b.y=g.y(0);
        b.z=g.z(0);
        b.vy=-.0784;
        b.ground=true;
        return b;
    }

    private static Body running(double x,double y,double z,double speed) {
        Body b=new Body();
        b.x=x;
        b.y=y;
        b.z=z;
        b.vz=speed;
        b.vy=-.0784;
        b.sprint=b.ground=b.previousForward=true;
        return b;
    }

    private static final Keys HOP=new Keys(1,0,true,true,false,0,0);

    private static boolean hops(MotionWorld w,Guide g,Body b) {
        return new Corner(w,g).hopsBeside(b,HOP,g,g.nearestNode(b),0);
    }

    @Test public void theFastLineGoesAroundAOneHighCornerToo() throws Exception {
        CadenceModel clock;
        try (var in=BendHopTest.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-Line.bin")) {
            clock=CadenceModel.readLineTime(in);
        }
        for (int high=1;high<=2;high++) for (boolean zig:new boolean[]{false,true}) {
            Field w=zig ? zigzag(high) : stairs(high);
            Guide g=zig ? zigzag() : stairs();
            RacingLine lines=new RacingLine(w,g,RacingLine.window(g,w));
            assertNull("straight over the corner",lines.trace(0,0,0,true));
            Guide line=lines.choose(standing(g),clock.new Session(),true);
            for (int i=0;i<=line.last();i++) assertEquals("high "+high+" zig "+zig+" node "+i,0,line.y(i),0);
        }
    }

    @Test public void aBlockTheRouteOnlyPassesIsStillAShortcut() {
        // walked around in squares, so nothing is purple and climbing it is fair
        Field w=new Field().post(10,5,1);
        Guide g=path(0,10,1,10,3,12,3,12,8,10,8,10,12);
        assertNotNull(new RacingLine(w,g,g.last()).trace(0,0,0,true));
    }

    @Test public void theBlockIsPartOfTheClimbWhenTheRouteGoesUpNext() {
        Field w=new Field();
        for (int x=11;x<30;x++) for (int z=0;z<5;z++) w.post(x,z,1);
        for (int x=13;x<30;x++) for (int z=5;z<9;z++) w.post(x,z,1);
        Guide g=path(0,10,1,10,4,11,5,12,5);
        line(g,1,22,5);
        assertNotNull(new RacingLine(w,g,g.last()).trace(0,0,0,true));
    }

    @Test public void aLoneBlockInFrontOfAHillIsNotTheHill() {
        for (int far=8;far<=12;far++) {
            // a post at the bend, then the whole floor steps up
            Field w=new Field().post(11,6,1);
            for (int x=0;x<30;x++) for (int z=far;z<30;z++) w.post(x,z,1);
            Guide g=path(0,10,1,10,6,11,7,11,far-1);
            line(g,1,11,24);
            int end=RacingLine.window(g,w);
            assertTrue(end>0);
            assertNull("step at "+far,new RacingLine(w,g,g.last()).trace(0,0,0,true));
            // the window can also stop before the step, the post is no more of a hill then
            if (far>8) assertNull("before "+far,new RacingLine(w,g,far-2).trace(0,0,0,true));
        }
    }

    @Test public void aHopThatFliesPastTheCornerWaits() {
        Field w=new Field();
        for (int x=11;x<34;x++) for (int z=0;z<=6;z++) w.post(x,z,2);
        Guide g=path(0,10,1,10,6,11,7,24,7);
        // clear of the block at takeoff, right next to it in the air
        Body b=running(10.3,0,4.84,.243);
        assertFalse(new Corner(w,g).rubbing(b,g,g.nearestNode(b)));
        assertTrue(hops(w,g,b));
        // the end of the wall is the only bend, the rest of it is a plain straight
        assertFalse(hops(w,g,running(10.5,0,1.5,.1)));
    }

    @Test public void aHopOverAOneHighCornerWaits() {
        for (int high=1;high<=2;high++) {
            Field w=new Field().post(11,6,high);
            Guide g=path(0,10,1,10,6,11,7,11,14);
            assertTrue(hops(w,g,running(10.6,0,3.5,.2)));
            assertFalse("past it",hops(w,g,running(11.5,0,7.6,.2)));
            w.posts.clear();
            assertFalse("no block, no bend",hops(w,g,running(10.6,0,3.5,.2)));
        }
    }

    @Test public void dirtPathsHaveCornersToo() {
        Field w=new Field().post(11,6,1);
        w.floor=DIRT_PATH;
        Guide g=path(-.0625,10,1,10,6,11,7,11,14);
        assertTrue(hops(w,g,running(10.6,-.0625,3.5,.2)));
        assertTrue(new Corner(w,g).rubbing(running(10.5,-.0625,6.3,.2),g,5));
    }

    @Test public void stepsAndGapsKeepTheirJump() {
        Field w=new Field().post(11,6,1);
        Guide up=path(0,10,1,10,6);
        up.add(11.5,0,7.5);
        up.add(11.5,1,8.5);
        assertFalse(hops(w,up,running(10.6,0,6.4,.2)));
        Guide gap=path(0,10,1,10,6);
        gap.add(11.5,0,7.5);
        gap.add(11.5,0,10.5);
        assertFalse(hops(w,gap,running(10.6,0,6.4,.2)));
        // with the step further out there's time to land first
        Guide later=path(0,10,1,10,6,11,7,11,10);
        later.add(11.5,1,11.5);
        assertTrue(hops(w,later,running(10.6,0,6.4,.2)));
    }

    @Test public void sprintingOffAHillWaitsForTheCornerAsWell() {
        Field w=new Field().post(11,3,1);
        Guide g=path(0,10,1,10,3,11,4,14,4);
        line(g,-1,24,4);
        Body b=running(11.68,0,4.55,0);
        b.vx=.146;
        Corner c=new Corner(w,g);
        int at=g.nearestNode(b);
        assertTrue(c.dropsBeside(b,new Flight.Target(16.6,-1,4.5,18.5,-1,4.5,false,STONE,Double.NaN,Double.NaN,true,null),g,at,-90));
        // a gap is not optional
        assertFalse(c.dropsBeside(b,new Flight.Target(14.5,-1,4.5,18.5,-1,4.5,true,STONE),g,at,-90));
        b.x=12.6;
        assertFalse(c.dropsBeside(b,new Flight.Target(17.5,-1,4.5,19.5,-1,4.5,false,STONE,Double.NaN,Double.NaN,true,null),g,g.nearestNode(b),-90));
    }
}
