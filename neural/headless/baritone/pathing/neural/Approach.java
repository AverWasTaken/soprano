/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.Trials.Loadout.*;

/**
 * Extended approaches. Score an early split eleven blocks before the
 * finish as well as the usual three-tick stop. Only fold zero can train.
 */
final class Approach {
    enum Surface {
        ICE_LANE, PACKED, BLUE, FLOAT, NORMAL_RUN, SLOW, SPEED, BOOST, TUNNEL, NO_SPRINT, END_ICE, START_ICE,
        SPEED_ICE, BLUE_CEILING, FLOAT_ICE, SOUL
    }
    private static final Surface[] TYPES = Surface.values();

    static Surface surface(int lane) {
        return TYPES[lane % TYPES.length];
    }

    static Episode create(long seed, int fold, int lane) {
        Surface surface = surface(lane);
        Episode e = new Episode(seed, Course.Split.train, lane);
        var rng = e.rng;
        int length = 18 + fold + 3 * rng.nextInt(6);
        int half = rng.nextInt(4);
        e.course.kind = Course.Kind.FLAT;
        e.course.limit = 480;
        e.course.kit = switch (surface) {
            case FLOAT, FLOAT_ICE -> SLOW_FALL;
            case SPEED, SPEED_ICE -> SPEED_II;
            case SLOW -> SLOWNESS;
            case BOOST -> JUMP_II;
            case SOUL -> SOUL_SPEED_III;
            default -> NORMAL;
        };
        Body b = new Body();
        Loadouts.apply(b, e.course.kit);
        b.ground = b.vertical = true;
        b.sprintAllowed = surface != Surface.NO_SPRINT;
        b.x = .5 + rng.nextDouble(-.17,.17);
        b.z = .5 + rng.nextDouble(-.2,.2);
        b.vx = rng.nextDouble(-.018,.018);
        b.vy = -b.gravity * b.airDrag(.98f);
        b.vz = rng.nextInt(5)==0 ? 0 : rng.nextDouble(0,.22);
        int change = rng.nextInt(6,length-5);
        e.guide.start(.5,0,.5);
        for (int z=-4; z<=Math.min(39,length+5); z++) {
            Material m = switch (surface) {
                case BLUE, BLUE_CEILING, SPEED_ICE -> BLUE_ICE;
                case ICE_LANE, FLOAT_ICE -> ICE;
                case PACKED -> PACKED_ICE;
                case END_ICE -> z<change ? STONE : BLUE_ICE;
                case START_ICE -> z<change ? PACKED_ICE : STONE;
                case SOUL -> SOUL_SOIL;
                default -> STONE;
            };
            for (int x=-half; x<=half; x++) {
                e.course.world.put(x,-1,z,m);
                if (surface==Surface.TUNNEL || surface==Surface.BLUE_CEILING) e.course.world.put(x,2,z,STONE);
            }
            if (z>0 && z<=length) e.guide.add(.5,0,z+.5);
        }
        e.start(b);
        return e;
    }
}
