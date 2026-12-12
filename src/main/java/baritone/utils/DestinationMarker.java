package baritone.utils;

import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalXZ;
import baritone.api.pathing.goals.GoalYLevel;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.IPlayerContext;
import baritone.api.utils.interfaces.IGoalRenderPos;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

// A small camera-facing pin. The world pass has no GUI font batch, so draw just the digits and m as
// runs of pixels in a single quad batch. The label and its pointer share the goal's terrain depth setting.
final class DestinationMarker implements IRenderer {
    private static final PoseStack.Pose VIEW = new PoseStack().last();
    private static final int[][] GLYPHS = {
            {14, 17, 17, 17, 17, 17, 14}, {4, 12, 4, 4, 4, 4, 14}, {14, 17, 1, 2, 4, 8, 31},
            {30, 1, 1, 14, 1, 1, 30}, {2, 6, 10, 18, 31, 2, 2}, {31, 16, 16, 30, 1, 1, 30},
            {14, 16, 16, 30, 17, 17, 14}, {31, 1, 2, 4, 8, 8, 8}, {14, 17, 17, 14, 17, 17, 14},
            {14, 17, 17, 15, 1, 1, 14}, {0, 0, 26, 21, 21, 21, 21}
    };

    private DestinationMarker() {}

    static void draw(PoseStack stack, IPlayerContext ctx, Goal goal, @Nullable BetterBlockPos end) {
        Vec3 player = ctx.player().position();
        double x, y, z, distance;
        if (goal instanceof IGoalRenderPos fixed) {
            BlockPos p = fixed.getGoalPos();
            x = p.getX() + 0.5;
            y = p.getY();
            z = p.getZ() + 0.5;
            distance = player.distanceTo(new Vec3(x, y, z));
        } else if (goal instanceof GoalXZ column) {
            x = column.getX() + 0.5;
            z = column.getZ() + 0.5;
            y = end != null && column.isInGoal(end) ? end.y : player.y;
            distance = Math.hypot(player.x - x, player.z - z);
        } else if (goal instanceof GoalYLevel level) {
            boolean reached = end != null && level.isInGoal(end);
            x = reached ? end.x + 0.5 : player.x;
            z = reached ? end.z + 0.5 : player.z;
            y = level.level;
            distance = Math.abs(player.y - y);
        } else {
            return; // a composite or inverted goal doesn't name one destination
        }
        Matrix4f view = stack.last().pose();
        Vector3f at = view.transformPosition((float) (x - PathRenderer.posX()), (float) (y + 2.1 - PathRenderer.posY()),
                (float) (z - PathRenderer.posZ()), new Vector3f());
        if (at.z >= -0.2f || distance < 1) {
            return;
        }
        int height = ctx.minecraft().gameRenderer.mainRenderTarget().height;
        float pixel = -2 * at.z / (Math.abs(PathRenderer.projectionM11()) * Math.max(1, height));
        float unit = pixel * Math.clamp(Math.round(height / 540f), 2, 4);
        String digits = Long.toString(Math.round(distance));
        float half = (digits.length() * 6 + 7) / 2f;
        BufferBuilder quads = IRenderer.startQuads();
        try {
            rect(quads, at, unit, -half - 3, 4, half + 3, 15, 0xBC10151E);
            int accent = 0xEE000000 | (settings.colorGoalBox.value.getRGB() & 0xFFFFFF);
            for (int i = 0; i < 4; i++) {
                rect(quads, at, unit, -i - 0.5f, i, i + 0.5f, i + 1, accent);
            }
            for (int i = 0; i <= digits.length(); i++) {
                boolean suffix = i == digits.length();
                int[] glyph = GLYPHS[suffix ? 10 : digits.charAt(i) - '0'];
                float left = -half + i * 6 + (suffix ? 2 : 0);
                for (int row = 0; row < glyph.length; row++) {
                    for (int col = 0; col < 5; col++) {
                        if ((glyph[row] & (16 >> col)) == 0) {
                            continue;
                        }
                        int start = col;
                        while (col < 4 && (glyph[row] & (8 >> col)) != 0) {
                            col++;
                        }
                        rect(quads, at, unit, left + start, 12 - row, left + col + 1, 13 - row, 0xF5FFFFFF);
                    }
                }
            }
        } finally {
            IRenderer.endQuads(quads, settings.renderGoalIgnoreDepth.value);
        }
    }

    private static void rect(BufferBuilder quads, Vector3f at, float u, float l, float b, float r, float t, int color) {
        quads.addVertex(VIEW, at.x + l * u, at.y + b * u, at.z).setColor(color);
        quads.addVertex(VIEW, at.x + r * u, at.y + b * u, at.z).setColor(color);
        quads.addVertex(VIEW, at.x + r * u, at.y + t * u, at.z).setColor(color);
        quads.addVertex(VIEW, at.x + l * u, at.y + t * u, at.z).setColor(color);
    }
}
