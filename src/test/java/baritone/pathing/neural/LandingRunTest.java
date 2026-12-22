/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import org.junit.Test;

import static baritone.pathing.neural.Material.*;
import static org.junit.Assert.*;

public class LandingRunTest {
    private static class Bank implements MotionWorld {
        int end=8;
        public Material at(int x,int y,int z) {
            return y==-1 && (z<=0 || z>=2 && z<=end) ? STONE : AIR;
        }
        public void boxes(int x,int y,int z,BoxList boxes) {
            if (at(x,y,z)==STONE) boxes.add(x,y,z,x+1,y+1,z+1);
        }
    }

    private static Guide path(int end) {
        Guide g=new Guide(10);
        g.start(.5,0,.5);
        for (int z=2;z<=end;z++) g.add(.5,0,z+.5);
        return g;
    }

    private static Body runner() {
        Body b=new Body();
        b.x=b.z=.5;
        b.vz=.153;
        b.vy=-.0784;
        b.sprint=b.ground=b.previousForward=true;
        return b;
    }

    @Test public void sprintAcrossShortGapAndRecheckTheWholeSlide() {
        Bank bank=new Bank();
        Body b=runner();
        Guide g=path(8);
        Flight flight=new Flight(bank,g);
        Flight.Plan plan=new Flight.Plan();
        float[] scores=new float[Flight.ACTIONS];
        scores[3]=10; // model would aim to stop on the lip
        assertTrue(flight.targets(b,g,true,t -> flight.choose(b,t,scores,true,plan)));
        assertTrue(plan.target.runout());
        assertTrue(plan.z[plan.length]>3);
        for (int i=0;i<plan.length;i++) assertTrue(plan.inputs[i].sprint());
        assertTrue(flight.safe(b,plan,0,plan.inputs[0],0,0));
        bank.end=2;
        assertFalse(flight.safe(b,plan,0,plan.inputs[0],0,0));
    }

    @Test public void diagonalThreeBlockGapCarriesPastTheFirstSquare() {
        // Two measured arrivals, plus a full stride of intermediate starts.
        replay(-.559706,-.5016,.007521,.153064);
        replay(-.522657,-.362834,.003513,.153192);
        for (int i=0;i<=7;i++) replay(-.53,-.52+i*.04,.006,.153);
    }

    private void replay(double x,double zStart,double vx,double vz) {
        Bank bank=new Bank() {
            @Override public Material at(int x,int y,int z) {
                return y==-1 && (z<=0 || z>=4 && z<=end) ? STONE : AIR;
            }
        };
        Body b=runner();
        b.x=x; b.z=zStart; b.vx=vx; b.vz=vz;
        Guide g=new Guide(10);
        g.start(-.5,0,-.5);
        g.add(-.5,0,.5);
        for (int z=4;z<=8;z++) g.add(.5,0,z+.5);
        Flight flight=new Flight(bank,g);
        Flight.Plan plan=new Flight.Plan();
        float[] scores=new float[Flight.ACTIONS];
        scores[195]=10;
        assertTrue(flight.targets(b,g,true,t -> flight.choose(b,t,scores,true,plan)));
        assertTrue("start "+zStart,plan.target.runout());
        assertNotNull(plan.target.gap());
        for (int i=0;i<plan.length;i++) assertTrue(plan.inputs[i].sprint());
        assertTrue(flight.safe(b,plan,0,plan.inputs[0],0,0));
        bank.end=3;
        assertFalse(flight.safe(b,plan,0,plan.inputs[0],0,0));
    }

    @Test public void noExtensionPastGoalBendDropOrPermission() {
        Bank bank=new Bank();
        Body b=runner();
        Flight f=new Flight(bank);
        assertFalse(f.targets(b,path(8),false,t -> true));
        assertFalse(f.targets(b,path(2),true,Flight.Target::runout));
        Guide bend=path(3);
        bend.add(1.5,0,3.5);
        assertFalse(f.targets(b,bend,true,Flight.Target::runout));
        bank.end=3;
        assertFalse(f.targets(b,path(8),true,Flight.Target::runout));
        bank.end=8;
        b.sprintAllowed=false;
        assertFalse(f.targets(b,path(8),true,Flight.Target::runout));
    }
}
