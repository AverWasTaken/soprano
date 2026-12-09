/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

import baritone.api.pathing.movement.IMovement;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.CurvedMovement;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jetbrains.annotations.Nullable;

import java.awt.*;
import java.util.Arrays;
import java.util.List;

// the same floating line the path has always been, redone as a strip of quads facing the camera
// gl lines have hard aliased edges, can't fade across their width, and leave little gaps at every joint once they get thick
// quads can do soft edges and rounded corners, and the joints are just shared vertices
// the width is in screen pixels like the lines were. a width in blocks looks like a cable up close
// except for the frickin thingy's height, which is real blocks, see section
final class PathRibbon implements IRenderer {

    private static final float ALPHA = 0.5F;
    // renderPathDepthAware: the part you can see is stronger, since the hidden part no longer competes with it, and the
    // part behind blocks is a thin faint dash
    private static final float FRONT_ALPHA = 0.72F;
    private static final float GHOST_ALPHA = 0.22F;
    private static final float GHOST_WIDTH = 0.72F;
    // the arrows. pixels, on top of the line's own half width, and a near white version of the path color
    private static final float CHEVRON_ALPHA = 0.88F;
    private static final float CHEVRON_WHITEN = 0.6F;
    private static final float CHEVRON_REACH = 3.0F;
    private static final float CHEVRON_POINT = 0.55F;
    private static final float CHEVRON_STROKE = 3.2F;
    // blocks from the camera. full strength up to the first, gone by the second, so far paths don't turn into hatching
    private static final float CHEVRON_FADE_NEAR = 32F;
    private static final float CHEVRON_FADE_FAR = 56F;
    private static final int CHEVRON_MAX = 2048;
    // pixels. the fade to nothing starts this far inside the nominal edge of the line and ends this far outside it
    private static final float FEATHER_IN = 0.5F;
    private static final float FEATHER_OUT = 1.0F;

    // the shimmer, all in blocks (and blocks per second). a bit of extra opacity drifting toward the goal, enough to tell which way the path goes
    // anything stronger than this is really distracting when you're trying to look at something else
    private static final double SHIMMER_SPACING = 14;
    private static final double SHIMMER_LENGTH = 8;
    private static final double SHIMMER_SPEED = 3.5;
    private static final float SHIMMER_STRENGTH = 0.4F;
    // how far behind the player the line takes to fade in
    private static final float TAIL_LENGTH = 2.5F;

    // how far from the middle of the lower block a step's riser goes. the face of the step is at 0.5,
    // and rounding the corner at the top swings the line 0.175 closer to it, so this is what keeps it out of the block
    private static final double RISER = 0.3;

    // the old renderer (renderPathAsLine off) drew every segment as a little rectangle standing up in the world, this tall
    // it's what gives the path a bit of body when you look at it from the side, and it's worth keeping
    private static final float THINGY_HEIGHT = 0.03F;

    // x y z relative to the camera, then the (fractional) index into the path, then arc length from the start of the path
    private static final int STRIDE = 5;
    private static final int X = 0, Y = 1, Z = 2, INDEX = 3, ARC = 4;

    // rendering is single threaded and happens every frame, so no point feeding the garbage collector
    private static float[] points = new float[STRIDE * 1024];
    private static float[] scratch = new float[STRIDE * 1024];
    private static int count;

    // the previous cross section, waiting to be stitched to the next one
    private static final float[] lastCenter = new float[3];
    private static final float[] lastSide = new float[3];
    private static float lastAlpha;
    private static float lastPlateau;
    private static float lastArc;
    // the dash pieces of one stretch of ghost, start end pairs
    private static final double[] dashScratch = new double[16];
    // unit length, unlike lastSide
    private static final float[] unitSide = new float[3];

    private PathRibbon() {}

    // has to measure the same thing that load draws, or the shimmer hops every time the player walks past a step
    // movements is the same list that draw gets, null for a path that has none (yet)
    static double length(List<BetterBlockPos> positions, @Nullable List<IMovement> movements, int from, int to, boolean walked) {
        double length = 0;
        for (int i = Math.max(from, 0) + 1; i <= to && i < positions.size(); i++) {
            BetterBlockPos a = positions.get(i - 1);
            BetterBlockPos b = positions.get(i);
            Vec3[] curve = CurvedMovement.of(movements, i - 1);
            if (curve != null) {
                length += CurvedMovement.length(curve);
                continue;
            }
            length += walked && isStep(a, b) ? Math.abs(b.y - a.y) + horizontal(a, b) : Math.sqrt(b.distanceSq(a));
        }
        return length;
    }

    // up or down to a neighbouring column: ascend, descend, fall, and the diagonal flavors of those
    // parkour is further than that and crosses open air anyway, pillar and downward don't go sideways at all
    private static boolean isStep(BetterBlockPos a, BetterBlockPos b) {
        int flat = (b.x - a.x) * (b.x - a.x) + (b.z - a.z) * (b.z - a.z);
        return a.y != b.y && flat > 0 && flat <= 2;
    }

    private static double horizontal(BetterBlockPos a, BetterBlockPos b) {
        return Math.sqrt((b.x - a.x) * (b.x - a.x) + (b.z - a.z) * (b.z - a.z));
    }

    // arcOffset is how much path came before positions[0], so that the shimmer carries on smoothly from current into next
    // opacity and width are multipliers on the alpha and on pathRenderLineWidthPixels, for paths that matter less
    // walked means it's a path made of movements, which get their steps drawn properly, see load
    // movements (movement i is positions i to i + 1, or null) is for the ones that aren't straight, see CurvedMovement
    // fadeTail is for when startIndex is the player. when it's a fork off some other line, fading in would leave a gap right where it's meant to be attached
    static void draw(PoseStack stack, List<BetterBlockPos> positions, @Nullable List<IMovement> movements, int startIndex, Color color, boolean fadeOut, float fadeStart0, float fadeEnd0, double offset, double arcOffset, float opacity, float width, boolean animated, boolean walked, boolean fadeTail) {
        boolean ignoreDepth = settings.renderPathIgnoreDepth.value;
        if (!settings.renderPathDepthAware.value) {
            BufferBuilder buffer = IRenderer.startQuads();
            try {
                drawInto(buffer, stack, positions, movements, startIndex, color, fadeOut, fadeStart0, fadeEnd0, offset, arcOffset, opacity, width, animated, walked, fadeTail);
            } finally {
                IRenderer.endQuads(buffer, ignoreDepth);
            }
            return;
        }
        // depth aware: the visible part depth tested, then (if the path is meant to show through walls at all) the
        // hidden part as a dashed ghost in a second pass that only lands where the first one didn't. the points stay
        // loaded between the two, so the ghost is the same line, not a second trip through load
        float fadeStart = fadeStart0 + startIndex;
        float fadeEnd = fadeEnd0 + startIndex;
        float[] rgb = color.getColorComponents(null);
        boolean loaded = false;
        BufferBuilder front = IRenderer.startQuads();
        try {
            loaded = prepare(positions, movements, startIndex, fadeOut, fadeEnd, offset, arcOffset, walked);
            if (loaded) {
                emit(front, stack, rgb, startIndex, fadeOut, fadeStart, fadeEnd, fadeTail, opacity, width, FRONT_ALPHA, shimmerTime(animated), false);
                if (settings.renderPathChevrons.value) {
                    emitChevrons(front, stack, rgb, startIndex, fadeOut, fadeStart, fadeEnd, fadeTail, opacity, width, animated);
                }
            }
        } finally {
            IRenderer.endQuads(front, false);
        }
        if (!loaded || !ignoreDepth) {
            return;
        }
        BufferBuilder ghost = IRenderer.startQuads();
        try {
            emit(ghost, stack, rgb, startIndex, fadeOut, fadeStart, fadeEnd, fadeTail, opacity, width * GHOST_WIDTH, GHOST_ALPHA, Double.NaN, true);
        } finally {
            IRenderer.endQuadsGhost(ghost);
        }
    }

    // every draw is a render pass, and SearchGlow does dozens of these a frame. it opens one buffer
    // with startQuads and puts all of them in it. the same depth setting applies to all of them, endQuads with renderPathIgnoreDepth
    static void drawInto(BufferBuilder buffer, PoseStack stack, List<BetterBlockPos> positions, @Nullable List<IMovement> movements, int startIndex, Color color, boolean fadeOut, float fadeStart0, float fadeEnd0, double offset, double arcOffset, float opacity, float width, boolean animated, boolean walked, boolean fadeTail) {
        // floats, so that SearchGlow can slide the fade along smoothly. everybody else passes whole numbers
        float fadeStart = fadeStart0 + startIndex;
        float fadeEnd = fadeEnd0 + startIndex;
        if (!prepare(positions, movements, startIndex, fadeOut, fadeEnd, offset, arcOffset, walked)) {
            return;
        }
        float[] rgb = color.getColorComponents(null);
        emit(buffer, stack, rgb, startIndex, fadeOut, fadeStart, fadeEnd, fadeTail, opacity, width, ALPHA, shimmerTime(animated), false);
    }

    // loads and rounds the points. false when there's nothing to draw
    private static boolean prepare(List<BetterBlockPos> positions, @Nullable List<IMovement> movements, int startIndex, boolean fadeOut, float fadeEnd, double offset, double arcOffset, boolean walked) {
        int end = fadeOut ? Math.min(positions.size(), (int) Math.ceil(fadeEnd) + 2) : positions.size();
        if (end - startIndex < 2) {
            return false;
        }

        // measuring from the real start of the path and not from startIndex, otherwise the shimmer
        // would jump a block backwards whenever the executor moves on to the next movement
        load(positions, movements, startIndex, end, offset, arcOffset + length(positions, movements, 0, startIndex, walked), walked);
        roundCorners();
        roundCorners();
        return true;
    }

    private static double shimmerTime(boolean animated) {
        // wrapped to one cycle so that floats don't get crunchy after the game has been open for a week
        long cycleNanos = (long) (SHIMMER_SPACING / SHIMMER_SPEED * 1.0E9);
        return animated && settings.renderPathAnimated.value ? (double) (System.nanoTime() % cycleNanos) / cycleNanos : Double.NaN;
    }

    // how many blocks wide a pixel is, one block in front of the camera. m11 is 1 / tan(fov / 2), and it already knows about sprinting and speed potions
    // the frame buffer and not the window, the line shader counts pixels of the former and they're not the same thing on a scaled display
    private static float blocksPerPixel() {
        return 2 / (Math.abs(PathRenderer.projectionM11()) * Math.max(Minecraft.getInstance().gameRenderer.mainRenderTarget().height, 1));
    }

    // the loaded points as one strip. baseAlpha is how strong the line is before fades, dashed cuts it into the ghost's dashes
    private static void emit(BufferBuilder buffer, PoseStack stack, float[] rgb, int startIndex, boolean fadeOut, float fadeStart, float fadeEnd, boolean fadeTail, float opacity, float width, float baseAlpha, double time, boolean dashed) {
        float tailStart = points[ARC];

        float blocksPerPixel = blocksPerPixel();
        float pixels = Math.max(settings.pathRenderLineWidthPixels.value * width, 1) / 2;
        float height = settings.renderPathAsLine.value ? 0 : THINGY_HEIGHT * width;
        unitSide[0] = 1;
        unitSide[1] = 0;
        unitSide[2] = 0;

        PoseStack.Pose pose = stack.last();
        for (int i = 0; i < count; i++) {
            float alpha = 1;
            if (fadeOut) {
                alpha = 1 - (points[i * STRIDE + INDEX] - fadeStart) / (fadeEnd - fadeStart);
            }
            if (fadeTail && startIndex > 0) {
                // the bit we already walked
                alpha = Math.min(alpha, (points[i * STRIDE + ARC] - tailStart) / TAIL_LENGTH);
            }
            section(buffer, pose, i, rgb, blocksPerPixel, pixels, height, Math.max(0, Math.min(1, alpha)) * opacity, time, baseAlpha, dashed);
        }
    }

    // the same fade emit gives a point, for somewhere between two of them
    private static float fadeAt(float index, float arc, float tailStart, int startIndex, boolean fadeOut, float fadeStart, float fadeEnd, boolean fadeTail, float opacity) {
        float alpha = 1;
        if (fadeOut) {
            alpha = 1 - (index - fadeStart) / (fadeEnd - fadeStart);
        }
        if (fadeTail && startIndex > 0) {
            alpha = Math.min(alpha, (arc - tailStart) / TAIL_LENGTH);
        }
        return Math.max(0, Math.min(1, alpha)) * opacity;
    }

    // little > marks riding the line toward the goal, so which way the path goes reads at a glance. each one is two
    // parallelograms sharing the tip edge (no overlap, so no doubled alpha where the arms meet), flat to the screen and
    // pointing along the path's on screen direction. sized in pixels like the line, and faded out with distance
    private static void emitChevrons(BufferBuilder buffer, PoseStack stack, float[] rgb, int startIndex, boolean fadeOut, float fadeStart, float fadeEnd, boolean fadeTail, float opacity, float width, boolean animated) {
        if (count < 2) {
            return;
        }
        float tailStart = points[ARC];
        float firstArc = points[ARC];
        float lastArc = points[(count - 1) * STRIDE + ARC];
        double spacing = PathMarks.CHEVRON_SPACING;
        double phase = animated && settings.renderPathAnimated.value
                ? PathMarks.chevronPhase(System.nanoTime(), spacing, PathMarks.CHEVRON_SPEED) : 0;
        // keep clear of the very ends, a half arrow hanging off the tip looks like a mistake
        double from = firstArc + 0.6;
        double to = lastArc - 0.6;
        double first = PathMarks.firstChevron(from, spacing, phase);
        if (Double.isNaN(first) || first > to) {
            return;
        }
        float blocksPerPixel = blocksPerPixel();
        float pixels = Math.max(settings.pathRenderLineWidthPixels.value * width, 1) / 2;
        float height = settings.renderPathAsLine.value ? 0 : THINGY_HEIGHT * width;
        float reach = pixels + CHEVRON_REACH;
        float point = reach * CHEVRON_POINT;
        float stroke = Math.max(CHEVRON_STROKE, pixels * 1.2F + 0.8F);
        float cr = rgb[0] + (1 - rgb[0]) * CHEVRON_WHITEN;
        float cg = rgb[1] + (1 - rgb[1]) * CHEVRON_WHITEN;
        float cb = rgb[2] + (1 - rgb[2]) * CHEVRON_WHITEN;
        PoseStack.Pose pose = stack.last();
        Matrix4f view = pose.pose();
        int j = 0;
        int made = 0;
        for (double at = first; at <= to && made < CHEVRON_MAX; at += spacing, made++) {
            while (j < count - 2 && points[(j + 1) * STRIDE + ARC] < at) {
                j++;
            }
            int a = j * STRIDE;
            int b = (j + 1) * STRIDE;
            float span = points[b + ARC] - points[a + ARC];
            float t = span > 1.0E-6F ? (float) ((at - points[a + ARC]) / span) : 0;
            t = Math.max(0, Math.min(1, t));
            float px = points[a + X] + (points[b + X] - points[a + X]) * t;
            float py = points[a + Y] + (points[b + Y] - points[a + Y]) * t + height / 2;
            float pz = points[a + Z] + (points[b + Z] - points[a + Z]) * t;
            float index = points[a + INDEX] + (points[b + INDEX] - points[a + INDEX]) * t;
            float alpha = fadeAt(index, (float) at, tailStart, startIndex, fadeOut, fadeStart, fadeEnd, fadeTail, opacity);
            if (alpha <= 0.01F) {
                continue;
            }
            float depth = -(view.m02() * px + view.m12() * py + view.m22() * pz + view.m32());
            if (depth < 0.6F || depth >= CHEVRON_FADE_FAR) {
                continue;
            }
            alpha *= Math.min(1, (CHEVRON_FADE_FAR - depth) / (CHEVRON_FADE_FAR - CHEVRON_FADE_NEAR));
            // a wider window than one segment for the direction, so a chaikin corner doesn't make the arrow twitch
            int before = Math.max(j - 1, 0) * STRIDE;
            int after = Math.min(j + 2, count - 1) * STRIDE;
            float tx = points[after + X] - points[before + X];
            float ty = points[after + Y] - points[before + Y];
            float tz = points[after + Z] - points[before + Z];
            float vl = (float) Math.sqrt(px * px + py * py + pz * pz);
            if (vl < 1.0E-4F) {
                continue;
            }
            float vx = px / vl;
            float vy = py / vl;
            float vz = pz / vl;
            // flatten the direction onto the screen: take out the part pointing at the camera
            float along = tx * vx + ty * vy + tz * vz;
            tx -= along * vx;
            ty -= along * vy;
            tz -= along * vz;
            float tl = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (tl < 1.0E-4F) {
                // heading straight at or away from the camera, there's no direction to point on screen
                continue;
            }
            tx /= tl;
            ty /= tl;
            tz /= tl;
            float sx = ty * vz - tz * vy;
            float sy = tz * vx - tx * vz;
            float sz = tx * vy - ty * vx;
            float pixelSize = blocksPerPixel * Math.max(depth, 0.05F);
            float h = point * pixelSize;
            float w = reach * pixelSize;
            float k = stroke * pixelSize;
            float ox = px + tx * h, oy = py + ty * h, oz = pz + tz * h;
            float lx = px - tx * h + sx * w, ly = py - ty * h + sy * w, lz = pz - tz * h + sz * w;
            float rx = px - tx * h - sx * w, ry = py - ty * h - sy * w, rz = pz - tz * h - sz * w;
            float ca = CHEVRON_ALPHA * alpha;
            buffer.addVertex(pose, ox, oy, oz).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, lx, ly, lz).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, lx - tx * k, ly - ty * k, lz - tz * k).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, ox - tx * k, oy - ty * k, oz - tz * k).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, ox, oy, oz).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, ox - tx * k, oy - ty * k, oz - tz * k).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, rx - tx * k, ry - ty * k, rz - tz * k).setColor(cr, cg, cb, ca);
            buffer.addVertex(pose, rx, ry, rz).setColor(cr, cg, cb, ca);
        }
    }

    private static void load(List<BetterBlockPos> positions, @Nullable List<IMovement> movements, int start, int end, double offset, double arc, boolean walked) {
        double vpX = renderManager.renderPosX() - offset;
        double vpY = renderManager.renderPosY() - offset;
        double vpZ = renderManager.renderPosZ() - offset;
        count = 0;
        BetterBlockPos prev = null;
        for (int i = start; i < end; i++) {
            BetterBlockPos pos = positions.get(i);
            Vec3[] curve = prev == null ? null : CurvedMovement.of(movements, i - 1);
            if (prev == null) {
                add(pos.x - vpX, pos.y - vpY, pos.z - vpZ, i, arc);
            } else if (curve != null) {
                // the movement knows its own shape. points go in at fractional indexes between i - 1 and i so the fade
                // and the tail don't care, and with its real length so the shimmer doesn't hop. the first point is prev
                for (int k = 1; k < curve.length; k++) {
                    Vec3 a = curve[k - 1];
                    Vec3 b = curve[k];
                    arc = lineTo(b.x - vpX, b.y - vpY, b.z - vpZ, i - 1 + (double) k / (curve.length - 1), arc, b.distanceTo(a));
                }
            } else if (walked && isStep(prev, pos)) {
                // a straight line from the bottom of a step to the top goes clean through the corner of the block you're stepping onto
                // (0.2 of a block deep, it's very visible with renderPathIgnoreDepth off)
                // so it goes across, then up or down, then across. and the up and down always happens over the lower block, since that's the one with air above it
                double t = pos.y > prev.y ? RISER : 1 - RISER;
                double riserX = prev.x + (pos.x - prev.x) * t - vpX;
                double riserZ = prev.z + (pos.z - prev.z) * t - vpZ;
                double flat = horizontal(prev, pos);
                arc = lineTo(riserX, prev.y - vpY, riserZ, i - 0.67, arc, flat * t);
                arc = lineTo(riserX, pos.y - vpY, riserZ, i - 0.33, arc, Math.abs(pos.y - prev.y));
                arc = lineTo(pos.x - vpX, pos.y - vpY, pos.z - vpZ, i, arc, flat * (1 - t));
            } else {
                arc = lineTo(pos.x - vpX, pos.y - vpY, pos.z - vpZ, i, arc, Math.sqrt(pos.distanceSq(prev)));
            }
            prev = pos;
        }
    }

    // from wherever the last point was. returns the arc length at the far end
    private static double lineTo(double x, double y, double z, double index, double arc, double dist) {
        int last = (count - 1) * STRIDE;
        float fromX = points[last + X];
        float fromY = points[last + Y];
        float fromZ = points[last + Z];
        float fromIndex = points[last + INDEX];
        // long falls and parkour (and the entire elytra path) have big gaps. the shimmer can't show up between two vertices,
        // and a long riser would get a long lazy corner that leans into the cliff it's next to
        int pieces = (int) Math.min(Math.ceil(dist / 1.5), 64);
        for (int j = 1; j < pieces; j++) {
            double t = (double) j / pieces;
            add(fromX + (x - fromX) * t, fromY + (y - fromY) * t, fromZ + (z - fromZ) * t, fromIndex + (index - fromIndex) * t, arc + dist * t);
        }
        add(x, y, z, index, arc + dist);
        return arc + dist;
    }

    private static void add(double x, double y, double z, double index, double arc) {
        if ((count + 1) * STRIDE > points.length) {
            points = Arrays.copyOf(points, points.length * 2);
        }
        int base = count++ * STRIDE;
        points[base + X] = (float) x;
        points[base + Y] = (float) y;
        points[base + Z] = (float) z;
        points[base + INDEX] = (float) index;
        points[base + ARC] = (float) arc;
    }

    // chaikin: every segment keeps its middle half, and the gaps that leaves at the corners get bridged
    // on a straight run this only adds vertices that change nothing, which conveniently is what the shimmer needs anyway
    private static void roundCorners() {
        int needed = count * 2 * STRIDE;
        if (scratch.length < needed) {
            scratch = new float[Math.max(needed, scratch.length * 2)];
        }
        int out = 0;
        System.arraycopy(points, 0, scratch, 0, STRIDE);
        out++;
        for (int i = 0; i < count - 1; i++) {
            int a = i * STRIDE;
            int b = a + STRIDE;
            for (int k = 0; k < STRIDE; k++) {
                scratch[out * STRIDE + k] = points[a + k] * 0.75F + points[b + k] * 0.25F;
                scratch[(out + 1) * STRIDE + k] = points[a + k] * 0.25F + points[b + k] * 0.75F;
            }
            out += 2;
        }
        System.arraycopy(points, (count - 1) * STRIDE, scratch, out * STRIDE, STRIDE);
        out++;

        float[] swap = points;
        points = scratch;
        scratch = swap;
        count = out;
    }

    private static void section(BufferBuilder buffer, PoseStack.Pose pose, int i, float[] rgb, float blocksPerPixel, float pixels, float height, float fade, double time, float baseAlpha, boolean dashed) {
        int cur = i * STRIDE;
        int before = Math.max(i - 1, 0) * STRIDE;
        int after = Math.min(i + 1, count - 1) * STRIDE;
        float px = points[cur + X];
        float py = points[cur + Y] + height / 2;
        float pz = points[cur + Z];
        float tx = points[after + X] - points[before + X];
        float ty = points[after + Y] - points[before + Y];
        float tz = points[after + Z] - points[before + Z];

        // the camera is at the origin, so the position doubles as the view direction
        // sideways is whatever is perpendicular to both that and the way the path is heading
        float sx = ty * pz - tz * py;
        float sy = tz * px - tx * pz;
        float sz = tx * py - ty * px;
        float len = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (len > 1.0E-5F) {
            unitSide[0] = sx / len;
            unitSide[1] = sy / len;
            unitSide[2] = sz / len;
        }
        // otherwise we're staring straight down the barrel of the path. no such thing as sideways, so keep the old one

        // depth and not distance, that's what perspective divides by. with distance the line gets fatter toward the edges of the screen
        Matrix4f view = pose.pose();
        float depth = Math.max(-(view.m02() * px + view.m12() * py + view.m22() * pz + view.m32()), 0.05F);
        float pixelSize = blocksPerPixel * depth;
        // the thingy's rectangle stands in the vertical plane of the path, so on screen it's as wide as however much of "up" points sideways from here
        // side on that's the whole height on top of the line width, from straight above (or on a riser) it's nothing and we're back to the plain line
        float wide = pixels + height / 2 * Math.abs(unitSide[1]) / pixelSize;
        float plateau = Math.max(wide - FEATHER_IN, 0) / (wide + FEATHER_OUT);
        float halfWidth = (wide + FEATHER_OUT) * pixelSize;
        sx = unitSide[0] * halfWidth;
        sy = unitSide[1] * halfWidth;
        sz = unitSide[2] * halfWidth;

        float a = fade * baseAlpha * (1 + SHIMMER_STRENGTH * shimmer(points[cur + ARC], time));
        float arc = points[cur + ARC];

        if (i > 0 && !dashed) {
            strip(buffer, pose, px, py, pz, sx, sy, sz, rgb, -1, -1, 0, 0, -lastPlateau, -plateau, lastAlpha, a);
            strip(buffer, pose, px, py, pz, sx, sy, sz, rgb, -lastPlateau, -plateau, lastAlpha, a, lastPlateau, plateau, lastAlpha, a);
            strip(buffer, pose, px, py, pz, sx, sy, sz, rgb, lastPlateau, plateau, lastAlpha, a, 1, 1, 0, 0);
        } else if (i > 0) {
            // only the dashed bits of this stretch, each one cut exactly at its arc length so the ends are square
            float span = arc - lastArc;
            int pieces = PathMarks.dashes(lastArc, arc, PathMarks.DASH_ON, PathMarks.DASH_OFF, dashScratch);
            for (int d = 0; d < pieces && span > 1.0E-6F; d++) {
                float t0 = (float) ((dashScratch[d * 2] - lastArc) / span);
                float t1 = (float) ((dashScratch[d * 2 + 1] - lastArc) / span);
                dash(buffer, pose, px, py, pz, sx, sy, sz, rgb, plateau, a, t0, t1);
            }
        }

        lastCenter[0] = px;
        lastCenter[1] = py;
        lastCenter[2] = pz;
        lastSide[0] = sx;
        lastSide[1] = sy;
        lastSide[2] = sz;
        lastAlpha = a;
        lastPlateau = plateau;
        lastArc = arc;
    }

    // one dash: the previous cross section and this one, both slid to t0 and t1 of the way across, then the same three
    // strips the solid line uses. t is 0 at the previous section and 1 at this one
    private static void dash(BufferBuilder buffer, PoseStack.Pose pose, float px, float py, float pz, float sx, float sy, float sz, float[] rgb, float plateau, float a, float t0, float t1) {
        float ax = mix(lastCenter[0], px, t0), ay = mix(lastCenter[1], py, t0), az = mix(lastCenter[2], pz, t0);
        float asx = mix(lastSide[0], sx, t0), asy = mix(lastSide[1], sy, t0), asz = mix(lastSide[2], sz, t0);
        float bx = mix(lastCenter[0], px, t1), by = mix(lastCenter[1], py, t1), bz = mix(lastCenter[2], pz, t1);
        float bsx = mix(lastSide[0], sx, t1), bsy = mix(lastSide[1], sy, t1), bsz = mix(lastSide[2], sz, t1);
        float ap = mix(lastPlateau, plateau, t0), bp = mix(lastPlateau, plateau, t1);
        float aa = mix(lastAlpha, a, t0), ba = mix(lastAlpha, a, t1);
        quad(buffer, pose, rgb, ax, ay, az, asx, asy, asz, bx, by, bz, bsx, bsy, bsz, -1, -1, 0, 0, -ap, -bp, aa, ba);
        quad(buffer, pose, rgb, ax, ay, az, asx, asy, asz, bx, by, bz, bsx, bsy, bsz, -ap, -bp, aa, ba, ap, bp, aa, ba);
        quad(buffer, pose, rgb, ax, ay, az, asx, asy, asz, bx, by, bz, bsx, bsy, bsz, ap, bp, aa, ba, 1, 1, 0, 0);
    }

    private static float mix(float a, float b, float t) {
        return t <= 0 ? a : t >= 1 ? b : a + (b - a) * t;
    }

    // strip with both cross sections spelled out, for the dashes. a is the near end (m1 / a1 for it), b the far one
    private static void quad(BufferBuilder buffer, PoseStack.Pose pose, float[] rgb, float ax, float ay, float az, float asx, float asy, float asz, float bx, float by, float bz, float bsx, float bsy, float bsz, float am1, float bm1, float aa1, float ba1, float am2, float bm2, float aa2, float ba2) {
        buffer.addVertex(pose, ax + asx * am1, ay + asy * am1, az + asz * am1).setColor(rgb[0], rgb[1], rgb[2], aa1);
        buffer.addVertex(pose, ax + asx * am2, ay + asy * am2, az + asz * am2).setColor(rgb[0], rgb[1], rgb[2], aa2);
        buffer.addVertex(pose, bx + bsx * bm2, by + bsy * bm2, bz + bsz * bm2).setColor(rgb[0], rgb[1], rgb[2], ba2);
        buffer.addVertex(pose, bx + bsx * bm1, by + bsy * bm1, bz + bsz * bm1).setColor(rgb[0], rgb[1], rgb[2], ba1);
    }

    // one quad between the previous cross section and this one, spanning from m1 to m2 half widths off center
    // the l ones are the previous section's, since the thingy makes every section a different shape. same for alpha
    private static void strip(BufferBuilder buffer, PoseStack.Pose pose, float px, float py, float pz, float sx, float sy, float sz, float[] rgb, float lm1, float m1, float la1, float a1, float lm2, float m2, float la2, float a2) {
        buffer.addVertex(pose, lastCenter[0] + lastSide[0] * lm1, lastCenter[1] + lastSide[1] * lm1, lastCenter[2] + lastSide[2] * lm1).setColor(rgb[0], rgb[1], rgb[2], la1);
        buffer.addVertex(pose, lastCenter[0] + lastSide[0] * lm2, lastCenter[1] + lastSide[1] * lm2, lastCenter[2] + lastSide[2] * lm2).setColor(rgb[0], rgb[1], rgb[2], la2);
        buffer.addVertex(pose, px + sx * m2, py + sy * m2, pz + sz * m2).setColor(rgb[0], rgb[1], rgb[2], a2);
        buffer.addVertex(pose, px + sx * m1, py + sy * m1, pz + sz * m1).setColor(rgb[0], rgb[1], rgb[2], a1);
    }

    // 0 most of the time, a smooth bump up to 1 where a wave is passing over this bit of path
    private static float shimmer(float arc, double time) {
        if (Double.isNaN(time)) {
            return 0;
        }
        double phase = arc / SHIMMER_SPACING - time;
        phase -= Math.floor(phase);
        double fromCenter = Math.abs(phase - 0.5) * SHIMMER_SPACING / (SHIMMER_LENGTH / 2);
        if (fromCenter >= 1) {
            return 0;
        }
        double x = 1 - fromCenter;
        return (float) (x * x * (3 - 2 * x));
    }
}
