package baritone.pathing.neural;

import baritone.api.utils.BetterBlockPos;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Capture only the collision geometry near a trial, after the measured ticks have ended. */
final class CourseScene {
    static void write(ClientLevel world, List<BetterBlockPos> route, List<BetterBlockPos> travelled, Path file) throws IOException {
        if (route.size() < 2) return;
        StringBuilder data = new StringBuilder();
        var seen = new HashSet<Long>();
        for (BetterBlockPos foot : route) {
            BlockPos below = foot.below();
            var support = world.getBlockState(below).getCollisionShape(world, below);
            double y = support.isEmpty() ? foot.y : below.getY() + support.max(Direction.Axis.Y);
            data.append("P ").append(foot.x + 0.5).append(' ').append(y).append(' ').append(foot.z + 0.5).append('\n');
        }
        // A planned line may be up to fifteen blocks from the actual feet.
        // Include geometry on both without fabricating extra planner nodes.
        var centers = new LinkedHashSet<>(route);
        centers.addAll(travelled);
        for (BetterBlockPos foot : centers) {
            for (BlockPos p : BlockPos.betweenClosed(foot.offset(-3,-2,-3), foot.offset(3,3,3))) {
                if (!seen.add(p.asLong()) || !world.hasChunkAt(p)) continue;
                var state = world.getBlockState(p);
                if (state.isAir()) continue;
                int x = p.getX(), h = p.getY(), z = p.getZ();
                String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().toUpperCase(Locale.ROOT);
                if (state.is(Blocks.WATER) || state.is(Blocks.LAVA)) {
                    double top = h + state.getFluidState().getHeight(world, p);
                    box(data, x, h, z, x+1, top, z+1, name);
                } else {
                    state.getCollisionShape(world, p).forAllBoxes((x0,y0,z0,x1,y1,z1) ->
                            box(data, x+x0, h+y0, z+z0, x+x1, h+y1, z+z1, name));
                }
            }
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, data);
    }

    private static void box(StringBuilder data, double x, double y, double z,
                            double x1, double y1, double z1, String name) {
        data.append("B ").append(x).append(' ').append(y).append(' ').append(z).append(' ')
                .append(x1).append(' ').append(y1).append(' ').append(z1).append(' ').append(name).append('\n');
    }
}
