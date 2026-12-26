/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

// Ownership belongs to one pour and one hotbar slot. The server can report the
// block and the inventory change on different ticks, in either order.
final class WaterAscent {
    enum Phase {
        AIM(18), POUR_SENT(16), FLOW(25), CLIMB(38), PICKUP(16),
        // Mid-swim vetoes have to shed upward momentum and settle back onto the floor.
        RECOVER(52), PICKUP_SENT(16),
        DONE(0), FAILED(0);

        final int limit;

        Phase(int limit) {
            this.limit = limit;
        }
    }

    private Phase phase = Phase.AIM;
    private int ticks;
    private boolean recovering;

    boolean committed() {
        return phase != Phase.AIM && phase != Phase.FAILED && phase != Phase.DONE;
    }

    // A veto can arrive between the click and the server's confirmation.
    // Keep ownership then, but never resume the run on a delayed reply.
    boolean advancing() {
        return !recovering && (phase == Phase.AIM || phase == Phase.POUR_SENT || phase == Phase.FLOW);
    }

    private Phase enter(Phase next) {
        ticks = 0;
        return phase = next;
    }

    void pourSent() {
        enter(Phase.POUR_SENT);
    }

    void abortClimb() {
        recovering = true;
    }

    void pickupSent() {
        recovering |= phase == Phase.RECOVER;
        enter(Phase.PICKUP_SENT);
    }

    Phase tick(boolean allowed, boolean full, boolean empty, boolean source, boolean flowing,
               boolean onExit) {
        if (!allowed) return enter(Phase.FAILED);
        if (++ticks > phase.limit) {
            // Even a stalled climb can give back its water. The movement
            // waits for firm ground before allowing the one pickup click.
            if ((phase == Phase.FLOW || phase == Phase.CLIMB) && source && empty) {
                return enter(Phase.RECOVER);
            }
            return enter(Phase.FAILED);
        }
        return switch (phase) {
            case AIM -> source ? enter(Phase.FAILED) : phase;
            case POUR_SENT -> source && empty ? enter(recovering ? Phase.RECOVER : Phase.FLOW) : phase;
            case FLOW, CLIMB -> {
                if (!source || !empty) yield enter(Phase.FAILED);
                if (recovering) yield enter(Phase.RECOVER);
                if (onExit) yield enter(Phase.PICKUP);
                yield phase == Phase.FLOW && flowing ? enter(Phase.CLIMB) : phase;
            }
            case PICKUP -> {
                if (!source || !empty) yield enter(Phase.FAILED);
                yield recovering || !onExit ? enter(Phase.RECOVER) : phase;
            }
            case RECOVER -> source && empty ? phase : enter(Phase.FAILED);
            case PICKUP_SENT -> !source && full
                    ? enter(onExit && !recovering ? Phase.DONE : Phase.FAILED) : phase;
            case DONE, FAILED -> phase;
        };
    }
}
