/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

/** Mutable tick boundary. Attributes are effective client values before the sprint modifier. */
public final class Body implements Cloneable {
    public double x, y, z, vx, vy, vz, fallDistance;
    public boolean ground, horizontal, vertical, minor, sprint, crouch, swim, water, lava, climbing;
    // After walking off a lip the player can still have ground friction
    // from the old support for one tick, even with the whole box over air.
    boolean supported;
    int supportX, supportY, supportZ;

    public void support(int x,int y,int z) {
        supported=true;
        supportX=x; supportY=y; supportZ=z;
    }
    public float height = 1.8f;
    public int jumpDelay;
    // LocalPlayer samples the old input before polling the new one. Keep
    // these at the tick boundary so a fresh guard can reproduce the edge.
    public boolean previousForward, previousSneak;
    public int sprintTriggerTime, sprintWindow = 7;
    public double walkSpeed = 0.1f, gravity = 0.08, bounce;
    public float step = 0.6f, jumpStrength = 0.42f, sneakSpeed = 0.3f, useSpeed = 1,
            frictionModifier = 1, airDragModifier = 1, efficiency, waterEfficiency;
    public int jumpBoost, levitation, soulSpeed, food = 20;
    // The simulator's loadouts last for a whole episode. The live adapter
    // also supplies the effective attribute and remaining effect duration.
    public double safeFallDistance=Double.POSITIVE_INFINITY;
    public int jumpBoostTicks=Integer.MAX_VALUE;
    public boolean blind, itemBlocksSprint, slowFall, dolphinsGrace, weaving, leatherBoots;
    public boolean sprintAllowed = true, downhillAllowed = true;
    public boolean planDescents, planRises;
    public boolean paceSprint, catchUp;

    /** All state here is primitive. Each safety prediction needs an independent tick boundary. */
    public Body copy() {
        try {
            return (Body) super.clone();
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public boolean canSprint() {
        return sprintAllowed && food > 6 && !blind && !itemBlocksSprint;
    }

    public double effectiveGravity() {
        return slowFall && vy <= 0 ? Math.min(gravity, 0.01) : gravity;
    }

    public float jumpPower(Material floor) {
        return jumpStrength * (floor == Material.HONEY ? 0.5f : 1) + 0.1f * jumpBoost;
    }

    /** Jump Boost adds one block of safe fall distance per level in 26.4.
     * Give it no credit if it could expire before the projected landing.
     * This does not change the planner's permitted height difference. */
    public boolean safeFall(double distance,int ticks) {
        double limit=Math.min(3+Math.min(2,jumpBoost),safeFallDistance);
        if (jumpBoost>0 && jumpBoostTicks<=ticks+2) limit=Math.min(3,safeFallDistance-jumpBoost);
        return distance<=limit+0.0001;
    }

    /** The ordinary jump rises 1.2522 blocks before descending. A* uses
     * whole blocks and cannot rely on a temporary effect at landing. */
    public static boolean safeJumpDrop(int drop) {
        return drop<=1;
    }

    public float speed(boolean sprinting) {
        return (float)(sprinting ? walkSpeed * (1 + (double)0.3f) : walkSpeed);
    }

    public float friction(float base) {
        return Math.max(0f, Math.min(1f, 1f - (1f - base) * frictionModifier));
    }

    public float airDrag(float base) {
        return Math.max(0f, Math.min(1f, 1f - (1f - base) * airDragModifier));
    }
}
