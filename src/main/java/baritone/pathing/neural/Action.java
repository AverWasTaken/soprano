/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/** The order is part of the model contract. A network choice sets a full tick of movement keys and aim. */
public enum Action {
    COAST, WALK, SPRINT, BRAKE, HOP, LEAP, CREEP, LEFT, RIGHT, SURFACE, DIVE, CLIMB, LINE, BOUND, CENTER;

    static final Action[] ALL = values();

    /** Consume one prediction, preserving order for ties and later safety vetoes. */
    public static Action take(float[] scores) {
        int pick=-1;
        for (int i=0;i<scores.length;i++) {
            if (Float.isFinite(scores[i]) && (pick<0 || scores[i]>scores[pick])) pick=i;
        }
        if (pick<0) return null;
        scores[pick]=Float.NEGATIVE_INFINITY;
        return ALL[pick];
    }

    /** Diving needs a separately verified underwater path. On the way
     * out of a shallow channel only forward strokes can clear the bank. */
    public boolean usable(Body b,Keys k,boolean needsStroke) {
        return this!=DIVE && (this!=SURFACE || b.water) && (this!=CLIMB || b.climbing)
                && (!needsStroke || k.jump() && k.forward()>0);
    }

    private static float takeoffYaw(Frame f, Body b) {
        // For two consecutive steps around a corner, aim the initial
        // sprint impulse at the first landing. Spending it on the old
        // heading can strand us below the second step's outside wall.
        // Cancel up to three ticks of incoming drift as in Frame.observe.
        if (b.ground && f.count>=3 && f.riseIn<=2.1 && Math.abs(f.turn)>0.5 && f.y[1]==f.y[0]
                && f.y[2] > f.y[1]+b.step && f.y[3] > f.y[2]+b.step
                && f.gapIn>2.1 && f.dropIn>2.1) {
            return Frame.angle(f.x[2]-b.x-3*b.vx,f.z[2]-b.z-3*b.vz,f.ux,f.uz);
        }
        return f.yaw;
    }

    /** Let a comfortable escape match the chaser on a clear level stretch.
     * Leave turns, steps, hazards, committed jumps and braking to the normal policy. */
    public Action paced(Frame f, Body b) {
        if (!b.paceSprint || !b.ground || !b.canSprint() || b.water || b.lava || b.horizontal || b.climbing
                || f.unknown || f.nearLava || f.low || f.floor!=Material.STONE || f.remaining<5
                || f.riseIn<5 || f.dropIn<5 || f.gapIn<5 || Math.abs(f.turn)>.1) return this;
        return this==BOUND ? LINE : this==LEAP ? SPRINT : this;
    }

    public Keys keys(Frame frame, Body body) {
        int forward = switch (this) {
            case BRAKE -> -1;
            case COAST, CLIMB -> 0;
            default -> 1;
        };
        float yaw = switch (this) {
            case BRAKE -> Frame.angle(body.vx,body.vz,frame.ux,frame.uz);
            case LINE, BOUND -> frame.lineYaw;
            case LEAP -> takeoffYaw(frame,body);
            case CENTER -> Frame.angle(frame.x[0]-body.x,frame.z[0]-body.z,frame.ux,frame.uz);
            case LEFT -> frame.yaw - 24;
            case RIGHT -> frame.yaw + 24;
            default -> frame.yaw;
        };
        float pitch = this == SURFACE ? -28 : this == DIVE ? 32 : 0;
        boolean jump = this == LEAP || this == BOUND || this == HOP || this == SURFACE || this == CLIMB;
        boolean sprint = this == SPRINT || this == LEAP || this == LINE || this == BOUND
                || this == LEFT || this == RIGHT || this == SURFACE || this == DIVE;
        return new Keys(forward,0,jump,sprint && body.canSprint(),this == CREEP || this == DIVE,yaw,pitch);
    }
}
