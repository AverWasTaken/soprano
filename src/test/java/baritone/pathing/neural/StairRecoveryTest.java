/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import org.junit.Test;

import static org.junit.Assert.*;

public class StairRecoveryTest {
    @Test public void shortenOneFlightToUseTheStumpWithoutDroppingSprint() throws Exception {
        var plan=new StairPlan();
        var stump=new StairPlan.Terrain(3,0,1<<4,0,1<<4);
        for (int a=0;a<StairPlan.ACTIONS;a++) {
            assertFalse(Double.isFinite(plan.score(stump,9.5,0,a)));
        }
        try (var in=getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-3-Recovery.bin")) {
            var actor=CadenceModel.readRecovery(in).new Session();
            int a=plan.recover(actor,stump,9.5,0);
            assertTrue(a>=StairPlan.ACTIONS && Double.isFinite(plan.score(stump,9.5,0,a)));
            assertEquals(7,StairPlan.single(a));
            assertEquals(4,StairPlan.pair(a));
            assertEquals(1,stump.needed());
            assertEquals(3,stump.next(a,1));
            int across=0;
            for (int age=0;age<=9;age++) across+=StairPlan.strafe(a,1,age);
            assertEquals(0,across);
            assertEquals(-1,plan.recover(actor,stump,9.5,.45));
            assertEquals(-1,plan.recover(actor,new StairPlan.Terrain(3,0,16,128,16),9.5,0));
        }
    }

    @Test public void adjustTheSecondLandingWithoutChangingTheFirstOrBuyingExtraBlocks() {
        var plan=new StairPlan();
        var flat=new StairPlan.Terrain(3,0,0);
        int adjusted=plan.adjust(flat,93,6.1,.29416);
        assertEquals(7,StairPlan.single(adjusted));
        assertEquals(3,StairPlan.pair(adjusted));
        assertTrue(flat.accepts(adjusted));
        assertEquals(StairPlan.launch(93),StairPlan.launch(adjusted));
        var fixed=new StairPlan.Terrain(3,0,16,0,16);
        int shortened=plan.adjust(fixed,93,6.1,.29416);
        assertEquals(4,StairPlan.pair(shortened));
        assertEquals(3,fixed.next(shortened,1));
        assertTrue(fixed.accepts(shortened));
        var plant=new StairPlan.Terrain(3,0,0,8);
        assertEquals(4,StairPlan.pair(plan.adjust(plant,93,6.1,.29416)));
    }
}
