/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static baritone.pathing.neural.Material.*;
import static org.junit.Assert.*;

/** Run over ordinary ground without ever letting go of sprint, and know whose job the rest is. */
public class FlowTest {
    private interface Shape { Material at(int x,int y,int z); }

    private static MotionWorld world(Shape s) {
        return new MotionWorld() {
            public Material at(int x,int y,int z) { return s.at(x,y,z); }
            public void boxes(int x,int y,int z,BoxList out) {
                double top=switch (at(x,y,z)) {
                    case STONE -> 1;
                    case SLAB -> .5;
                    case DIRT_PATH, FARMLAND -> 15/16.;
                    case FENCE -> 1.5;
                    default -> 0;
                };
                if (top>0) out.add(x,y,z,x+1,y+top,z+1);
            }
        };
    }

    private static Guide straight(int length,java.util.function.IntUnaryOperator floor) {
        Guide g=new Guide(length+1);
        g.start(.5,floor.applyAsInt(0),.5);
        for (int z=1;z<=length;z++) g.add(.5,floor.applyAsInt(z),z+.5);
        return g;
    }

    private static Body standing() {
        Body b=new Body();
        b.x=b.z=.5;
        b.vy=-.0784;
        b.ground=b.vertical=b.previousForward=true;
        return b;
    }

    private record Step(double x,double y,double z,boolean ground,boolean jump,boolean hit,boolean sprint,float turn) {}

    private static List<Step> run(MotionWorld w,Guide g,Executor thread) { return run(w,g,thread,false); }
    private static boolean parkour;

    private static List<Step> run(MotionWorld w,Guide g,Executor thread,boolean finish) {
        Flow flow=new Flow(w,thread,.15f);
        flow.parkour(parkour);
        MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
        MotionSim sim=new MotionSim(w);
        Body b=standing();
        sim.reset(b);
        float[] yaw={0};
        List<Step> out=new ArrayList<>();
        for (int t=0;t<400;t++) {
            if (!b.ground && !flow.flying()) break;
            Keys k=flow.next(b,yaw[0],Float.NaN,g,finish,guard,() -> {
                float[] at={yaw[0]};
                return q -> at[0]+=(float)(Math.rint((q.yaw()-at[0])/.15)*.15);
            });
            if (k==null) break;
            assertTrue(finish || k.forward()==1 && k.sprint());
            float next=k.forward()==0 ? yaw[0] : yaw[0]+(float)(Math.rint((k.yaw()-yaw[0])/.15)*.15),turn=next-yaw[0];
            yaw[0]=next;
            boolean ground=b.ground;
            if (!k.sprint()) b.sprint=false;
            sim.step(new Keys(k.forward(),0,k.jump(),k.sprint(),false,next,0));
            out.add(new Step(b.x,b.y,b.z,ground,k.jump(),b.horizontal && !b.minor,b.sprint,turn));
        }
        return out;
    }

    private static Step last(List<Step> s) { return s.get(s.size()-1); }

    @Test
    public void hillsDontCostTheSprint() {
        // up three, along, down three, a block every third
        java.util.function.IntUnaryOperator floor=z -> z<10 ? 0 : z<19 ? (z-7)/3 : z<30 ? 3 : z<39 ? 3-(z-27)/3 : 0;
        MotionWorld w=world((x,y,z) -> y<floor.applyAsInt(z) ? STONE : AIR);
        List<Step> s=run(w,straight(60,floor),Runnable::run);
        assertTrue("got to "+last(s).z,last(s).z>52);
        assertTrue("took "+s.size(),s.size()<190);
        for (Step t:s) {
            assertTrue(t.sprint && !t.hit);
            assertTrue(Math.abs(t.turn)<=14.2);
        }
    }

    @Test
    public void aGapBelongsToSomebodyElse() {
        MotionWorld w=world((x,y,z) -> y<0 && (z<24 || z>26) ? STONE : AIR);
        Guide g=new Guide(41);
        g.start(.5,0,.5);
        for (int z=1;z<=40;z++) if (z<24 || z>26) g.add(.5,0,z+.5);
        List<Step> s=run(w,g,Runnable::run);
        assertTrue("got to "+last(s).z,last(s).z>14 && last(s).z<24);
        assertTrue(last(s).y==0);
    }

    @Test
    public void handsOverOnTheLine() {
        // along and then diagonally, onto a floor we don't do. cutting the bend is fine, ending beside it isn't
        MotionWorld w=world((x,y,z) -> y<0 ? z>=30 ? SLIME : STONE : AIR);
        Guide g=new Guide(40);
        g.start(.5,0,.5);
        for (int z=1;z<=14;z++) g.add(.5,0,z+.5);
        for (int i=1;i<=20;i++) g.add(i+.5,0,14+i+.5);
        Step end=last(run(w,g,Runnable::run));
        assertTrue("got to "+end,end.z>24 && end.z<31);
        assertTrue("left us at "+end,Math.sqrt(g.lateralSquared(end.x,end.z))<1.2);
    }

    @Test
    public void neverHopsOverARavine() {
        // the path walks around the end of it. the straight line would not
        MotionWorld w=world((x,y,z) -> y<0 && !(z>=12 && z<=13 && x<6) ? STONE : AIR);
        Guide g=new Guide(60);
        g.start(.5,0,.5);
        int x=0,z=0;
        while (z<9) g.add(x+.5,0,++z+.5);
        while (x<6) g.add(++x+.5,0,z+.5);
        while (z<16) g.add(x+.5,0,++z+.5);
        while (x>0) g.add(--x+.5,0,z+.5);
        while (z<36) g.add(x+.5,0,++z+.5);
        List<Step> s=run(w,g,Runnable::run);
        assertTrue("got to "+last(s).z,last(s).z>26);
        for (Step t:s) assertFalse("over it at "+t,Math.floor(t.z)>=12 && Math.floor(t.z)<=13 && Math.floor(t.x)<6);
    }

    @Test
    public void knockedOffARidgeItSteersBack() {
        MotionWorld w=world((x,y,z) -> y<0 && (x>=-1 && x<=1 || y<-20) ? STONE : AIR);
        Guide g=straight(60,z -> 0);
        Flow flow=new Flow(w,Runnable::run,.15f);
        MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
        MotionSim sim=new MotionSim(w);
        Body b=standing();
        sim.reset(b);
        float yaw=0;
        boolean shoved=false;
        for (int t=0;t<60;t++) {
            // straight after a takeoff, from the edge, where most headings miss and the ones that land cross the drop first
            if (!shoved && t>15 && !b.ground && b.vy>.2) {
                b.x=1.8;
                b.vx=.2;
                shoved=true;
            }
            float now=yaw;
            Keys k=flow.next(b,yaw,Float.NaN,g,false,guard,() -> q -> q.yaw());
            assertNotNull("gave up at "+t+" x="+b.x+" "+flow.why()+now,k);
            yaw=k.yaw();
            sim.step(k,yaw);
            assertTrue("fell at "+t,b.y>-1);
        }
        assertTrue(shoved);
    }

    @Test
    public void stopsOnTheGoalAtARun() {
        MotionWorld w=world((x,y,z) -> y<0 ? STONE : AIR);
        for (int length=30;length<=42;length+=3) {
            List<Step> s=run(w,straight(length,z -> 0),Runnable::run,true);
            Step end=last(s);
            assertTrue("rolled to "+end,Math.abs(end.x-.5)<.5 && Math.abs(end.z-length-.5)<.5 && end.ground);
            // sprint jumping the whole way there, with a second to spare
            assertTrue("took "+s.size()+" for "+length,s.size()<length*2.9+20);
        }
    }

    @Test
    public void villagesAreGroundToo() {
        // road, slab floor, road again, then a fence with a hole in it
        MotionWorld w=world((x,y,z) -> y<-1 ? STONE : y==-1 ? z>=8 && z<20 || z>=28 && z<36 ? DIRT_PATH : STONE
                : y==0 && z>=20 && z<28 ? SLAB : y==0 && z==40 && x!=2 ? FENCE : AIR);
        Guide g=new Guide(70);
        g.start(.5,0,.5);
        for (int z=1;z<37;z++) g.add(.5,z>=8 && z<20 || z>=28 && z<36 ? -1/16. : z>=20 && z<28 ? .5 : 0,z+.5);
        g.add(1.5,0,37.5);
        g.add(2.5,0,38.5);
        for (int z=39;z<60;z++) g.add(2.5,0,z+.5);
        List<Step> s=run(w,g,Runnable::run);
        assertTrue("got to "+last(s),last(s).z>50);
        assertTrue("took "+s.size(),s.size()<190);
        for (Step t:s) assertTrue(t.sprint && !t.hit);
    }

    @Test
    public void nobodyLandsOnTheCrops() {
        MotionWorld w=world((x,y,z) -> y<-1 ? STONE : y==-1 ? z>=10 && z<22 ? FARMLAND : STONE : AIR);
        Guide field=new Guide(60);
        field.start(.5,0,.5);
        for (int z=1;z<=50;z++) field.add(.5,z>=10 && z<22 ? -1/16. : 0,z+.5);
        List<Step> s=run(w,field,Runnable::run);
        assertTrue("got to "+last(s),last(s).z>40);
        for (int i=1;i<s.size();i++) {
            Step t=s.get(i),before=s.get(i-1);
            boolean crops=t.z+.3>10 && t.z-.3<22;
            if (crops && t.y<0 && before.y>t.y) assertTrue("fell on the carrots from "+before,before.y-t.y<.1);
        }
    }

    @Test
    public void noJumpingWithoutHeadroom() {
        // the short way is a tunnel with a step at the far end and the ceiling on our hair. the path goes around it
        MotionWorld w=world((x,y,z) -> y<0 || y==0 && z>=20 || x<3 && z>=6 && z<20 && y>=2 || (x<-1 || x>5) && y<6
                || x==3 && z>=6 && z<20 && y<6 ? STONE : AIR);
        Guide g=new Guide(60);
        g.start(.5,0,.5);
        for (int z=1;z<=4;z++) g.add(.5,0,z+.5);
        for (int x=1;x<=4;x++) g.add(x+.5,0,4.5);
        for (int z=5;z<=45;z++) g.add(4.5,z<20 ? 0 : 1,z+.5);
        List<Step> s=run(w,g,Runnable::run);
        assertTrue("stuck at "+last(s),last(s).z>35);
        assertTrue("took "+s.size(),s.size()<190);
    }

    @Test
    public void slowThinkingIsNotStopping() {
        // nobody ever answers. it should still only hand back with both feet on the floor
        MotionWorld w=world((x,y,z) -> y<0 ? STONE : AIR);
        List<Step> s=run(w,straight(40,z -> 0),r -> {});
        assertTrue(last(s).z>30);
        for (Step t:s) assertTrue(t.sprint);
    }

    @Test
    public void tiredLegsAndWaterAreNotOurs() {
        MotionWorld w=world((x,y,z) -> y<0 ? STONE : AIR);
        Guide g=straight(40,z -> 0);
        MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
        Body hungry=standing();
        hungry.food=4;
        Flow flow=new Flow(w,Runnable::run,.15f);
        assertNull(flow.next(hungry,0,Float.NaN,g,false,guard,() -> k -> k.yaw()));
        MotionWorld slabs=world((x,y,z) -> y<0 ? z>4 && z<8 ? SLIME : STONE : AIR);
        assertNull(new Flow(slabs,Runnable::run,.15f).next(standing(),0,Float.NaN,g,false,guard,() -> k -> k.yaw()));
    }

    @Test
    public void lakesAreForRunningInto() {
        double reached=0;
        for (int i=0;i<24;i++) {
            int top=i%3,shore=20+i/3;
            MotionWorld w=world((x,y,z) -> z<shore ? y<top ? STONE : AIR : y<-5 ? STONE : y<0 ? WATER : AIR);
            Guide g=straight(shore-1,z -> top);
            Flow flow=new Flow(w,Runnable::run,.15f);
            flow.pool(new Flow.Pool(.5,-1,shore+.5,.5,shore+3.5));
            MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
            MotionSim sim=new MotionSim(w);
            Body b=standing();
            b.y=top;
            sim.reset(b);
            float yaw=0;
            int t=0;
            for (;t<200 && !b.water;t++) {
                float now=yaw;
                Keys k=flow.next(b,yaw,Float.NaN,g,false,guard,() -> q -> q.yaw());
                assertNotNull("drop "+top+" gave up at "+b.z+" "+flow.why(),k);
                assertTrue(k.forward()==1 && k.sprint() && !k.sneak());
                assertTrue(Math.abs(Math.IEEEremainder(k.yaw()-now,360))<=14.2);
                yaw=k.yaw();
                sim.step(k);
            }
            assertTrue("drop "+top+" took "+t,t<shore*3.6);
            reached+=(b.z-shore)/24;
        }
        // a leap, on average, and not a wade
        assertTrue("only got "+reached,reached>1.8);
    }

    @Test
    public void leaveTheWholeTakeoffBlockForFourByThreeJumps() {
        MotionWorld w=world((x,y,z) -> y==-1 && (x==0 && z==0 || x==3 && z==4) ? STONE : AIR);
        Guide g=new Guide(2);
        g.start(.5,0,.5);
        g.add(3.5,0,4.5);
        Flow flow=new Flow(w,Runnable::run,.15f);
        flow.parkour(true);
        assertNull(flow.next(standing(),0,Float.NaN,g,true,new MotionGuard(w,true,g),() -> k -> k.yaw()));
    }

    @Test
    public void gapsAreJustLongerHops() {
        parkour=true;
        try {
            StringBuilder bad=new StringBuilder();
            for (int wide=1;wide<=3;wide++) for (int rise=-1;rise<=1;rise++) for (int at=14;at<22;at++) {
                if (wide==3 && rise==1) continue;
                int from=at,to=at+wide,up=rise;
                MotionWorld w=world((x,y,z) -> z<from ? y<0 ? STONE : AIR : z>=to && y<up ? STONE : AIR);
                Guide g=new Guide(60);
                g.start(.5,0,.5);
                for (int z=1;z<=50;z++) if (z<from || z>=to) g.add(.5,z<from ? 0 : up,z+.5);
                List<Step> s=run(w,g,Runnable::run);
                double low=s.stream().mapToDouble(Step::y).min().getAsDouble();
                assertTrue("fell in",low>-1.01);
                if (last(s).z<40 || s.size()>175) bad.append(wide+"/"+rise+"/"+at+" got to "+last(s).z+" in "+s.size()+"; ");
            }
            assertEquals("",bad.toString());
        } finally { parkour=false; }
    }

    @Test
    public void aShoreIsNotARavine() {
        // diagonally along the water with a wall on the other side. there is no way through that doesn't lean out over the lake
        MotionWorld w=world((x,y,z) -> z<6 ? y<0 ? STONE : AIR : z-6>x ? y<-3 ? STONE : y<0 ? WATER : AIR : y<(z-6<x ? 2 : 0) ? STONE : AIR);
        Guide g=new Guide(40);
        g.start(.5,0,.5);
        for (int z=1;z<=6;z++) g.add(.5,0,z+.5);
        for (int i=1;i<=24;i++) g.add(i+.5,0,6+i+.5);
        Flow flow=new Flow(w,Runnable::run,.15f);
        MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
        MotionSim sim=new MotionSim(w);
        Body b=standing();
        sim.reset(b);
        float yaw=0;
        int shrugs=0,t=0;
        for (;t<240 && b.z<22;t++) {
            Keys k=b.ground || flow.flying() ? flow.next(b,yaw,Float.NaN,g,false,guard,() -> q -> q.yaw()) : null;
            if (k!=null) yaw=k.yaw();
            else shrugs++;
            sim.step(k==null ? Keys.NONE : k);
            assertTrue("wet at "+b.x+" "+b.z,b.y>-.01);
        }
        assertTrue("got to "+b.z,b.z>=22);
        assertTrue("shrugged "+shrugs,shrugs<8);
    }

    @Test
    public void beachesAreNotSoft() {
        // down a steep hill to a narrow beach, and then the lake. the leap may start anywhere it doesn't end on the sand
        java.util.function.IntUnaryOperator floor=z -> z<20 ? 7 : z<27 ? 26-z : 0;
        MotionWorld w=world((x,y,z) -> z<30 ? y<floor.applyAsInt(z) ? STONE : AIR : y<-5 ? STONE : y<0 ? WATER : AIR);
        Guide g=straight(29,floor);
        Flow flow=new Flow(w,Runnable::run,.15f);
        flow.pool(new Flow.Pool(.5,-1,30.5,.5,33.5));
        MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
        MotionSim sim=new MotionSim(w);
        Body b=standing();
        b.y=7;
        sim.reset(b);
        float yaw=0;
        double top=b.y;
        for (int t=0;t<260 && !b.water;t++) {
            Keys k=flow.next(b,yaw,Float.NaN,g,false,guard,() -> q -> q.yaw());
            assertNotNull("gave up at "+b.z+" "+flow.why(),k);
            yaw=k.yaw();
            sim.step(k);
            top=Math.max(top,b.y);
            if (b.ground) {
                assertTrue("fell "+(top-b.y)+" at "+b.z,top-b.y<=3.01);
                top=b.y;
            }
        }
        assertTrue(b.water);
    }

    @Test
    public void pitsAreNotShortcuts() {
        // two deep, so there's no hopping back out. a way around the pit exists and is wide open
        parkour=true;
        try {
            for (int at=14;at<22;at++) for (int wide=1;wide<=3;wide++) {
                int from=at,to=at+wide;
                MotionWorld w=world((x,y,z) -> y<(z>=from && z<to && Math.abs(x)<4 ? -2 : 0) ? STONE : AIR);
                Guide g=new Guide(60);
                g.start(.5,0,.5);
                for (int z=1;z<=50;z++) if (z<from || z>=to) g.add(.5,0,z+.5);
                List<Step> s=run(w,g,Runnable::run);
                assertTrue("fell in at "+at+" "+wide,s.stream().mapToDouble(Step::y).min().getAsDouble()>-.01);
                assertTrue("got to "+last(s).z,last(s).z>40 && s.size()<175);
            }
        } finally { parkour=false; }
    }

    @Test
    public void climbsOutOfAPit() {
        // already at the bottom, with a ramp out on the left. the route goes over our heads
        parkour=true;
        try {
            for (int start=0;start<8;start++) {
                MotionWorld w=world((x,y,z) -> y<(z>=2 && z<6 ? x<4 ? -2 : x<6 ? -1 : 0 : 0) ? STONE : AIR);
                Guide g=new Guide(30);
                g.start(.5,0,.5);
                g.add(.5,0,1.5);
                for (int z=6;z<30;z++) g.add(.5,0,z+.5);
                Flow flow=new Flow(w,Runnable::run,.15f);
                flow.parkour(true);
                MotionGuard guard=new MotionGuard(w,true,g,3,new Passages(w,g));
                MotionSim sim=new MotionSim(w);
                Body b=standing();
                b.y=-2;
                b.z=2.6+start*.35;
                sim.reset(b);
                float yaw=0;
                for (int t=0;t<80;t++) {
                    if (!b.ground && !flow.flying()) break;
                    Keys k=flow.next(b,yaw,Float.NaN,g,false,guard,() -> q -> q.yaw());
                    if (k!=null) { yaw=k.yaw(); sim.step(k); } else sim.step(Keys.NONE);
                }
                assertTrue("start "+start+" still at "+b.z+" "+b.y,b.z>12 && b.y>-.01);
            }
        } finally { parkour=false; }
    }

    @Test
    public void somebodyShovedUsOffTheMap() {
        // seven blocks beside a route we only read six blocks around, and near the edge of that
        MotionWorld w=world((x,y,z) -> y<0 ? STONE : AIR);
        Guide g=straight(22,z -> 0);
        for (double x=-9.31;x<10;x+=.5) for (double z=1.18;z<32;z+=2) for (float yaw=-90;yaw<=90;yaw+=90) {
            Body b=standing();
            b.x=x;
            b.z=z;
            b.vx=.28*Math.signum(x);
            int here=g.nearestNode(b);
            new Flow.Search(new Flow.Ground(w,g,here,22,true),.15f,Float.NaN,true).run(b,yaw,12,4,Long.MAX_VALUE/4);
        }
        // walled in on the wrong side of it, so only a search can get us out
        MotionWorld box=world((x,y,z) -> y<0 || y<2 && x==8 ? STONE : AIR);
        Flow flow=new Flow(box,Runnable::run,.15f);
        MotionGuard guard=new MotionGuard(box,true,g,3,new Passages(box,g));
        Body b=standing();
        b.x=7.19;
        b.z=11.18;
        flow.next(b,-90,Float.NaN,g,true,guard,() -> q -> q.yaw());
    }
}
