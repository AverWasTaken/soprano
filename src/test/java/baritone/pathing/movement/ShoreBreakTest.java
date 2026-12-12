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

package baritone.pathing.movement;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShoreBreakTest {

    // Helper #11 timed out twice on this ascent, looking alternately at grass and leaves.
    private static final BlockPos WATER = new BlockPos(3, 62, 38);
    private static final BlockPos BANK = new BlockPos(3, 63, 39);

    @Test
    public void aimsAtTheExposedFaceOfEachBlockOnTheAscent() {
        assertTrue(ShoreBreak.shoreStep(WATER, BANK));
        assertEquals(new Vec3(3.5, 63.5, 39), ShoreBreak.face(WATER, BANK));
        assertEquals(new Vec3(3.5, 64.5, 39), ShoreBreak.face(WATER, BANK.above()));
        assertEquals(new Vec3(3.5, 64, 38.5), ShoreBreak.face(WATER, WATER.above(2)));
    }

    @Test
    public void coversLevelBanksButLeavesDivesAndPillarsAlone() {
        assertTrue(ShoreBreak.shoreStep(WATER, WATER.west()));
        assertEquals(new Vec3(3, 62.5, 38.5), ShoreBreak.face(WATER, WATER.west()));
        assertFalse(ShoreBreak.shoreStep(WATER, WATER.above()));
        assertFalse(ShoreBreak.shoreStep(WATER, WATER.south().below()));
    }

    @Test
    public void staysOnTheBottomOrTapsJumpOnlyAsItSinks() {
        assertFalse(ShoreBreak.jump(0.89, 0, true, false));
        assertFalse(ShoreBreak.jump(0.15, -0.02, false, false));
        assertTrue(ShoreBreak.jump(0.72, -0.02, false, false));
        assertFalse(ShoreBreak.jump(0.72, 0.02, false, false));
        assertTrue(ShoreBreak.jump(1.8, 0, true, true));
    }

    @Test
    public void repeatedMissesAndRestartsFailBeforeTheReported136TickTimeout() {
        ShoreBreak dig = new ShoreBreak();
        boolean stalled = false;
        for (int tick = 0; tick < 60; tick++) {
            // Four ticks of damage, then a miss resets the break and the same damage repeats.
            stalled = dig.stalled(BANK, (tick % 5) * 0.03F, 6);
            if (stalled) break;
        }
        assertTrue(stalled);
    }

    @Test
    public void slowContinuousBreakAndNextBlockGetTheirFullTime() {
        ShoreBreak dig = new ShoreBreak();
        for (int tick = 0; tick < 250; tick++) {
            assertFalse(dig.stalled(BANK, tick / 250F, 6));
        }
        assertFalse(dig.stalled(BANK.above(), 0.99F, 6));
        for (int tick = 0; tick < 5; tick++) {
            assertFalse(dig.stalled(BANK.above(), 0, 6));
        }
        for (int tick = 1; tick < 100; tick++) {
            assertFalse(dig.stalled(BANK.above(), tick / 100F, 6));
        }
    }

    @Test
    public void noHitsGiveUpAfterTheConfiguredBreakDelayAndTwoSeconds() {
        ShoreBreak dig = new ShoreBreak();
        assertFalse(dig.stalled(BANK, 0, 6));
        for (int tick = 1; tick < 5 + 40; tick++) {
            assertFalse(dig.stalled(BANK, 0, 6));
        }
        assertTrue(dig.stalled(BANK, 0, 6));
    }
}
