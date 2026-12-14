package adris.altoclef.util.helpers;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

// decides whether a log could be part of a tree rather than somebody's build. no world here: the caller hands in block
// reads and whether a build block was placed by us, so the rules test with a stub view. the world half and its cache
// live in BaseLogScan
public final class BaseLogRules {
    public static final int DEFAULT_RADIUS = 4;
    // the build scan is (2r+1)^3 reads per candidate, so the radius is clamped instead of trusting a huge setting
    public static final int MAX_RADIUS = 8;
    // how far around the top of the trunk we look for natural leaves
    public static final int LEAF_RADIUS = 4;
    public static final int LEAF_UP = 4;
    public static final int LEAF_DOWN = 2;
    // the tallest trunks in vanilla are well under this; the cap keeps the column walk finite on odd terrain
    public static final int TRUNK_UP = 32;

    // null means not loaded or unknown; the caller checks the area is loaded before asking
    public interface View {
        BlockState stateAt(int x, int y, int z);

        boolean placedByUs(int x, int y, int z);
    }

    private BaseLogRules() {
    }

    public static int clampRadius(int radius) {
        return Math.max(0, Math.min(radius, MAX_RADIUS));
    }

    // true when the switch is off so the gather behaves exactly as it did before this filter existed
    public static boolean allowed(boolean ignoreBasesWhenMining, View view, int logX, int logY, int logZ, int radius) {
        return allowed(ignoreBasesWhenMining, view, logX, logY, logZ, radius, false);
    }

    public static boolean allowed(boolean ignoreBasesWhenMining, View view, int logX, int logY, int logZ, int radius, boolean inNether) {
        if (!ignoreBasesWhenMining) {
            return true;
        }
        return allowed(view, logX, logY, logZ, radius, inNether);
    }

    public static boolean allowed(View view, int logX, int logY, int logZ, int radius) {
        return allowed(view, logX, logY, logZ, radius, false);
    }

    public static boolean allowed(View view, int logX, int logY, int logZ, int radius, boolean inNether) {
        BlockState state = view.stateAt(logX, logY, logZ);
        if (state == null) {
            return true;
        }
        // a build block anywhere near is the strongest sign: log walls, pillars, roof beams and a log beside a furnace
        if (hasBuildBlockNear(view, logX, logY, logZ, clampRadius(radius))) {
            return false;
        }
        // fallen logs lie flat with no canopy; a horizontal log with no build blocks around it is fine to take
        if (isHorizontal(state)) {
            return true;
        }
        // nether stems and hyphae are a different kind of tree only in the nether: no LeavesBlock canopy there, giant
        // fungi grow wart blocks or shroomlight instead. in the overworld a stem pillar is a build and still fails below
        if (inNether && isNetherStem(state.getBlock())) {
            return true;
        }
        // a vertical log needs a real tree's leaves somewhere around its top. player-placed leaves are persistent and
        // do not count as a tree
        return hasNaturalLeavesNearTrunkTop(view, logX, logY, logZ);
    }

    private static boolean hasBuildBlockNear(View view, int x, int y, int z, int radius) {
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    int bx = x + dx;
                    int by = y + dy;
                    int bz = z + dz;
                    BlockState state = view.stateAt(bx, by, bz);
                    if (state == null) {
                        continue;
                    }
                    if (PlankRules.baseMarker(state.getBlock()) && !view.placedByUs(bx, by, bz)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    // walks up the contiguous vertical trunk and looks for a non-persistent leaves block around its top
    private static boolean hasNaturalLeavesNearTrunkTop(View view, int x, int y, int z) {
        int top = y;
        for (int i = 0; i < TRUNK_UP; i++) {
            BlockState above = view.stateAt(x, top + 1, z);
            if (above == null || !isLog(above) || isHorizontal(above)) {
                break;
            }
            top++;
        }
        for (int dx = -LEAF_RADIUS; dx <= LEAF_RADIUS; dx++) {
            for (int dz = -LEAF_RADIUS; dz <= LEAF_RADIUS; dz++) {
                for (int dy = -LEAF_DOWN; dy <= LEAF_UP; dy++) {
                    BlockState state = view.stateAt(x + dx, top + dy, z + dz);
                    if (naturalLeaves(state)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isLog(BlockState state) {
        return state.getBlock() instanceof RotatedPillarBlock;
    }

    private static boolean isHorizontal(BlockState state) {
        if (!state.hasProperty(RotatedPillarBlock.AXIS)) {
            return false;
        }
        return state.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y;
    }

    private static boolean isNetherStem(net.minecraft.world.level.block.Block block) {
        return block == Blocks.CRIMSON_STEM || block == Blocks.WARPED_STEM
                || block == Blocks.STRIPPED_CRIMSON_STEM || block == Blocks.STRIPPED_WARPED_STEM
                || block == Blocks.CRIMSON_HYPHAE || block == Blocks.WARPED_HYPHAE
                || block == Blocks.STRIPPED_CRIMSON_HYPHAE || block == Blocks.STRIPPED_WARPED_HYPHAE;
    }

    private static boolean naturalLeaves(BlockState state) {
        if (state == null || !(state.getBlock() instanceof LeavesBlock)) {
            return false;
        }
        return state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT);
    }
}
