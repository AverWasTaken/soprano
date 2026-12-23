package baritone.utils;

import baritone.api.pathing.movement.IMovement;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.IPlayerContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.movements.MovementClimb;
import baritone.pathing.movement.movements.MovementMomentum;
import baritone.pathing.movement.movements.MovementNeo;
import baritone.pathing.movement.movements.MovementParkour;
import baritone.pathing.path.PathExecutor;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.BlockPos;

import java.awt.Color;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

// Movement i connects positions i and i + 1. A candidate support is only dotted when it is actually missing.
record PathCues(List<IMovement> movements, Set<BlockPos> places) {
    static final PathCues NONE = new PathCues(List.of(), Set.of());
    static final Color AMBER = new Color(255, 180, 67);
    static final int DOTS_PER_BLOCK = 3;
    private static final Map<PathExecutor, Set<BlockPos>> UPCOMING = new WeakHashMap<>();

    // The planned next segment hasn't ticked yet, so its executor's toPlace set is empty. Take one read-only
    // snapshot using the same test as Movement.toPlace, without writing the movement caches from the renderer.
    static Set<BlockPos> upcoming(PathExecutor executor, List<IMovement> movements, IPlayerContext ctx) {
        return UPCOMING.computeIfAbsent(executor, ignored -> {
            BlockStateInterface bsi = new BlockStateInterface(ctx);
            Set<BlockPos> missing = new HashSet<>();
            for (IMovement movement : movements) {
                if (movement instanceof Movement m) {
                    BetterBlockPos p = m.getPositionToPlace();
                    if (p != null && !MovementHelper.canWalkOn(bsi, p.x, p.y, p.z)) {
                        missing.add(p);
                    }
                }
            }
            return missing;
        });
    }

    boolean placing(int i) {
        if (places.isEmpty() || i >= movements.size() || !(movements.get(i) instanceof Movement m)) {
            return false;
        }
        BlockPos support = m.getPositionToPlace();
        return support != null && places.contains(support);
    }

    boolean drop(int i) {
        if (i >= movements.size()) {
            return false;
        }
        IMovement m = movements.get(i);
        // Past the normal damage-free descent, a safe landing depends on terrain, equipment or a clutch.
        return m.getSrc().y - m.getDest().y > 3;
    }

    void landings(PoseStack stack, int from, Color color, float opacity) {
        boolean fade = IRenderer.settings.fadePath.value;
        int end = fade ? Math.min(movements.size(), from + 20) : movements.size();
        BufferBuilder lines = null;
        for (int i = from; i < end; i++) {
            IMovement m = movements.get(i);
            if (!(m instanceof MovementParkour || m instanceof MovementNeo || m instanceof MovementMomentum || m instanceof MovementClimb)) {
                continue;
            }
            if (lines == null) {
                lines = IRenderer.startLines(color);
            }
            float alpha = fade ? Math.min(1, (from + 20 - i) / 10f) : 1;
            IRenderer.glColor(color, 0.62f * alpha * opacity);
            BetterBlockPos p = m.getDest();
            double x = p.x + 0.5 - PathRenderer.posX();
            double y = p.y + 0.045 - PathRenderer.posY();
            double z = p.z + 0.5 - PathRenderer.posZ();
            float width = Math.max(1, IRenderer.settings.pathRenderLineWidthPixels.value * 0.48f);
            double prevX = x + 0.28, prevZ = z;
            for (int j = 1; j <= 16; j++) {
                double a = j * Math.PI / 8;
                double nextX = x + 0.28 * Math.cos(a), nextZ = z + 0.28 * Math.sin(a);
                IRenderer.emitLine(lines, stack, prevX, y, prevZ, nextX, y, nextZ, width);
                prevX = nextX;
                prevZ = nextZ;
            }
        }
        if (lines != null) {
            IRenderer.endLines(lines, IRenderer.settings.renderPathIgnoreDepth.value);
        }
    }
}
