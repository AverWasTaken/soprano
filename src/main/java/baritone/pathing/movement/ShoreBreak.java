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

// While clearing a bank, keep the standing eye steady. The climb starts when the block is gone.
final class ShoreBreak {

    static final int STALL_TICKS = 40;
    private BlockPos target;
    private float best;
    private int stalled;

    static boolean shoreStep(BlockPos src, BlockPos dest) {
        int rise = dest.getY() - src.getY();
        return (rise == 0 || rise == 1)
                && Math.abs(dest.getX() - src.getX()) + Math.abs(dest.getZ() - src.getZ()) == 1;
    }

    // The middle of the near face stays clear of the seams between stacked blocks, even right against
    // the wall. An ascend can also need to clear a block directly over the player's head.
    static Vec3 face(BlockPos src, BlockPos block) {
        int dx = Integer.signum(src.getX() - block.getX());
        int dz = Integer.signum(src.getZ() - block.getZ());
        return new Vec3(block.getX() + 0.5 + dx * 0.5, block.getY() + (dx == 0 && dz == 0 ? 0 : 0.5),
                block.getZ() + 0.5 + dz * 0.5);
    }

    // Stand on a shallow bottom to mine at full speed. Over deep water, a short tap as we drift
    // down keeps the feet in the top water cell and the standing eye well above the surface.
    static boolean jump(double depth, double velocityY, boolean shallow, boolean wantsAir) {
        return wantsAir || !shallow && depth >= 0.7 && velocityY <= 0;
    }

    // A miss aborts the break. Cracking the same first few pixels over and over isn't progress.
    // Ignore the first sample on a new target, which can still belong to the previous block.
    boolean stalled(BlockPos block, float progress, int breakDelay) {
        if (!block.equals(target)) {
            target = block;
            best = 0;
            stalled = -Math.max(0, breakDelay - 1);
        } else if (progress > best) {
            best = progress;
            stalled = 0;
        } else {
            stalled++;
        }
        return stalled >= STALL_TICKS;
    }
}
