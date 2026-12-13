/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.SplittableRandom;
import java.util.zip.GZIPInputStream;

import static baritone.pathing.neural.Trials.*;

/** Replay a complete learned step capture with the installed weights and headless world. */
final class ApproachCheck {
    private static final String HEADER="surface\tkit\tlane\tx\tz\tvx\tvz\tresult\tid\trank\tleft\tyaw\tlanded"
            +"\tcontacts\tflags\tposition_error\tvelocity_error\tstop_error\tseed\tlead\tforward\tsprint";

    static void check(Path model,Path file,CadenceModel.Session walking) throws IOException {
        CadenceModel weights;
        try (var stream=Files.newInputStream(model)) {
            weights=CadenceModel.readFlight(stream);
        }
        var actor=weights.new Session();
        int taken=0, declined=0, first=0, ticks=0;
        long seed=0;
        SplittableRandom random=null,jumpStarts=null;
        ApproachCourse.Series series;
        try (var stream=Files.newInputStream(file);
             var input=new BufferedReader(new InputStreamReader(file.toString().endsWith(".gz")
                     ? new GZIPInputStream(stream) : stream,StandardCharsets.UTF_8))) {
            String header=input.readLine();
            String signed=HEADER+"\ttrajectory_sha256";
            if (walking!=null) {
                if (header==null || !header.endsWith("\tsetup_steps")) throw new IOException("Missing setup count");
                header=header.substring(0,header.lastIndexOf('\t'));
            }
            // The original flat runway capture predates the per-tick digest.
            boolean digest=!HEADER.equals(header);
            if (!digest || signed.equals(header)) series=ApproachCourse.Series.APPROACHES;
            else if (signed.replace("surface","tunnel").equals(header)) series=ApproachCourse.Series.TUNNELS;
            else if ((signed.replace("surface","covered")+"\ttarget_x\ttarget_z\tterminal").equals(header)) {
                series=ApproachCourse.Series.COVERED;
            } else throw new IOException("Expected a learned step capture");
            boolean covered=series==ApproachCourse.Series.COVERED;
            if (walking!=null && !covered) throw new IOException("Expected a covered stair setup");
            for (ApproachCourse step:ApproachCourse.layouts(series)) {
                var grid=new GridWorld(X-8,Y-5,Z-8,16,16,16);
                step.build((x,y,z,m,fluid)->grid.put(X+x,Y+y,Z+z,m));
                var flight=new Flight(grid);
                var sim=new MotionSim(grid);
                var plan=new Flight.Plan();
                for (Loadout kit:step.kits()) {
                    for (int lane=0;lane<step.lanes();lane++) {
                        String where=step.name()+" "+kit+" "+lane;
                        String line=input.readLine();
                        if (line==null) throw new EOFException("Missing "+where);
                        String[] r=line.split("\t",-1);
                        if (r.length!=(walking!=null ? 27 : covered ? 26 : digest ? 23 : 22) || !r[0].equals(step.name()) || !r[1].equals(kit.name()) || n(r,2)!=lane) {
                            throw new IOException("Expected "+where);
                        }
                        if (random==null) {
                            seed=Long.parseLong(r[18]);
                            random=new SplittableRandom(seed);
                            jumpStarts=ApproachCourse.jumpStarts(seed);
                        }
                        var initial=step.start(kit==Loadout.JUMP_I ? jumpStarts : random,kit);
                        if (initial.x()!=d(r,3) || initial.z()!=d(r,4) || initial.vx()!=d(r,5) || initial.vz()!=d(r,6)) {
                            throw new AssertionError("Different initial state at "+where);
                        }
                        if (seed!=Long.parseLong(r[18])) throw new IOException("Mixed seeds at "+where);
                        Body b=new Body();
                        b.x=X+d(r,3); b.y=Y; b.z=Z+d(r,4);
                        b.vx=d(r,5); b.vy=-.08*.98f; b.vz=d(r,6);
                        b.ground=b.vertical=true;
                        b.safeFallDistance=3;
                        Loadouts.apply(b,kit);
                        if (!step.choose(grid,flight,b,actor,walking,plan)) {
                            if (!r[7].equals("declined")) throw new AssertionError("Lost jump at "+where);
                            declined++;
                            continue;
                        }
                        if (walking!=null && n(r,26)!=plan.setupSteps()) throw new AssertionError("Wrong setup at "+where);
                        var goal=plan.target;
                        if (covered && (goal.x()-X!=d(r,23) || goal.z()-Z!=d(r,24)
                                || !r[25].equals(Boolean.toString(goal.terminal())))) {
                            throw new AssertionError("Different runout at "+where);
                        }
                        Keys launch=plan.inputs[plan.approach()];
                        if (!r[7].equals("success") || plan.id!=n(r,8) || plan.rank!=n(r,9) || launch.left()!=n(r,10)
                                || launch.yaw()!=Float.parseFloat(r[11]) || plan.length!=n(r,12) || n(r,13)!=0 || n(r,14)!=0
                                || !(d(r,15)<Verify.LIMIT && d(r,16)<Verify.LIMIT) || plan.approach()!=n(r,19)
                                || launch.forward()!=n(r,20) || !r[21].equals(Boolean.toString(launch.sprint()))) {
                            throw new AssertionError("Different launch or failed measurement at "+where);
                        }
                        var trace=new ApproachCourse.Trace();
                        sim.reset(b);
                        for (int tick=0;tick<plan.length+18;tick++) {
                            Keys k=tick<plan.length ? plan.inputs[tick]:Keys.NONE;
                            if (tick<plan.length && !flight.safe(b,plan,tick,k,k.yaw(),Y)) {
                                throw new AssertionError("Unsafe launch at "+where+" tick "+tick);
                            }
                            if (!k.sprint()) b.sprint=false;
                            sim.step(k);
                            trace.add(k,b.x,b.y,b.z,b.vx,b.vy,b.vz,b.ground,b.sprint,b.horizontal);
                            boolean outside=goal.terminal() ? Math.floor(b.x)!=Math.floor(goal.x())
                                    || Math.floor(b.z)!=Math.floor(goal.z())
                                    : Math.max(Math.abs(b.x-goal.x()),Math.abs(b.z-goal.z()))>.465;
                            if (b.horizontal || tick>=plan.length-1 && (!b.ground || b.y!=Y+1 || outside)) {
                                throw new AssertionError("Contact or lost landing at "+where+" tick "+tick);
                            }
                            ticks++;
                        }
                        if (digest && !trace.finish().equals(r[22])) {
                            throw new AssertionError("Different player trajectory at "+where);
                        }
                        double error=Math.max(Math.abs(b.x-goal.x()),Math.abs(b.z-goal.z()));
                        if (!(error<=(goal.terminal()?.32:.465) && Math.abs(d(r,17)-error)<Verify.LIMIT)) {
                            throw new AssertionError("Different stop at "+where);
                        }
                        taken++;
                        if (plan.rank==0 && plan.setupSteps()==0) first++;
                    }
                }
            }
            if (taken==0 || input.readLine()!=null) throw new IOException("Invalid step capture length");
        }
        System.out.printf("%s seed %d, %d matching jumps, %d first choices, %d matching declines, %d ticks%n",
                walking==null?series.label:"Setup",seed,taken,first,declined,ticks);
    }

    private static int n(String[] row,int index) { return Integer.parseInt(row[index]); }
    private static double d(String[] row,int index) { return Double.parseDouble(row[index]); }
}
