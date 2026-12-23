package baritone.behavior.look;

import java.util.Random;

// A visual turn. The player's yaw, pitch and movement always use the original aim.
// A large turn gets one slightly short or long first stroke, then a small correction.
// Integrating the damped motion exactly keeps the same turn at different frame rates.
public final class SmoothLook {
    private static final double LARGE_TURN = 14;
    private final Random random;
    private final Axis yaw = new Axis();
    private final Axis pitch = new Axis();
    private boolean active;
    private long last;
    private long correctAt;
    private double rate;

    public SmoothLook(Random random) {
        this.random = random;
    }

    public void reset() {
        active = false;
    }

    public void aim(float fromYaw, float fromPitch, float toYaw, float toPitch, int ticks, float correction, long now) {
        if (!Float.isFinite(fromYaw) || !Float.isFinite(fromPitch) || !Float.isFinite(toYaw) || !Float.isFinite(toPitch)) {
            reset();
            return;
        }
        if (active && matches(fromYaw, fromPitch)) {
            advance(now);
        } else {
            active = false;
        }
        if (!active) {
            yaw.start(fromYaw);
            pitch.start(fromPitch);
            last = now;
            correctAt = 0;
        }
        double stepYaw = wrap(toYaw - yaw.goal);
        double stepPitch = toPitch - pitch.goal;
        double step = Math.hypot(stepYaw, stepPitch);
        if (step < 0.0001) {
            return; // the same request every tick must not restart a stroke
        }

        // Keep a continuous heading through north. For a new destination take the
        // short way from the current view, even if the last turn hadn't finished.
        yaw.goal = step >= LARGE_TURN ? yaw.value + wrap(toYaw - yaw.value) : yaw.goal + stepYaw;
        pitch.goal = Math.clamp(toPitch, -90, 90);
        if (!active || step >= LARGE_TURN) {
            double dy = yaw.goal - yaw.value;
            double dp = pitch.goal - pitch.value;
            double distance = Math.hypot(dy, dp);
            double duration = Math.clamp(ticks, 1, 12) * 0.05 * (0.40 + 0.60 * Math.sqrt(Math.min(2, distance / 90)));
            double miss = 0;
            if (distance > LARGE_TURN && step >= LARGE_TURN) {
                duration *= 0.92 + random.nextDouble() * 0.16;
                // One draw per turn, never per frame. Some turns land almost exactly.
                double strength = Float.isFinite(correction) ? Math.clamp(correction, 0, 2) : 1;
                miss = (2 * random.nextDouble() - 1) * Math.min(6, (distance - LARGE_TURN) * 0.085) * strength;
            }
            // Carry momentum across small changes, shed it on a reversal.
            yaw.retarget(dy, miss / Math.max(1, distance));
            pitch.retarget(dp, miss / Math.max(1, distance));
            rate = 6.6 / Math.max(0.055, duration);
            correctAt = now + (long) (duration * 1e9);
        }
        active = true;
    }

    // A mouse turn or any other change outside LookBehavior hands control back immediately.
    public boolean frame(float playerYaw, float playerPitch, long now) {
        if (active) {
            if (!matches(playerYaw, playerPitch)) {
                reset();
            } else {
                advance(now);
            }
        }
        return active;
    }

    private boolean matches(float playerYaw, float playerPitch) {
        return Math.abs(wrap(playerYaw - yaw.goal)) < 0.001 && Math.abs(playerPitch - pitch.goal) < 0.001;
    }

    private void advance(long now) {
        if (now <= last) {
            return;
        }
        if (correctAt != 0 && now >= correctAt) {
            move(correctAt);
            correctAt = 0;
            yaw.bias = pitch.bias = 0;
            rate = Math.max(rate, 40);
        }
        move(now);
        if (yaw.settled() && pitch.settled()) {
            active = false;
        }
    }

    private void move(long now) {
        double dt = (now - last) * 1e-9;
        double decay = Math.exp(-rate * dt);
        yaw.move(rate, dt, decay);
        pitch.move(rate, dt, decay);
        last = now;
    }

    private static double wrap(double angle) {
        return Math.IEEEremainder(angle, 360);
    }

    public float yaw() {
        return (float) yaw.value;
    }

    public float pitch() {
        return (float) Math.clamp(pitch.value, -90, 90);
    }

    private static final class Axis {
        private double value, goal, velocity, bias;

        void start(double angle) {
            value = goal = angle;
            velocity = bias = 0;
        }

        void retarget(double delta, double fraction) {
            bias = delta * fraction;
            if (delta * velocity <= 0) {
                velocity = 0;
            }
        }

        void move(double rate, double dt, double decay) {
            double target = goal + bias;
            double error = value - target;
            double slope = velocity + rate * error;
            value = target + (error + slope * dt) * decay;
            velocity = (velocity - rate * slope * dt) * decay;
        }

        boolean settled() {
            return bias == 0 && Math.abs(value - goal) < 0.01 && Math.abs(velocity) < 0.2;
        }
    }
}
