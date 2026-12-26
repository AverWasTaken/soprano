/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/** One input sample before LocalPlayer.aiStep. Positive left means A, positive pitch looks down. */
public record Keys(int forward, int left, boolean jump, boolean sprint, boolean sneak, float yaw, float pitch) {
    public static final Keys NONE = new Keys(0, 0, false, false, false, 0, 0);
}
