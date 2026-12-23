package adris.altoclef.tasks.construction;

import net.minecraft.core.BlockPos;
import org.junit.Test;

import static org.junit.Assert.*;

public class MiningPositionTest {
    private final MiningPosition position = new MiningPosition();
    private final BlockPos feet = new BlockPos(155, 94, 147);

    @Test
    public void restartingTheSameCrackMakesUsMoveAndIgnoreTheOldRay() {
        int tick = 0;
        while (tick < 100 && !position.move(feet, tick % 4 != 0, (tick % 4) * .03, 6)) tick++;
        assertTrue(tick < 100);
        assertTrue(position.move(feet, true, .1, 6));
        assertTrue(position.move(feet, false, 0, 6));
        assertFalse(position.move(feet.north(), true, 0, 6));
    }

    @Test
    public void aSlowBreakAndTimeAwayFromTheBlockDoNotCountAsMisses() {
        for (int i = 0; i < 150; i++) {
            assertFalse(position.move(feet, false, 0, 6));
            assertFalse(position.move(feet, true, i / 150.0, 6));
        }
    }

    @Test
    public void aBlockedStepDoesNotSuppressMiningForever() {
        for (int i = 1; i < MiningPosition.STALL_TICKS; i++) assertFalse(position.move(feet, true, 0, 1));
        assertTrue(position.move(feet, true, 0, 1));
        for (int i = 1; i < MiningPosition.MOVE_TICKS; i++) assertTrue(position.move(feet, false, 0, 1));
        assertFalse(position.move(feet, true, 0, 1));
    }
}
