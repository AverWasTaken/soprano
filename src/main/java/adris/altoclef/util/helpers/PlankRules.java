package adris.altoclef.util.helpers;

import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HangingSignBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;

import java.util.HashSet;
import java.util.Set;

// planks out of the world when there is no tree to chop (badlands, deserts). the catch, and why this was commented out
// for years: the planks out there are mostly mineshafts, and a bot that follows them down ends up in a cave spider
// corridor. so a plank only counts when it is on top of the ground and has ground under it
public final class PlankRules {

    // a log this close is a tree to go chop, planks are only for when there is nothing to chop
    public static final double LOG_NEAR = 128;
    // once we're on planks a log has to come this much closer than LOG_NEAR to switch back. every switch swaps the
    // miner for a new one, and walking along the 128 line would swap it every few steps
    public static final double LOG_BACK = 96;
    // how far under the top of its column (as it was when we first looked) a plank may sit. 1 is the top block and the one
    // under it, a corridor roof with a bit of dirt over it is already too deep
    public static final int MAX_DEPTH = 1;

    // how far round the feet CollectPlanksTask looks for a plank it would take. 24 is a 49 block cube, once a second
    public static final int PLANK_SEARCH = 24;
    // how far from a plank we look for signs of somebody living there (BUILD_RADIUS each way, a box)
    public static final int BUILD_RADIUS = 5;

    // the extra markers base-log filtering takes as signs of a build. PlankRules.buildMarker stays as it always was so
    // turning ignoreBasesWhenMining off leaves the old plank gather identical
    private static final Set<Block> BASE_ONLY_BLOCKS = new HashSet<>();

    static {
        BASE_ONLY_BLOCKS.addAll(Blocks.WOOL.asList());
        BASE_ONLY_BLOCKS.addAll(Blocks.CARPET.asList());
        BASE_ONLY_BLOCKS.addAll(Blocks.DYED_SHULKER_BOX.asList());
        BASE_ONLY_BLOCKS.add(Blocks.SHULKER_BOX);
        BASE_ONLY_BLOCKS.add(Blocks.ENDER_CHEST);
        BASE_ONLY_BLOCKS.add(Blocks.LADDER);
        BASE_ONLY_BLOCKS.add(Blocks.ENCHANTING_TABLE);
        BASE_ONLY_BLOCKS.add(Blocks.ANVIL);
        BASE_ONLY_BLOCKS.add(Blocks.CHIPPED_ANVIL);
        BASE_ONLY_BLOCKS.add(Blocks.DAMAGED_ANVIL);
        BASE_ONLY_BLOCKS.add(Blocks.SMITHING_TABLE);
        BASE_ONLY_BLOCKS.add(Blocks.CARTOGRAPHY_TABLE);
        BASE_ONLY_BLOCKS.add(Blocks.FLETCHING_TABLE);
        BASE_ONLY_BLOCKS.add(Blocks.LOOM);
        BASE_ONLY_BLOCKS.add(Blocks.STONECUTTER);
        BASE_ONLY_BLOCKS.add(Blocks.GRINDSTONE);
        BASE_ONLY_BLOCKS.add(Blocks.COMPOSTER);
        // planks and other wooden build pieces: a sideways log sitting among them is a roof beam or a wall, not a tree
        for (Block plank : new Block[]{
                Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS, Blocks.BIRCH_PLANKS, Blocks.JUNGLE_PLANKS, Blocks.ACACIA_PLANKS,
                Blocks.CHERRY_PLANKS, Blocks.DARK_OAK_PLANKS, Blocks.PALE_OAK_PLANKS, Blocks.MANGROVE_PLANKS,
                Blocks.POPLAR_PLANKS, Blocks.BAMBOO_PLANKS, Blocks.BAMBOO_MOSAIC, Blocks.CRIMSON_PLANKS, Blocks.WARPED_PLANKS
        }) {
            BASE_ONLY_BLOCKS.add(plank);
        }
    }

    private PlankRules() {
    }

    // the old house markers for the plank gather: a way in, a bed, storage, a workbench, windows, light. one of these
    // near a plank and it's somebody's wall, not loot. (shipwreck planks next to their chest get skipped too, fine, the
    // badlands are full of mineshaft)
    public static boolean buildMarker(Block block) {
        return block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof AbstractBedBlock
                || block instanceof AbstractChestBlock || block instanceof BarrelBlock || block instanceof CraftingTableBlock
                || block instanceof AbstractFurnaceBlock || block instanceof TransparentBlock || block instanceof StainedGlassPaneBlock
                || block == Blocks.GLASS_PANE || block instanceof BaseTorchBlock || block instanceof LanternBlock
                || block instanceof SignBlock || block instanceof BellBlock || block == Blocks.BOOKSHELF;
    }

    // everything that makes a log part of a player's build, not just the plank gather's markers above. wool and carpet
    // are explicit colour families so natural moss carpet does not count; stairs, slabs and fences catch roof beams,
    // floors and log walls built around a sideways log
    public static boolean baseMarker(Block block) {
        return buildMarker(block) || BASE_ONLY_BLOCKS.contains(block)
                || block instanceof FenceGateBlock || block instanceof FenceBlock || block instanceof LadderBlock
                || block instanceof HangingSignBlock || block instanceof WallHangingSignBlock
                || block instanceof StairBlock || block instanceof SlabBlock
                || block instanceof ShulkerBoxBlock || block instanceof EnderChestBlock
                || block instanceof AnvilBlock || block instanceof EnchantingTableBlock;
    }

    // the setting, the old "logs only" switch some tasks still push, and no tree to go to instead. scanned: the tracker
    // has actually looked for logs. before that "no log near" only means nobody checked, and the first tick of every
    // planks job would go plank hunting. nearestLog is MAX_VALUE when none is tracked. anything but planks mode keeps
    // the plain logs miner, which is the only one the tree logic (MineAnchor.logsOnly) runs for
    public static boolean plankMode(boolean setting, boolean exclusivelyLogs, boolean logsInNether, boolean scanned,
                                    double nearestLog, boolean wasPlankMode) {
        if (!setting || exclusivelyLogs || logsInNether || !scanned) {
            return false;
        }
        return nearestLog >= (wasPlankMode ? LOG_BACK : LOG_NEAR);
    }

    // surfaceTop: the highest solid block of the column the first time we looked. first look on purpose: once
    // we dig the top plank out, the one under it would be "the top" and we'd follow the column down into whatever
    // it was the roof of. solidBelow: something under the plank, so the hole doesn't open into a corridor and the drop
    // doesn't fall into one (and us after it)
    public static boolean safePlank(int y, int surfaceTop, boolean solidBelow) {
        return y >= surfaceTop - MAX_DEPTH && solidBelow;
    }
}
