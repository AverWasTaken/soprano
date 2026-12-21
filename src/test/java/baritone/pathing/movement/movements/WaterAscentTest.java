/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import org.junit.Test;

import static baritone.pathing.movement.movements.WaterAscent.Phase.*;
import static org.junit.Assert.*;

public class WaterAscentTest {
    private final WaterAscent move = new WaterAscent();

    @Test
    public void requiresBothPourConfirmationsAndFlowBeforeSwimming() {
        assertFalse(move.committed());
        assertTrue(move.advancing());
        move.pourSent();
        assertTrue(move.committed());
        assertEquals(POUR_SENT, move.tick(true, true, false, true, false, false));
        assertTrue(move.advancing());
        assertEquals(FLOW, move.tick(true, false, true, true, false, false));
        assertEquals(FLOW, move.tick(true, false, true, true, false, false));
        assertTrue(move.advancing());
        assertEquals(CLIMB, move.tick(true, false, true, true, true, false));
        assertFalse(move.advancing());
    }

    private void climb() {
        move.pourSent();
        assertEquals(POUR_SENT, move.tick(true, false, true, false, false, false));
        assertEquals(FLOW, move.tick(true, false, true, true, false, false));
        assertEquals(CLIMB, move.tick(true, false, true, true, true, false));
    }

    @Test
    public void keepsControlUntilBothPickupConfirmations() {
        climb();
        assertEquals(PICKUP, move.tick(true, false, true, true, false, true));
        move.pickupSent();
        assertEquals(PICKUP_SENT, move.tick(true, false, true, false, false, true));
        assertTrue(move.committed());
        assertEquals(DONE, move.tick(true, true, false, false, false, true));
        assertFalse(move.committed());
    }

    @Test
    public void neverClaimsExistingOrReplacedWater() {
        assertEquals(FAILED, move.tick(true, true, false, true, false, false));
        WaterAscent replacement = new WaterAscent();
        replacement.pourSent();
        assertEquals(FLOW, replacement.tick(true, false, true, true, false, false));
        assertEquals(FAILED, replacement.tick(true, false, true, false, false, false));
        assertFalse(replacement.committed());
    }

    @Test
    public void lostPourAndPickupAreNeverRetried() {
        move.pourSent();
        for (int i = 0; i < POUR_SENT.limit; i++) {
            assertEquals(POUR_SENT, move.tick(true, true, false, true, false, false));
        }
        assertEquals(FAILED, move.tick(true, true, false, true, false, false));
        WaterAscent lost = new WaterAscent();
        lost.pourSent();
        lost.tick(true, false, true, true, false, false);
        assertEquals(PICKUP, lost.tick(true, false, true, true, false, true));
        lost.pickupSent();
        for (int i = 0; i < PICKUP_SENT.limit; i++) {
            assertEquals(PICKUP_SENT, lost.tick(true, true, false, true, false, true));
        }
        assertEquals(FAILED, lost.tick(true, true, false, true, false, true));
    }

    @Test
    public void vetoDisarmsEvenAnOwnedSource() {
        climb();
        assertEquals(FAILED, move.tick(false, false, true, true, false, true));
        assertFalse(move.committed());
    }

    @Test
    public void stalledSwimReclaimsAndStillFails() {
        climb();
        for (int i = 0; i < CLIMB.limit; i++) {
            assertEquals(CLIMB, move.tick(true, false, true, true, true, false));
        }
        assertEquals(RECOVER, move.tick(true, false, true, true, true, false));
        waitForFloor();
        move.pickupSent();
        assertEquals(FAILED, move.tick(true, true, false, false, false, false));
    }

    @Test
    public void softVetoCleansUpOnceBeforeReplanning() {
        climb();
        move.abortClimb();
        assertEquals(RECOVER, move.tick(true, false, true, true, true, false));
        assertTrue(move.committed());
        waitForFloor();
        move.pickupSent();
        assertEquals(PICKUP_SENT, move.tick(true, false, true, true, false, true));
        assertEquals(FAILED, move.tick(true, true, false, false, false, true));
        assertFalse(move.committed());
    }

    private void waitForFloor() {
        // Simulate a late landing after a veto near the four-block crest.
        // No pickup is sent while airborne. The timeout must not drop ownership.
        for (int i = 0; i < 40; i++) {
            assertEquals(RECOVER, move.tick(true, false, true, true, true, false));
        }
    }

    @Test
    public void vetoDuringPourWaitsForProofBeforeCleanup() {
        move.pourSent();
        move.abortClimb();
        assertEquals(POUR_SENT, move.tick(true, true, false, true, false, false));
        assertFalse(move.advancing());
        assertEquals(RECOVER, move.tick(true, false, true, true, false, false));
        assertFalse(move.advancing());
        assertEquals(FAILED, move.tick(true, false, false, true, false, false));
    }

    @Test
    public void stopDuringRunInKeepsTheBucketButEndsTheClimb() {
        move.pourSent();
        assertEquals(FLOW, move.tick(true, false, true, true, false, false));
        move.abortClimb();
        assertFalse(move.advancing());
        assertEquals(RECOVER, move.tick(true, false, true, true, true, false));
        assertTrue(move.committed());
        move.pickupSent();
        assertEquals(PICKUP_SENT, move.tick(true, false, true, false, false, false));
        assertEquals(FAILED, move.tick(true, true, false, false, false, false));
        assertFalse(move.committed());
        assertFalse(move.advancing());
    }

    @Test
    public void driftingOffExitKeepsOwnershipButCannotStall() {
        climb();
        assertEquals(PICKUP, move.tick(true, false, true, true, false, true));
        assertEquals(RECOVER, move.tick(true, false, true, true, false, false));
        for (int i = 0; i < RECOVER.limit; i++) {
            assertEquals(RECOVER, move.tick(true, false, true, true, false, false));
        }
        assertEquals(FAILED, move.tick(true, false, true, true, false, false));
    }
}
