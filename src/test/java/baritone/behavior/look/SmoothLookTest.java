package baritone.behavior.look;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.*;

public class SmoothLookTest {
    private static final long MS = 1_000_000;

    private static SmoothLook turn(double endpoint, float correction) {
        SmoothLook look = new SmoothLook(new Random() {
            private int calls;

            @Override
            public double nextDouble() {
                // A nominal turn duration followed by a known long or short stroke.
                assertTrue(++calls <= 2);
                return calls == 1 ? 0.5 : endpoint;
            }
        });
        look.aim(0, 0, 90, 0, 5, correction, 0);
        return look;
    }

    @Test
    public void oneCorrectionPerLargeTurnEvenWithRepeatedTargets() {
        SmoothLook over = turn(0.95, 1);
        SmoothLook under = turn(0.05, 1);
        for (SmoothLook look : new SmoothLook[]{over, under}) {
            for (int tick = 1; tick <= 5; tick++) {
                look.aim(90, 0, 90, 0, 5, 1, tick * 50 * MS);
            }
        }
        assertTrue(over.yaw() > 92 && over.yaw() < 96);
        assertTrue(under.yaw() < 86 && under.yaw() > 82);
        for (SmoothLook look : new SmoothLook[]{over, under}) {
            assertFalse(look.frame(90, 0, 700 * MS));
            assertEquals(90, look.yaw(), 0.01);
        }
    }

    @Test
    public void frameRateDoesNotMoveTheEndpointOrChangeTiming() {
        SmoothLook fast = turn(0.95, 1);
        SmoothLook slow = turn(0.95, 1);
        for (int ms = 5; ms <= 400; ms += 5) {
            fast.frame(90, 0, ms * MS);
            if (ms % 80 == 0) {
                slow.frame(90, 0, ms * MS);
                assertEquals(slow.yaw(), fast.yaw(), 0.0001);
            }
        }
    }

    @Test
    public void disabledCorrectionsNeverPassTheTargetAndManualInputReleasesIt() {
        SmoothLook look = turn(0.95, 0);
        for (int ms = 5; ms < 320; ms += 5) {
            look.frame(90, 0, ms * MS);
            assertTrue(look.yaw() <= 90);
        }
        assertFalse(look.frame(91, 0, 320 * MS));
        assertFalse(look.frame(90, 0, 330 * MS));
    }

    @Test
    public void crossesNorthOnTheShortArcAndRespectsPitchLimits() {
        SmoothLook look = new SmoothLook(new Random(0));
        look.aim(179, 0, -179, 89, 5, 2, 0);
        for (int ms = 10; ms <= 700; ms += 10) {
            look.frame(-179, 89, ms * MS);
            assertTrue(look.yaw() >= 179 && look.yaw() < 182);
            assertTrue(look.pitch() >= 0 && look.pitch() <= 90);
        }
        assertEquals(181, look.yaw(), 0.01);
    }
}
