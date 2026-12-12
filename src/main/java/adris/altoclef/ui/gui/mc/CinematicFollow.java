package adris.altoclef.ui.gui.mc;

// The orbit stays anchored to vanilla's interpolated eye position, including on mounts.
// Only the angles and the distance back from that point have any lag.
public final class CinematicFollow {
    private static final double MAX_TURN = 115; // degrees per second
    private static final long ORBIT_HOLD = 1_800_000_000L;

    private double yaw;
    private double pitch;
    private double distance = Double.POSITIVE_INFINITY;
    private double seconds;
    private long lastFrame;
    private long resumeAt;

    CinematicFollow(float yaw, float lookPitch, long now) {
        this.yaw = yaw;
        this.pitch = followPitch(lookPitch);
        lastFrame = resumeAt = now;
    }

    void update(double dx, double dz, float bodyYaw, float lookPitch, long now) {
        seconds = Math.clamp((now - lastFrame) * 1e-9, 0, 0.1);
        lastFrame = now;
        if (now < resumeAt) {
            return;
        }
        // Follow travel instead of each quick look at a block. At rest drift behind the body.
        boolean moving = dx * dx + dz * dz > 0.04 * 0.04;
        double target = moving ? Math.toDegrees(Math.atan2(-dx, dz)) : bodyYaw;
        double delta = Math.IEEEremainder(target - yaw, 360);
        double turn = delta * (1 - Math.exp(-seconds / (moving ? 0.34 : 0.72)));
        yaw += Math.clamp(turn, -MAX_TURN * seconds, MAX_TURN * seconds);
        pitch += (followPitch(lookPitch) - pitch) * (1 - Math.exp(-seconds / 0.45));
    }

    private static double followPitch(float lookPitch) {
        // Keep the horizon in view even while the bot looks straight down to place a block.
        return 14 + lookPitch * 0.2;
    }

    void turn(double dx, double dy, long now) {
        if (dx == 0 && dy == 0) {
            return;
        }
        // MouseHandler has already applied sensitivity and inversion. Entity.turn uses 0.15 degrees per unit.
        yaw += dx * 0.15;
        pitch = Math.clamp(pitch + dy * 0.15, -75, 75);
        resumeAt = now + ORBIT_HOLD;
    }

    float distance(float clear) {
        // An approaching wall wins immediately. Ease back out when it clears.
        if (clear <= distance) {
            distance = clear;
        } else {
            distance += (clear - distance) * (1 - Math.exp(-seconds / 0.28));
        }
        return (float) distance;
    }

    public float yaw() {
        return (float) yaw;
    }

    public float pitch() {
        return (float) pitch;
    }
}
