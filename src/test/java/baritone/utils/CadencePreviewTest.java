package baritone.utils;

import org.joml.Vector2f;
import org.joml.Vector3f;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class CadencePreviewTest {
    private static final float PIXEL = 1f / 720;

    @Test
    public void straightAheadAtFootLevelPointsUpTheScreen() {
        Vector2f direction = PathRibbon.tipDirection(new Vector3f(0, -1.5f, -4), new Vector3f(0, -1.5f, -6), PIXEL);
        assertNotNull(direction);
        assertEquals(0, direction.x, 1e-6f);
        assertEquals(1, direction.y, 1e-6f);
    }

    @Test
    public void aTurnAtTheEndOfAJumpFollowsTheProjectedSlope() {
        Vector2f direction = PathRibbon.tipDirection(new Vector3f(0, 0, -5), new Vector3f(1, -1, -6), PIXEL);
        assertNotNull(direction);
        assertEquals(Math.sqrt(0.5), direction.x, 1e-6);
        assertEquals(-Math.sqrt(0.5), direction.y, 1e-6);
    }

    @Test
    public void ignoreTinyFinalStepsAndPointsBehindTheCamera() {
        Vector3f tip = new Vector3f(0, -1.5f, -6);
        assertNull(PathRibbon.tipDirection(tip, tip, PIXEL));
        assertNull(PathRibbon.tipDirection(new Vector3f(0.02f, -1.5f, -6), tip, PIXEL));
        assertNull(PathRibbon.tipDirection(new Vector3f(0, 0, 1), tip, PIXEL));
        assertNull(PathRibbon.tipDirection(tip, new Vector3f(0, 0, 1), PIXEL));
    }
}
