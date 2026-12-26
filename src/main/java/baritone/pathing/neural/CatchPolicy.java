package baritone.pathing.neural;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Inputs are measured at the start of an airborne tick, +X away from the lip. */
public final class CatchPolicy {
    private static final double BRAKE = .02548;
    private static final double AIR = .91;
    private static final int DELAY = 4;
    private final float[][] first, second, output;

    public CatchPolicy(Path weights) throws IOException {
        this(Files.newInputStream(weights));
    }

    public static CatchPolicy bundled() throws IOException {
        InputStream weights = CatchPolicy.class.getResourceAsStream("/assets/soprano/cadence/Catch.bin");
        if (weights == null) throw new IOException("Missing clutch weights");
        return new CatchPolicy(weights);
    }

    private CatchPolicy(InputStream weights) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(weights))) {
            if (in.readInt() != 0x43415431) throw new IOException("Expected CAT1 clutch weights");
            first = readLayer(in, 14, 24);
            second = readLayer(in, 24, 16);
            output = readLayer(in, 16, 3);
            if (in.read() != -1) throw new IOException("Trailing clutch weights");
        }
    }

    /** 0 coast, 1 sprint back toward the lip, 2 sprint back and request one placement. */
    public int act(double x, double y, double vx, double vy, int built, int available,
                   int cooldown, boolean canPlace) {
        return act(x, y, vx, vy, built, available, cooldown, canPlace, DELAY);
    }

    /** clickDelay is the spacing between consecutive clicks, measured in game ticks. */
    public int act(double x, double y, double vx, double vy, int built, int available,
                   int cooldown, boolean canPlace, int clickDelay) {
        if (y < 0) return 0;
        double d = x - built;
        double freeX = d, freeV = vx, brakeX = d, brakeV = vx;
        int n = 0;
        // The collision tick tests vertical support before the last horizontal move.
        for (double height = y, speed = vy; height + speed > 0; n++) {
            if (n >= 18) return 0; // Outside the training horizon
            height += speed;
            speed = (speed - .08) * .98;
            freeX += freeV;
            freeV *= AIR;
            brakeX += brakeV - BRAKE;
            brakeV = (brakeV - BRAKE) * AIR;
        }
        double coast = clearance(freeX, freeV);
        double stop = clearance(brakeX, brakeV - BRAKE);
        float[] input = {
                clip(d), clip(y), clip(4 * vx), clip(3 * vy), clip(built), clip(available),
                clip(cooldown / (double) DELAY), canPlace ? 1 : 0, clip(n / 10.0),
                clip((n - DELAY) * 2 + 1), clip(30 * coast), clip(30 * stop),
                clip(30 * (stop - 1)), clip(30 * (stop - available))
        };
        float[] scores = apply(output, apply(second, apply(first, input, true), true), false);
        int action = scores[1] > scores[0] ? 1 : 0;
        if (scores[2] > scores[action]) {
            // Retain the requested braking, veto only the block expenditure.
            if (!canPlace || built >= 2 || available <= 0 || cooldown != 0) return 1;
            if (stop < 0 || stop >= Math.min(available, 2 - built)) return 1;
            // Aim now, place next tick. Recheck after any wait for a clear face. Even a
            // perfect second click cannot arrive before tick 1 + clickDelay.
            if (stop >= 1 && n <= clickDelay) return 1;
            return 2;
        }
        return action;
    }

    private static double clearance(double x, double speed) {
        return x + Math.max(speed, 0) * (1 + AIR / (1 - .546)) - .30;
    }

    private static float clip(double x) {
        return (float) Math.max(-2, Math.min(2, x));
    }

    private static float[][] readLayer(DataInputStream in, int inputs, int outputs) throws IOException {
        float[][] layer = new float[outputs][inputs + 1];
        for (float[] row : layer) {
            for (int i = 0; i < inputs; i++) row[i] = in.readFloat();
        }
        for (float[] row : layer) row[inputs] = in.readFloat();
        return layer;
    }

    private static float[] apply(float[][] layer, float[] input, boolean relu) {
        float[] result = new float[layer.length];
        for (int i = 0; i < layer.length; i++) {
            float[] row = layer[i];
            float sum = row[input.length];
            for (int j = 0; j < input.length; j++) sum += row[j] * input[j];
            result[i] = relu ? Math.max(0, sum) : sum;
        }
        return result;
    }
}
