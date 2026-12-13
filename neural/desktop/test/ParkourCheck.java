/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.nio.file.Path;

/** Verify all desktop layouts, including descents beyond the spawn level. */
public final class ParkourCheck {
    public static void main(String[] args) throws Exception {
        Path home=Path.of(args[0]);
        if (!ParkourTrial.installed(home)) throw new AssertionError("Expected the offline kit");
        int starts=0,won=0;
        for (FlightLab.Kind obstacle:ParkourTrial.TRACKS) {
            for (int layout=0;layout<32;layout++) {
                var kit=ParkourTrial.KITS.get(layout%ParkourTrial.KITS.size());
                var trial=Explorer.Trial.parkour(obstacle,kit,layout);
                Episode e=trial.create();
                if (e.guide.last()<4 || !e.body.ground || e.body.sprint || e.body.vx!=0 || e.body.vz!=0
                        || e.body.x!=e.guide.x(0) || e.body.z!=e.guide.z(0)) {
                    throw new AssertionError("Standing start "+obstacle+" "+layout);
                }
                for (int i=0;i<=e.guide.last();i++) {
                    Material m=Flight.floorAt(e.course.world,e.guide.x(i),e.guide.y(i),e.guide.z(i));
                    if (m==Material.AIR || m==Material.UNKNOWN) throw new AssertionError("Missing surface "+obstacle);
                }
                starts++;
                if (layout!=0) continue;
                var race=new TimeTrial.Run(home,trial,ParkourTrial.FLIGHT);
                if (!race.comparison.contains("\"policy\":\"Flight\"") || race.ghost.size()!=race.progress.size()) {
                    throw new AssertionError("Incomplete ghost "+obstacle);
                }
                if (race.ghostResult==Episode.SUCCESS) won++;
                else if (!race.comparison.contains("\"outcome\":\"no safe jump\"")) {
                    throw new AssertionError("Unexpected result for "+obstacle+" "+race.ghostResult);
                } else System.out.println("No safe jump at "+obstacle);
            }
        }
        System.out.printf("%d standing starts, %d/%d Flight practice finishes at layout 0%n",
                starts,won,ParkourTrial.TRACKS.size());
        if (won<ParkourTrial.TRACKS.size()*3/4) throw new AssertionError("Too few playable layouts");
    }
}
