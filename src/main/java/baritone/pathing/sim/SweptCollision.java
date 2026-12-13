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

package baritone.pathing.sim;

import java.util.Arrays;

/** Shared swept block collision and step-up solver. One scratch instance per moving body. */
public final class SweptCollision {
    private final CollisionProvider world;
    // Direction.axisStepOrder, as indexes into x y z
    private static final int[] Y_X_Z = {1, 0, 2}, Y_Z_X = {1, 2, 0};

    // scratch, so a hundred ticks of sim is not a hundred thousand allocations
    private final BoxList boxes = new BoxList(), stepBoxes = new BoxList(), cell = new BoxList();
    private final double[] box = new double[6], groundedBox = new double[6], swept = new double[6], query = new double[6];
    private final double[] step = new double[3], stepped = new double[3], want = new double[3], out = new double[3];
    private float[] candidates = new float[8];

    public SweptCollision(CollisionProvider world) {
        this.world = world;
    }

    /** Results are [dx, dy, dz] and are overwritten by the next call. */
    public double[] move(double x, double y, double z, float halfWidth, float height,
                         float stepHeight, boolean onGround, double dx, double dy, double dz) {
        collide(x, y, z, halfWidth, height, stepHeight, onGround, dx, dy, dz);
        return out;
    }

    public boolean intersects(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        query[0] = minX;
        query[1] = minY;
        query[2] = minZ;
        query[3] = maxX;
        query[4] = maxY;
        query[5] = maxZ;
        gather(query, boxes);
        return boxes.size() != 0;
    }

    // Entity.collide: y first, then the longer of x and z, and a step up if the first try ran into something while on the ground
    private void collide(double x, double y, double z, float halfWidth, float height,
                         float stepHeight, boolean onGround, double dx, double dy, double dz) {
        out[0] = dx;
        out[1] = dy;
        out[2] = dz;
        if (dx * dx + dy * dy + dz * dz == 0.0) {
            return;
        }
        box[0] = x - halfWidth;
        box[1] = y;
        box[2] = z - halfWidth;
        box[3] = x + halfWidth;
        box[4] = y + height;
        box[5] = z + halfWidth;
        expand(box, dx, dy, dz, query);
        gather(query, boxes);
        collideWithShapes(dx, dy, dz, box, boxes, step);
        boolean xCollision = dx != step[0], yCollision = dy != step[1], zCollision = dz != step[2];
        boolean onGroundAfterCollision = yCollision && dy < 0.0;
        if (stepHeight > 0.0F && (onGroundAfterCollision || onGround) && (xCollision || zCollision)) {
            System.arraycopy(box, 0, groundedBox, 0, 6);
            if (onGroundAfterCollision) {
                groundedBox[1] += step[1];
                groundedBox[4] += step[1];
            }
            expand(groundedBox, dx, stepHeight, dz, query);
            if (!onGroundAfterCollision) {
                query[1] += -1.0E-5F;
            }
            gather(query, stepBoxes);
            int n = candidateHeights(groundedBox[1], stepBoxes, stepHeight, (float) step[1]);
            double distanceToGround = box[1] - groundedBox[1];
            for (int i = 0; i < n; i++) {
                collideWithShapes(dx, candidates[i], dz, groundedBox, stepBoxes, stepped);
                if (stepped[0] * stepped[0] + stepped[2] * stepped[2] > step[0] * step[0] + step[2] * step[2]) {
                    out[0] = stepped[0];
                    out[1] = stepped[1] - distanceToGround;
                    out[2] = stepped[2];
                    return;
                }
            }
        }
        out[0] = step[0];
        out[1] = step[1];
        out[2] = step[2];
    }

    // Entity.collectCandidateStepUpHeights: every y coordinate of every box that is within step height above our feet, sorted
    private int candidateHeights(double minY, BoxList colliders, float maxStepHeight, float stepHeightToSkip) {
        int n = 0;
        for (int i = 0; i < colliders.size(); i++) {
            for (int k = 1; k < 6; k += 3) { // the min y then the max y, which is the order VoxelShape.getCoords gives them
                float relative = (float) (colliders.get(i, k) - minY);
                if (!(relative < 0.0F) && relative != stepHeightToSkip) {
                    if (relative > maxStepHeight) {
                        break;
                    }
                    boolean known = false;
                    for (int j = 0; j < n && !known; j++) {
                        known = candidates[j] == relative;
                    }
                    if (!known) {
                        if (n == candidates.length) {
                            candidates = Arrays.copyOf(candidates, n * 2);
                        }
                        candidates[n++] = relative;
                    }
                }
            }
        }
        Arrays.sort(candidates, 0, n);
        return n;
    }

    // Entity.collideWithShapes: y first, then the longer of x and z, each one swept from where the last one left the box
    private void collideWithShapes(double mx, double my, double mz, double[] from, BoxList shapes, double[] result) {
        if (shapes.size() == 0) {
            result[0] = mx;
            result[1] = my;
            result[2] = mz;
            return;
        }
        result[0] = 0.0;
        result[1] = 0.0;
        result[2] = 0.0;
        want[0] = mx;
        want[1] = my;
        want[2] = mz;
        int[] order = Math.abs(mx) < Math.abs(mz) ? Y_Z_X : Y_X_Z;
        for (int axis : order) {
            if (want[axis] != 0.0) {
                for (int i = 0; i < 3; i++) {
                    swept[i] = from[i] + result[i];
                    swept[i + 3] = from[i + 3] + result[i];
                }
                result[axis] = clip(axis, swept, shapes, want[axis]);
            }
        }
    }

    // Shapes.collide / VoxelShape.collideX for a one box shape. the 1e-7s are vanilla's, a sweep stops at the first face it meets
    private static double clip(int a, double[] mv, BoxList shapes, double distance) {
        int b = (a + 1) % 3, c = (a + 2) % 3;
        double[] d = shapes.data;
        for (int i = 0; i < shapes.size(); i++) {
            if (Math.abs(distance) < 1.0E-7) {
                return 0.0;
            }
            int o = i * 6;
            if (!(mv[b] + 1.0E-7 < d[o + 3 + b] && mv[b + 3] - 1.0E-7 >= d[o + b])
                    || !(mv[c] + 1.0E-7 < d[o + 3 + c] && mv[c + 3] - 1.0E-7 >= d[o + c])) {
                continue;
            }
            if (distance > 0.0) {
                if (mv[a + 3] - 1.0E-7 < d[o + a]) {
                    distance = Math.min(distance, d[o + a] - mv[a + 3]);
                }
            } else if (mv[a] + 1.0E-7 >= d[o + 3 + a]) {
                distance = Math.max(distance, d[o + 3 + a] - mv[a]);
            }
        }
        return distance;
    }

    // AABB.expandTowards
    private static void expand(double[] src, double dx, double dy, double dz, double[] dst) {
        System.arraycopy(src, 0, dst, 0, 6);
        if (dx < 0.0) {
            dst[0] += dx;
        } else {
            dst[3] += dx;
        }
        if (dy < 0.0) {
            dst[1] += dy;
        } else {
            dst[4] += dy;
        }
        if (dz < 0.0) {
            dst[2] += dz;
        } else {
            dst[5] += dz;
        }
    }

    // Level.getBlockCollisions: every cell the box touches plus a ring of one (fences stand 1.5 tall), and only the boxes that
    // really overlap it
    private void gather(double[] q, BoxList into) {
        into.clear();
        int x0 = (int) Math.floor(q[0] - 1.0E-7) - 1, x1 = (int) Math.floor(q[3] + 1.0E-7) + 1;
        int y0 = (int) Math.floor(q[1] - 1.0E-7) - 1, y1 = (int) Math.floor(q[4] + 1.0E-7) + 1;
        int z0 = (int) Math.floor(q[2] - 1.0E-7) - 1, z1 = (int) Math.floor(q[5] + 1.0E-7) + 1;
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    cell.clear();
                    world.boxes(bx, by, bz, cell);
                    for (int i = 0; i < cell.size(); i++) {
                        if (cell.get(i, 0) < q[3] && cell.get(i, 3) > q[0] && cell.get(i, 1) < q[4] && cell.get(i, 4) > q[1]
                                && cell.get(i, 2) < q[5] && cell.get(i, 5) > q[2]) {
                            into.add(cell.get(i, 0), cell.get(i, 1), cell.get(i, 2), cell.get(i, 3), cell.get(i, 4), cell.get(i, 5));
                        }
                    }
                }
            }
        }
    }
}
