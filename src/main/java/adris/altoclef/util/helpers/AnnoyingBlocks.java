package adris.altoclef.util.helpers;

import adris.altoclef.AltoClef;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FlowerBlock;

import java.util.Set;
import java.util.function.Predicate;

// blocks that make the player "stuck" without being solid: vines, ladders, fences and friends.
// this used to be copy pasted into six tasks, five of which had the check returning inside their for loop
public final class AnnoyingBlocks {
    private static final Set<Block> ANNOYING = Set.of(
            Blocks.VINE,
            Blocks.NETHER_SPROUTS,
            Blocks.CAVE_VINES,
            Blocks.CAVE_VINES_PLANT,
            Blocks.TWISTING_VINES,
            Blocks.TWISTING_VINES_PLANT,
            Blocks.WEEPING_VINES_PLANT,
            Blocks.LADDER,
            Blocks.BIG_DRIPLEAF,
            Blocks.BIG_DRIPLEAF_STEM,
            Blocks.SMALL_DRIPLEAF,
            Blocks.TALL_GRASS,
            // the port turned the old Blocks.GRASS (the plant) into GRASS_BLOCK, which is the dirt on every hill
            Blocks.SHORT_GRASS,
            Blocks.SWEET_BERRY_BUSH
    );

    private AnnoyingBlocks() {
    }

    public static boolean isAnnoying(Block block) {
        return ANNOYING.contains(block)
                || block instanceof DoorBlock
                || block instanceof FenceBlock
                || block instanceof FenceGateBlock
                || block instanceof FlowerBlock;
    }

    // could one of these be what the player is caught on. happens all the time in mineshafts, swamps and jungles
    public static boolean nearPlayer(AltoClef mod) {
        return near(mod.getPlayer().blockPosition(), pos -> isAnnoying(mod.getWorld().getBlockState(pos).getBlock()));
    }

    // the feet, the head and the eight cells around each
    static boolean near(BlockPos feet, Predicate<BlockPos> annoying) {
        for (int dy = 0; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (annoying.test(feet.offset(dx, dy, dz))) return true;
                }
            }
        }
        return false;
    }
}
