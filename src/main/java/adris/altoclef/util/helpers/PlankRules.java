package adris.altoclef.util.helpers;

import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.TrapDoorBlock;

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

    private PlankRules() {
    }

    // the stuff a house has and a mineshaft doesn't: a way in, a bed, storage, a workbench, windows, light. one of these
    // near a plank and it's somebody's wall, not loot. (shipwreck planks next to their chest get skipped too, fine, the
    // badlands are full of mineshaft)
    public static boolean buildMarker(Block block) {
        return block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof AbstractBedBlock
                || block instanceof AbstractChestBlock || block instanceof BarrelBlock || block instanceof CraftingTableBlock
                || block instanceof AbstractFurnaceBlock || block instanceof TransparentBlock || block instanceof StainedGlassPaneBlock
                || block == Blocks.GLASS_PANE || block instanceof BaseTorchBlock || block instanceof LanternBlock
                || block instanceof SignBlock || block instanceof BellBlock || block == Blocks.BOOKSHELF;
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

    // surfaceTop: the highest solid block of the column the first time we looked at it. first look on purpose: once
    // we dig the top plank out, the one under it would be "the top" and we'd follow the column down into whatever
    // it was the roof of. solidBelow: something under the plank, so the hole doesn't open into a corridor and the drop
    // doesn't fall into one (and us after it)
    public static boolean safePlank(int y, int surfaceTop, boolean solidBelow) {
        return y >= surfaceTop - MAX_DEPTH && solidBelow;
    }
}
