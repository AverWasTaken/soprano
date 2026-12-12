/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/** The order is part of the model contract. A network choice sets a full tick of movement keys and aim. */
public enum Action {
    COAST, WALK, SPRINT, BRAKE, HOP, LEAP, CREEP, LEFT, RIGHT, SURFACE, DIVE, CLIMB, LINE, BOUND, CENTER;

    static final Action[] ALL = values();

    public Keys keys(Frame frame, Body body) {
        int forward = switch (this) {
            case BRAKE -> -1;
            case COAST, CLIMB -> 0;
            default -> 1;
        };
        float yaw = switch (this) {
            case BRAKE -> Frame.angle(body.vx,body.vz,frame.ux,frame.uz);
            case LINE, BOUND -> frame.lineYaw;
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
