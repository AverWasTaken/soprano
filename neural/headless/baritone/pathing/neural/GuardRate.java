/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.IOException;
import java.util.Locale;

/**
 * Measure how often the actor's raw choices on dry courses would be allowed
 * in game. No corrections are applied, so failures stay visible.
 */
final class GuardRate {
    public static void main(String[] args) throws IOException {
        var actor = Lab.load(args[0]);
        int episodes = args.length>1 ? Integer.parseInt(args[1]) : 10;
        Course.Split split = args.length>2 ? Course.Split.valueOf(args[2]) : Course.Split.validation;
        System.out.println("course,episodes,passed_unchanged,rejected_ticks,airborne_rejects,first_lane,first_tick");
        for (int index=0; index<split.count(); index++) {
            Course.Kind kind = split.kind(index);
            if (kind==Course.Kind.LADDER_EXIT || kind==Course.Kind.SHALLOW_WATER
                    || kind==Course.Kind.WEB_RUN || kind==Course.Kind.WEB_EXIT) continue;
            int passed=0, rejected=0, air=0, first=-1, tick=-1;
            for (int i=0; i<episodes; i++) {
                int lane = split.lane(kind,i);
                Episode e = new Episode(split.seed(),split,lane);
                e.reset(kind);
                MotionGuard guard = new MotionGuard(e.course.world);
                double floor=e.body.y;
                boolean clean=true;
                while (e.code==0) {
                    Action action=actor.apply(e);
                    Keys k=action.keys(e.frame,e.body);
                    if (e.body.ground) floor=e.body.y;
                    if (guard.assess(e.body,k,k.yaw(),floor,e.guide)==MotionGuard.Exit.REJECT) {
                        if (first==-1) {
                            first=lane;
                            tick=e.ticks;
                        }
                        rejected++;
                        if (!e.body.ground) air++;
                        clean=false;
                    }
                    e.step(action);
                }
                if (clean && e.code==Episode.SUCCESS) passed++;
            }
            System.out.printf(Locale.ROOT,"%s,%d,%d,%d,%d,%d,%d%n",kind,episodes,passed,rejected,air,first,tick);
        }
    }
}
