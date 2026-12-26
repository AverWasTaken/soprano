package baritone.pathing.movement.movements;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.junit.Test;

public class AscendBackUpTest {

    @Test
    public void backingUpEndsInTheMiddle() {
        // from every side of the block, holding S has to go to its centre and not over some edge
        for (double[] at : new double[][]{{11.95, 5.5}, {10.8, 5.5}, {11.5, 6.1}, {11.9, 5.1}, {11.2, 5.95}}) {
            double yaw = Math.toRadians(AscendBackUp.yaw(at[0], at[1], 11, 5));
            double far = Math.hypot(11.5 - at[0], 5.5 - at[1]);
            // W is (-sin, cos), so S is the other way
            assertEquals(11.5, at[0] + Math.sin(yaw) * far, 1e-5);
            assertEquals(5.5, at[1] - Math.cos(yaw) * far, 1e-5);
        }
    }

    @Test
    public void boxInCellIsARealOverlap() {
        BlockPos cell = new BlockPos(12, 60, 5);
        assertTrue(AscendBackUp.boxInCell(new AABB(11.5, 60, 5.2, 12.1, 61.8, 5.8), cell));
        assertFalse(AscendBackUp.boxInCell(new AABB(10.41, 60, 5.2, 11.01, 61.8, 5.8), cell));
        // flush against the face is not in it
        assertFalse(AscendBackUp.boxInCell(new AABB(11.4, 60, 5.2, 12.0, 61.8, 5.8), cell));
    }
}
