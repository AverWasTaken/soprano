package baritone.pathing.movement.movements;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

// the pure half of MovementAscend's "we're standing where the block goes, step back". backing up only ever fixes our own
// box in the cell, a mob in it is not moved by us walking away. S goes wherever we happen to be facing away from, and while
// aiming at the side of a block that is over the side of the cliff, so the way back comes with a yaw
public final class AscendBackUp {

    private AscendBackUp() {
    }

    // our box overlaps the cell the block goes in
    public static boolean boxInCell(AABB box, BlockPos cell) {
        return box.intersects(new AABB(cell));
    }

    // face this and hold S, and we end up in the middle of the block we're standing on
    public static float yaw(double x, double z, int srcX, int srcZ) {
        return (float) Math.toDegrees(Math.atan2(srcX + 0.5 - x, z - srcZ - 0.5));
    }
}
