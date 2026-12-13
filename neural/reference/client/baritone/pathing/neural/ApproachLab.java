/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.SplittableRandom;

import static baritone.pathing.neural.Trials.*;

/** Optional model test in the 26.4 client. Never contributes to the scripted physics trace. */
final class ApproachLab {
    private static final long SEED=Long.getLong("soprano.lab.approachSeed",43570217L);
    private static final int RELEASE=18;

    // The checked trajectory ends at the landing. Keep watching the
    // player for 18 more ticks to catch a slide or a second collision.

    static final class Measurement {
        private final ApproachCourse.Trace trace=new ApproachCourse.Trace();
        private final Body predicted;
        private final MotionSim sim;
        private final Flight.Plan plan;
        private int differences, contacts, landing;
        private double position, velocity, error;

        Measurement(ApproachCourse step,Body start,Flight.Plan plan) {
            this.plan=plan;
            predicted=start.copy();
            sim=new MotionSim(step);
            sim.reset(predicted);
        }

        void tick(LocalPlayer player,int tick,Keys keys) {
            if (!keys.sprint()) predicted.sprint=false;
            sim.step(keys);
            int elapsed=tick+1;
            double x=player.getX(), y=player.getY(), z=player.getZ();
            var v=player.getDeltaMovement();
            trace.add(keys,x,y,z,v.x,v.y,v.z,player.onGround(),player.isSprinting(),player.horizontalCollision);
            position=Math.max(position,player.position().distanceTo(
                    new net.minecraft.world.phys.Vec3(predicted.x,predicted.y,predicted.z)));
            velocity=Math.max(velocity,v.distanceTo(
                    new net.minecraft.world.phys.Vec3(predicted.vx,predicted.vy,predicted.vz)));
            if (elapsed<=plan.length) position=Math.max(position,player.position().distanceTo(
                    new net.minecraft.world.phys.Vec3(plan.x[elapsed],plan.y[elapsed],plan.z[elapsed])));
            if (player.onGround()!=predicted.ground || player.isSprinting()!=predicted.sprint
                    || player.horizontalCollision!=predicted.horizontal) differences++;
            if (player.horizontalCollision) contacts++;
            if (player.onGround() && y==Y+1 && landing==0) landing=elapsed;
            error=Math.max(Math.abs(x-plan.target.x()),Math.abs(z-plan.target.z()));
            // A runout spans two supported cells. Stay within the checked
            // landing margin even if the player crosses their shared edge.
            if (elapsed>=plan.length && (!player.onGround() || y!=Y+1
                    || (plan.target.terminal() ? Math.floor(x)!=Math.floor(plan.target.x())
                    || Math.floor(z)!=Math.floor(plan.target.z()) : error>.465))) differences++;
        }

        boolean passed() {
            return position<1e-5 && velocity<1e-5 && differences==0 && contacts==0
                    && landing==plan.length && error<=(plan.target.terminal() ? .32 : .465);
        }
    }

    static void check(Minecraft mc,Path destination) throws IOException {
        CadenceModel model;
        try (InputStream input=ApproachLab.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-Approach.bin")) {
            model=CadenceModel.readFlight(input);
        }
        CadenceModel.Session actor=model.new Session();
        if (Boolean.getBoolean("soprano.lab.setup")) {
            try (InputStream input=ApproachLab.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1.bin")) {
                var walking=CadenceModel.read(input).new Session();
                capture(mc,destination.resolveSibling("setup.tsv"),actor,ApproachCourse.Series.COVERED,walking);
            }
            return;
        }
        capture(mc,destination,actor,ApproachCourse.Series.APPROACHES,null);
        capture(mc,destination.resolveSibling("tunnels.tsv"),actor,ApproachCourse.Series.TUNNELS,null);
        capture(mc,destination.resolveSibling("covered.tsv"),actor,ApproachCourse.Series.COVERED,null);
    }

    private static void capture(Minecraft mc,Path destination,CadenceModel.Session actor,
                                ApproachCourse.Series series,CadenceModel.Session walking) throws IOException {
        boolean covered=series==ApproachCourse.Series.COVERED;
        var random=new SplittableRandom(SEED);
        var jumpStarts=ApproachCourse.jumpStarts(SEED);
        var plan=new Flight.Plan();
        int executed=0, declined=0, failures=0;
        try (BufferedWriter out=Files.newBufferedWriter(destination,StandardOpenOption.CREATE_NEW)) {
            out.write(series.header+"\tkit\tlane\tx\tz\tvx\tvz\tresult\tid\trank\tleft\tyaw\tlanded\tcontacts\tflags\tposition_error\tvelocity_error\tstop_error\tseed\tlead\tforward\tsprint\ttrajectory_sha256"
                    +(covered ? "\ttarget_x\ttarget_z\tterminal" : "")+(walking==null ? "" : "\tsetup_steps")+"\n");
            for (ApproachCourse step:ApproachCourse.layouts(series)) {
                var policy=new Flight(step);
                for (Loadout kit:step.kits()) {
                    for (int lane=0;lane<step.lanes();lane++) {
                        var start=step.start(kit==Loadout.JUMP_I ? jumpStarts : random,kit);
                        double x=start.x(),z=start.z(),vx=start.vx(),vz=start.vz();
                        Body b=new Body();
                        b.x=X+x; b.y=Y; b.z=Z+z;
                        b.vx=vx; b.vy=-.08*.98f; b.vz=vz;
                        b.ground=b.vertical=true;
                        b.safeFallDistance=3;
                        if (kit==Loadout.SPEED_II) b.walkSpeed*=1+2*(double).2f;
                        if (kit==Loadout.JUMP_I) b.jumpBoost=1;
                        if (kit==Loadout.JUMP_II) b.jumpBoost=2;
                        if (kit==Loadout.SLOWNESS) b.walkSpeed*=1-(double).15f;
                        if (kit==Loadout.HUNGRY) b.food=6;
                        out.write(step.name()+"\t"+kit+"\t"+lane+"\t"+x+"\t"+z+"\t"+vx+"\t"+vz+"\t");
                        if (!step.choose(step,policy,b,actor,walking,plan)) {
                            declined++;
                            out.write("declined"+"\t".repeat(11)+SEED+"\t".repeat(walking!=null ? 8 : covered ? 7 : 4)+"\n");
                            continue;
                        }
                        // No corrected poses. The real LocalPlayer and MotionSim
                        // each carry their own velocity through release.
                        var test=new Measurement(step,b,plan);
                        Trial trial=new Trial("approach-"+step.name()+"-"+lane,step,kit,x,0,z,
                                plan.length+RELEASE,i->i<plan.length?plan.inputs[i]:Keys.NONE,vx,vz);
                        MovementLab.run(mc,trial,null,test);
                        executed++;
                        if (!test.passed()) failures++;
                        Keys launch=plan.inputs[plan.approach()];
                        out.write((test.passed()?"success":"failed")+"\t"+plan.id+"\t"+plan.rank
                                +"\t"+launch.left()+"\t"+launch.yaw()+"\t"+test.landing+"\t"+test.contacts
                                +"\t"+test.differences+"\t"+test.position+"\t"+test.velocity+"\t"+test.error
                                +"\t"+SEED+"\t"+plan.approach()+"\t"+launch.forward()+"\t"+launch.sprint()
                                +"\t"+test.trace.finish()
                                +(covered ? "\t"+(plan.target.x()-X)+"\t"+(plan.target.z()-Z)+"\t"+plan.target.terminal() : "")
                                +(walking==null ? "" : "\t"+plan.setupSteps())+"\n");
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT,"SOPRANO_%s seed=%d executed=%d declined=%d failed=%d%n",
                walking==null?series.name():"SETUP",SEED,executed,declined,failures);
        if (executed==0 || failures!=0) throw new IOException("Mismatched learned approaches. See "+destination);
    }
}
