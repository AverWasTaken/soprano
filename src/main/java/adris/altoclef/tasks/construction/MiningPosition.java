package adris.altoclef.tasks.construction;

import net.minecraft.core.BlockPos;

// A ray can just graze the edge of a block without letting us finish a break. Repeatedly
// starting the same crack, or briefly walking and aiming again, must not renew the wait.
final class MiningPosition {
    static final int STALL_TICKS = 30;
    static final int MOVE_TICKS = 60;
    private int attempts;
    private double best;
    private BlockPos badFeet;
    private int moving;

    void reset() {
        attempts = 0;
        best = 0;
        badFeet = null;
    }

    boolean move(BlockPos feet, boolean trying, double progress, int delay) {
        if (badFeet != null) {
            if (badFeet.equals(feet) && ++moving < MOVE_TICKS) return true;
            reset();
        }
        if (!trying) return false;
        if (progress > best) {
            best = progress;
            attempts = 0;
        } else if (++attempts >= STALL_TICKS + Math.max(0, delay - 1)) {
            badFeet = feet.immutable();
            moving = 0;
            return true;
        }
        return false;
    }
}
