package baritone.behavior;

import baritone.api.utils.Rotation;
import baritone.behavior.LookBehavior.Target.Mode;
import baritone.pathing.movement.MovementState;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FreeLookTest {
    @Test
    public void steeringKeepsTheViewFreeWithOrWithoutServerYaw() {
        assertEquals(Mode.PACKET, Mode.movement(true, false, true, false, false));
        assertEquals(Mode.NONE, Mode.movement(true, false, false, false, false));
        assertEquals(Mode.CLIENT, Mode.movement(false, false, true, false, false));
    }

    @Test
    public void jumpPlacementNeedsTheServerRayEvenWhenSteeringDoesNot() {
        assertEquals(Mode.PACKET, Mode.movement(true, false, true, true, true));
        assertEquals(Mode.PACKET, Mode.movement(true, false, false, true, true));
        assertEquals(Mode.CLIENT, Mode.movement(false, false, true, true, true));
    }

    @Test
    public void preAimReservesTheRayWithoutClickingAndLandingReleasesIt() {
        MovementState state = new MovementState();
        state.setPlacementTarget(new Rotation(90, 63));
        assertTrue(state.getTarget().hasToForceRotations());
        assertTrue(state.getInputStates().isEmpty());
        state.setTarget(new MovementState.MovementTarget(new Rotation(90, 0), false));
        assertFalse(state.getTarget().hasToForceRotations());
    }

    @Test
    public void standardBlockAimStillFollowsBlockFreeLook() {
        assertEquals(Mode.CLIENT, Mode.movement(true, false, true, true, false));
        assertEquals(Mode.SERVER, Mode.movement(true, true, true, true, false));
        assertEquals(Mode.SERVER, Mode.movement(true, true, true, true, true));
    }
}
