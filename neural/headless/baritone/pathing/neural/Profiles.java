/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.IOException;

/** Compare movement choices when only the player attributes change. */
final class Profiles {
    public static void main(String[] args) throws IOException {
        var actor = Lab.load(args[0]);
        System.out.println("profile,result,ticks,first_arrival,jumps,sprint_ticks");
        for (var kit : new Trials.Loadout[]{Trials.Loadout.NORMAL, Trials.Loadout.SPEED_II,
                Trials.Loadout.SLOWNESS, Trials.Loadout.SLOW_FALL, Trials.Loadout.JUMP_II,
                Trials.Loadout.HUNGRY, Trials.Loadout.BLIND, Trials.Loadout.USE_ITEM}) {
            Episode e = new Episode(372091, Course.Split.validation, 0);
            e.reset(Course.Kind.FLAT);
            e.course.limit = 1200;
            e.course.world.clear();
            e.guide.start(0.5, 0, 0.5);
            for (int z=-3; z<=36; z++) {
                for (int x=-3; x<=3; x++) e.course.world.put(x, -1, z, Material.STONE);
                if (z>0 && z<=32) e.guide.add(0.5, 0, z+0.5);
            }
            Body b = new Body();
            b.x = b.z = 0.5;
            b.ground = b.vertical = true;
            b.vy = -b.gravity * b.airDrag(0.98f);
            Loadouts.apply(b,kit);
            e.body = b;
            e.sim.reset(b);
            e.guide.update(b,e.course.world,e.frame,true);
            int arrival = -1;
            while (e.code == 0) {
                e.step(actor.apply(e));
                if (arrival < 0 && b.ground && b.z >= 32 && b.z < 33 && b.x >= 0 && b.x < 1) arrival=e.ticks;
            }
            System.out.printf("%s,%s,%d,%d,%d,%d%n", kit, Episode.OUTCOMES[e.code], e.ticks, arrival, e.jumps, e.sprintTicks);
        }
    }
}
