package adris.altoclef.ui.gui.mc;

// The boom points from the camera to the player. Once vanilla has moved along
// that collision-tested line, pan toward the path to leave room ahead of them.
public final class CinematicFollow {
    private static final double MAX_TURN = 115; // degrees per second
    private static final long ORBIT_HOLD = 1_800_000_000L;
    private static final double TRAILING_ANGLE = 28;

    private double yaw;
    private double pitch = 22;
    private double speed;
    private double lead;
    private double distance = Double.POSITIVE_INFINITY;
    private double seconds;
    private long lastFrame;
    private long resumeAt;

    CinematicFollow(float yaw, long now) {
        this.yaw = yaw;
        lastFrame = resumeAt = now;
    }

    void update(double dx, double dz, float bodyYaw, long now) {
        seconds = Math.clamp((now - lastFrame) * 1e-9, 0, 0.1);
        lastFrame = now;
        double travel = Math.hypot(dx, dz);
        double pace = Math.min(1, travel / 0.28);
        speed += (pace - speed) * (1 - Math.exp(-seconds / 0.45));
        boolean orbiting = now < resumeAt;
        lead += ((orbiting ? 0 : 1) - lead) * (1 - Math.exp(-seconds / (orbiting ? 0.14 : 0.4)));
        if (orbiting) {
            return;
        }
        // Follow travel on the rear quarter. Ignore head pitch entirely so a
        // run of block placements doesn't keep tipping the camera into the ground.
        boolean moving = travel > 0.04;
        double target = (moving ? Math.toDegrees(Math.atan2(-dx, dz)) : bodyYaw) - TRAILING_ANGLE;
        double delta = Math.IEEEremainder(target - yaw, 360);
        double turn = delta * (1 - Math.exp(-seconds / (moving ? 0.34 : 0.72)));
        yaw += Math.clamp(turn, -MAX_TURN * seconds, MAX_TURN * seconds);
        pitch += (23 - 5 * pace - pitch) * (1 - Math.exp(-seconds / 0.45));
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

    public float requestedDistance(float vanilla) {
        // Enter close, then pull back to 6.2 blocks at rest or 7.6 at speed
        // for a normal player. Respect the entity and mount distance scales.
        if (!Double.isFinite(distance)) {
            distance = vanilla * 0.8;
        }
        return (float) (vanilla * (1.55 + 0.35 * speed));
    }

    public float distance(float clear) {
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

    private double framing() {
        // Recenter in a tunnel. Only the direction changes after collision, never the position.
        return lead * Math.clamp((distance - 1.5) / 3.5, 0, 1);
    }

    public float viewYaw() {
        return (float) (yaw + (12 + 4 * speed) * framing());
    }

    public float viewPitch() {
        return (float) (pitch - (4 + 2 * speed) * framing());
    }
}
