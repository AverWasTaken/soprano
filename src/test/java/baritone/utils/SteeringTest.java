/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

import baritone.api.utils.input.Input;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class SteeringTest {

    private InputOverrideHandler keys;

    // the real constructor wants a whole baritone
    @Before
    public void setUp() throws ReflectiveOperationException {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        keys = (InputOverrideHandler) ((sun.misc.Unsafe) f.get(null)).allocateInstance(InputOverrideHandler.class);
        Field map = InputOverrideHandler.class.getDeclaredField("inputForceStateMap");
        map.setAccessible(true);
        map.set(keys, new HashMap<>());
    }

    @Test
    public void steeringOutlivesItsOwnKeys() {
        keys.steer(0.25F, -0.5F);
        assertEquals(0.25F, keys.steering().x, 0);
        assertEquals(-0.5F, keys.steering().y, 0);
        assertTrue(keys.isInputForcedDown(Input.MOVE_LEFT));
        assertTrue(keys.isInputForcedDown(Input.MOVE_BACK));
    }

    // going up or down on the way isn't somebody else walking
    @Test
    public void jumpAndSneakLeaveItAlone() {
        keys.steer(0.25F, 0);
        keys.setInputForceState(Input.JUMP, true);
        keys.setInputForceState(Input.SNEAK, false);
        assertEquals(0.25F, keys.steering().x, 0);
    }

    // what BuilderProcess.onLostControl does on a stop mid flight
    @Test
    public void lettingGoOfTheKeysLetsGoOfTheSteering() {
        for (Input input : new Input[]{Input.MOVE_FORWARD, Input.MOVE_BACK, Input.MOVE_LEFT, Input.MOVE_RIGHT}) {
            keys.steer(0.25F, -0.5F);
            keys.setInputForceState(input, false);
            assertNull(keys.steering());
        }
    }

    @Test
    public void theNextWalkGetsWholeKeys() {
        keys.steer(0.25F, -0.5F);
        keys.setInputForceState(Input.MOVE_FORWARD, true);
        assertNull(keys.steering());
    }
}
