package adris.altoclef.util.helpers;

import baritone.api.utils.Dimension;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OurBuildBlocksTest {
    @Test
    public void aRecordedStationIsRemembered() {
        OurBuildBlocks ours = new OurBuildBlocks();
        ours.record(Dimension.OVERWORLD, 10, 64, -3);
        assertTrue(ours.ours(Dimension.OVERWORLD, 10, 64, -3));
        assertFalse(ours.ours(Dimension.OVERWORLD, 10, 65, -3));
    }

    @Test
    public void dimensionsDoNotSharePositions() {
        OurBuildBlocks ours = new OurBuildBlocks();
        ours.record(Dimension.OVERWORLD, 5, 70, 5);
        assertFalse(ours.ours(Dimension.NETHER, 5, 70, 5));
        assertTrue(ours.ours(Dimension.OVERWORLD, 5, 70, 5));
    }

    @Test
    public void clearForgetsEveryDimension() {
        OurBuildBlocks ours = new OurBuildBlocks();
        ours.record(Dimension.OVERWORLD, 1, 2, 3);
        ours.record(Dimension.NETHER, 1, 2, 3);
        ours.clear();
        assertEquals(0, ours.size(Dimension.OVERWORLD));
        assertFalse(ours.ours(Dimension.OVERWORLD, 1, 2, 3));
        assertFalse(ours.ours(Dimension.NETHER, 1, 2, 3));
    }

    @Test
    public void theOldestGoesWhenTheCapBites() {
        OurBuildBlocks ours = new OurBuildBlocks();
        for (int i = 0; i < OurBuildBlocks.CAP_PER_DIMENSION + 2; i++) {
            ours.record(Dimension.OVERWORLD, i, 64, 0);
        }
        assertEquals(OurBuildBlocks.CAP_PER_DIMENSION, ours.size(Dimension.OVERWORLD));
        assertFalse(ours.ours(Dimension.OVERWORLD, 0, 64, 0));
        assertTrue(ours.ours(Dimension.OVERWORLD, OurBuildBlocks.CAP_PER_DIMENSION + 1, 64, 0));
    }
}
