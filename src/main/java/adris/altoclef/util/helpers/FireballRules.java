package adris.altoclef.util.helpers;

import java.util.Locale;

// a ghast ball on its way: hit it back or put the shield up. any hit sends it off the way we're looking, so with the
// ghast in front of us it goes home, which beats eating the blast on a shield (and it's how ghasts die in a speedrun)
public final class FireballRules {

    // the look has to be on the ghast a tick before the swing: the server deflects along the rotation it last heard
    // from us, and this tick's turn goes out after the attack packet. one more tick of slack for a ball that speeds up
    public static final double TURN_TICKS = 3;

    private FireballRules() {
    }

    // onlyBalls: nothing but ghast balls on course, an arrow on the way still gets the shield. canSwing: the hands are
    // free this tick (not in lava, not eating, not clutching). latched: we already chose to hit this ball back, and that
    // holds to the end, a shield coming up at the last tick isn't up in time anyway and the raised shield eats the swing.
    // inReach: it's in arm's reach right now, so a swing is the only thing that can still happen in time
    public static boolean deflect(boolean onlyBalls, boolean canSwing, double impactTicks, boolean inReach, boolean latched) {
        if (!onlyBalls || !canSwing) {
            return false;
        }
        return latched || inReach || impactTicks >= TURN_TICKS;
    }

    // the line for the moment we decide to hit one back, same idea as ProjectileHelper.shieldLine
    public static String deflectLine(double impactTicks, double dist, boolean shooterKnown) {
        return String.format(Locale.ROOT, "deflect: hitting back LargeFireball, impact %dt, dist %.1f, aim %s",
                Math.round(impactTicks), dist, shooterKnown ? "ghast" : "ball");
    }
}
