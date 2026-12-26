package baritone.pathing.movement.movements;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

// where a coast comes down on a block that isn't there yet
public class ClutchWallTest {

    private static final double GRAVITY = .08;

    // nothing in the way, the feet at every tick start
    private static List<Vec3> coast(Vec3 feet, Vec3 v, int ticks) {
        List<Vec3> path = new ArrayList<>(List.of(feet));
        for (int i = 0; i < ticks; ++i) {
            path.add(feet = feet.add(v));
            v = new Vec3(v.x * .91, (v.y - GRAVITY) * .98, v.z * .91);
        }
        return path;
    }

    private static ClutchWall.Touch touch(List<Vec3> path, Vec3 v, double fall, int click, int top) {
        return ClutchWall.touch(path, ClutchWall.speeds(path, v, GRAVITY), fall, click, top);
    }

    @Test
    public void straightDownLandsOnTheFirstRow() {
        Vec3 v = new Vec3(0, LadderClutch.WALK_OFF_VY, 0);
        var path = coast(new Vec3(312.5, 297, 306.5), v, 12);
        var touch = touch(path, v, 0, 1, 296);
        assertEquals(1, touch.fall(), 1e-9);
        assertEquals(.8, touch.footing(new BlockPos(312, 295, 306)), 1e-9);
        assertTrue(touch.footing(new BlockPos(312, 295, 307)) < .31);
        assertTrue(touch.footing(new BlockPos(312, 295, 308)) < 0);
    }

    @Test
    public void runningOffTheEdgeDriftsOverTheFarCell() {
        Vec3 v = new Vec3(0, -.155232, .1532);
        var path = coast(new Vec3(312.5, 296.9216, 307.45), v, 12);
        BlockPos cell = new BlockPos(312, 295, 308);
        var touch = touch(path, v, .0784, 1, 296);
        assertEquals(1, touch.fall(), 1e-9);
        assertTrue(touch.after().z > touch.before().z);
        // still leaving the near side, so it's the spot before the stride that has less of us on it
        assertEquals(touch.footing(cell), touch.before().z + .3 - 308, 1e-9);
        assertTrue(touch.footing(cell) > ClutchWall.FOOTING);
        assertTrue(touch(path, v, .0784, 1, 295).footing(cell.below()) > touch.footing(cell));
    }

    @Test
    public void stridingOffTheFarSideIsNotFooting() {
        // over the block when we come down, past it by the end of the same tick
        var touch = new ClutchWall.Touch(1, new Vec3(.5, 1, 1.1), new Vec3(.5, 1, 1.5));
        assertTrue(touch.footing(BlockPos.ZERO) < 0);
        assertTrue(touch.footing(BlockPos.ZERO.south()) > ClutchWall.FOOTING);
    }

    @Test
    public void fallAlreadyTakenCounts() {
        Vec3 v = new Vec3(0, -.4, 0);
        var path = coast(new Vec3(.5, 10, .5), v, 12);
        assertNotNull(touch(path, v, 1.8, 1, 8));
        assertNull(touch(path, v, 1.95, 1, 8));
    }

    @Test
    public void theBlockHasToBeThereBeforeWeAre() {
        Vec3 v = new Vec3(0, -.6, 0);
        var path = coast(new Vec3(.5, 10, .5), v, 12);
        // 10, 9.4, 8.73
        assertNotNull(touch(path, v, 0, 1, 9));
        assertNull(touch(path, v, 0, 2, 9));
        assertNotNull(touch(path, v, 0, 2, 8));
    }

    @Test
    public void hittingAWallStopsTheStride() {
        Vec3 v = new Vec3(0, -.2, .3);
        // the wall lets us have .1 of it
        var path = List.of(new Vec3(.5, 10, .6), new Vec3(.5, 9.8, .7), new Vec3(.5, 9.5256, .7));
        var speeds = ClutchWall.speeds(path, v, GRAVITY);
        assertEquals(0, speeds.get(1).z, 0);
        assertEquals(-.2744, speeds.get(1).y, 1e-9);
    }
}
