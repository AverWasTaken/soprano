package baritone.pathing.neural;

import static baritone.pathing.neural.Action.*;

/** Seed policy for imitation. Never queried by learned-policy evaluation or the mod. */
final class Teacher {
    private static boolean underRoof(Body b, MotionWorld world) {
        int y = (int)Math.floor(b.y+2.01);
        for (int x=(int)Math.floor(b.x-0.29999); x<=Math.floor(b.x+0.29999); x++) {
            for (int z=(int)Math.floor(b.z-0.29999); z<=Math.floor(b.z+0.29999); z++) {
                if (world.at(x,y,z)!=Material.AIR) return true;
            }
        }
        return false;
    }

    static Action choose(Body b, Frame f, MotionWorld world) {
        double target = f.verticalError(b);
        if (b.climbing && target > 0.15) return CLIMB;
        if (b.swim || b.water && b.height == 0.6f) {
            if (target > 0.22) return SURFACE;
            if (target < -0.3) return DIVE;
        }
        if (b.horizontal && (b.water || b.lava)) return SURFACE;
        if (!b.ground && f.floor==Material.SLIME && b.vy< -0.25 && b.y-f.y[1]<0.42) return CREEP;
        // Slime can already be sending us upwards on a grounded tick.
        // A boosted sprint jump here may spend the next takeoff in the air.
        if (b.ground && f.floor==Material.SLIME && b.vy>0.15 && f.gapIn<5.5) return CREEP;

        if (f.finalEdge() && target < 0.55) {
            // A full block supports the body until its back edge passes the rim.
            // Keep enough forward movement to leave it before braking on a lower slab.
            boolean rim = b.ground && target < -0.21;
            double toward = (f.along*f.forwardSpeed + f.side*f.sideSpeed)/Math.max(0.001,f.distance);
            if (rim && f.distance < 0.89) {
                if (target >= -0.6) return toward > 0.1 ? COAST : CREEP;
                return toward > 0.09 ? COAST : WALK;
            }
            if (!b.ground) {
                double closing = toward * Math.max(2, 3.5 + b.vy*10);
                if (closing > f.distance+0.12 || toward < -0.05) return BRAKE;
                if (f.distance < 0.23 || closing > f.distance-0.08) return COAST;
                return WALK;
            }
            if (f.distance < 0.25 && f.stopError < 0.26 && f.speed < 0.15) return COAST;
            if (toward < -0.03 || f.stop > f.distance+0.15 && f.speed > 0.075) return BRAKE;
            if (f.stopError < 0.21 || f.distance < 0.17 && f.speed < 0.08) return COAST;
            if (f.distance < 0.45) return CREEP;
            return WALK;
        }

        // On a steep staircase a sprint (especially Speed II) can clear
        // three steps without ever making contact. Leave the rim slower,
        // then return to normal steering in the air.
        if (b.ground && f.dropIn<2.2 && f.count>=3 && f.y[3]<=b.y-2.01 && f.gapIn>2.2) {
            return f.forwardSpeed>0.14 && f.dropIn<1.25 ? COAST : WALK;
        }
        if (b.ground && b.jumpDelay == 0) {
            // Three empty cells need a running takeoff near the front
            // half of the launch block. Short gaps need less runway.
            double launch = f.gapSpan > 3.5 ? 0.06 : 0.32;
            if (f.gapIn <= launch && f.gapIn >= -0.75) return LEAP;
            if (f.riseIn <= 2.1 || b.horizontal && target > b.step) {
                // Take off after clearing the lip of a two-block tunnel.
                if (!b.horizontal && underRoof(b,world)) return b.canSprint() ? SPRINT : WALK;
                // A sprint boost aimed across an upcoming bend carries us
                // past the landing. Jump without it when already moving fast.
                if (Math.abs(f.turn)>0.5 && f.riseIn>f.distance+0.5 && f.speed>0.15) return HOP;
                return b.canSprint() && f.remaining > 3 ? LEAP : HOP;
            }
            if (b.horizontal && !b.climbing && f.lineDistance >= 1 && !f.low) return HOP;
        }
        // High retained speed on ice needs braking much earlier than regular ground.
        if (b.ground && f.remaining < f.stop+0.18 && f.speed > 0.08 && f.floor.friction() > 0.9f) {
            return BRAKE;
        }
        if (f.dropIn < 1.5 && f.remaining < 2.1) return WALK;
        if (f.nearLava) {
            // Keep the entire footprint over the causeway through a bend.
            if (Math.abs(f.side)>0.30 && f.side*f.sideSpeed>0.001) return CENTER;
            if (f.distance < 1.6 && Math.abs(f.turn) > 0.1 || Math.abs(f.sideSpeed)>0.025) return WALK;
            return f.line>=2 ? LINE : WALK;
        }
        boolean line = f.line >= 2 && f.lineDistance > 0.9;
        if (line) {
            // Jumping into the front of a lintel kills all momentum. Get
            // underneath it first, then exploit the short jump cycle.
            if (b.ground && f.lowLine && !underRoof(b,world)) return LINE;
            if (f.floor==Material.SLIME && b.ground && !b.crouch && b.canSprint() && b.jumpDelay==0
                    && f.lineDistance>3.7) return BOUND;
            boolean icy = f.floor.friction() > 0.9;
            // A long boosted run outpaces the air acceleration of a jump.
            // A two-block ceiling shortens airtime enough to reverse this.
            // Stay down entering a Soul Speed lane so the server can apply
            // the modifier, then take the last boost with us on the way out.
            boolean fastGround = b.soulSpeed > 0 && f.soulIn < 3.5 && f.soulOut > 1.8
                    || b.soulSpeed == 0 && b.walkSpeed >= 0.135 && !f.lowLine;
            double runway = icy ? 7.5 : f.lowLine ? 1.75 : 4.35;
            if (!fastGround && b.ground && b.canSprint() && b.jumpDelay == 0 && !b.slowFall
                    && (b.jumpBoost == 0 || f.lineDistance > 6.4)
                    && f.lineDistance > runway && Math.abs(f.lineCross) < 0.095 && f.lineSpeed >= 0.05
                    && (f.floor.friction() < 0.7 || icy && f.speed < 0.27) && b.useSpeed == 1 && b.gravity >= 0.075
                    && f.riseIn > 5.9 && f.gapIn > 5.4 && f.dropIn > 5.4) return BOUND;
            return LINE;
        }
        if (f.distance < 0.88 && b.ground && Math.abs(f.turn) > 0.25 && !b.climbing) {
            // A diagonal approach can touch the side of a descending
            // doorway. Finish entering it before steering into the turn.
            if (b.horizontal && f.dropIn<1.1) return WALK;
            return f.turn > 0 ? LEFT : RIGHT;
        }
        return b.canSprint() ? SPRINT : WALK;
    }
}
