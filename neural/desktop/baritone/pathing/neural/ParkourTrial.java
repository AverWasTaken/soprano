/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import baritone.pathing.neural.FlightLab.Kind;
import baritone.pathing.neural.Trials.Loadout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/** Fresh layouts from the training generator. Both players get a standing start
 * and the ordinary lab's three-tick stop at the last platform. */
final class ParkourTrial {
    static final long SEED=748029207L;
    static final List<Kind> TRACKS=List.of(Kind.FENCE_LINE,Kind.FENCE_BENDS,Kind.WALL_TOPS,
            Kind.PANE_RUN,Kind.MIXED_POSTS,Kind.POST_SWITCH,Kind.SLAB_HOPS,Kind.PANE_DIAGONAL,
            Kind.ZIGZAG,Kind.WIDE_GAPS,Kind.BENT_LEDGE,Kind.SKY_STEPS,Kind.FENCE_DROP,Kind.GLASS_SLALOM,
            Kind.WALL_TURN,Kind.SLAB_DROP,Kind.POST_DESCENT,Kind.SWITCHBACK,Kind.ICE_CHAIN,Kind.ICE_RAIL,
            Kind.ICE_WEAVE,Kind.ICE_CREST,Kind.ICE_BENDS,Kind.ICE_LEDGE,
            Kind.STAIRCASE,Kind.TERRACES,Kind.RISING_TURN,Kind.LOW_STEP);
    static final List<Loadout> KITS=List.of(Loadout.NORMAL,Loadout.SPEED_II,Loadout.SLOWNESS,
            Loadout.JUMP_I,Loadout.JUMP_II,Loadout.HUNGRY);
    static final String FLIGHT="Flight", FIXED="Fixed", SEARCH="Search";

    // Read data from the offline kit. Never add a mod or any of its classes to
    // the simulator classpath. Standalone installs may keep both files in models.
    private static Path mod(Path home) throws IOException {
        Path folder=home.resolve("mods");
        if (!Files.isDirectory(folder)) return null;
        try (var files=Files.list(folder)) {
            return files.filter(f->{
                String name=f.getFileName().toString().toLowerCase(Locale.ROOT);
                return name.endsWith(".jar") && name.startsWith("soprano") && Files.isRegularFile(f);
            }).sorted().filter(ParkourTrial::hasJumps).findFirst().orElse(null);
        }
    }

    private static boolean hasJumps(Path jar) {
        try (ZipFile kit=new ZipFile(jar.toFile())) {
            String root="assets/soprano/cadence/Cadence-1-";
            return kit.getEntry(root+"Flight.bin")!=null && kit.getEntry(root+"Approach.bin")!=null;
        } catch (IOException unavailable) {
            return false;
        }
    }

    static boolean installed(Path home) {
        Path weights=Explorer.models(home);
        if (Files.isRegularFile(weights.resolve("Cadence-1-Flight.bin"))
                && Files.isRegularFile(weights.resolve("Cadence-1-Approach.bin"))) return true;
        try { return mod(home)!=null; }
        catch (IOException missing) { return false; }
    }

    private static CadenceModel.Session model(Path home,String part) throws IOException {
        String name="Cadence-1-"+part+".bin";
        Path models=Explorer.models(home);
        if (Files.isRegularFile(models.resolve(name))) {
            try (var file=Files.newInputStream(models.resolve(name))) {
                return CadenceModel.readFlight(file).new Session();
            }
        }
        Path jar=mod(home);
        if (jar!=null) {
            try (ZipFile kit=new ZipFile(jar.toFile())) {
                var entry=kit.getEntry("assets/soprano/cadence/"+name);
                if (entry!=null) {
                    try (var input=kit.getInputStream(entry)) {
                        return CadenceModel.readFlight(input).new Session();
                    }
                }
            }
        }
        throw new IOException("Missing "+name+". Keep the lab beside the extracted mods folder.");
    }

    // A valid support at touchdown may still leave the player a few
    // centimeters outside the target ring after braking. Check the coast
    // before committing to the final jump, just as the player must do.
    private static boolean settles(Episode e,Flight.Plan plan) {
        Body b=e.body.copy();
        MotionSim sim=new MotionSim(e.course.world);
        sim.reset(b);
        for (int i=0;i<plan.length;i++) {
            Keys k=plan.inputs[i];
            if (!k.sprint()) b.sprint=false;
            sim.step(k);
        }
        for (int i=0;i<100;i++) {
            b.sprint=false;
            sim.step(Keys.NONE);
            if (!b.ground || b.horizontal) return false;
            if (b.vx*b.vx+b.vz*b.vz<1e-7) return plan.target.distance(b)<.288;
        }
        return false;
    }

    static String record(Path home,Explorer.Trial trial,String actor,Consumer<Episode> samples) throws IOException {
        if (!List.of(FLIGHT,FIXED,SEARCH).contains(actor)) throw new IllegalArgumentException("Unknown jumper");
        var general=FLIGHT.equals(actor) ? model(home,"Flight"):null;
        var approach=general!=null ? model(home,"Approach"):null;
        Episode e=trial.create();
        Flight flight=new Flight(e.course.world);
        Flight.Plan plan=new Flight.Plan();
        float[] scores=new float[Flight.ACTIONS];
        StringBuilder replay=new StringBuilder();
        FlightLab.begin(replay,e.course.world,e.guide,trial.title(e),trial.lane(),trial.seed(),e.body,actor);
        samples.accept(e);
        String outcome=null;
        for (int i=1;i<=e.guide.last() && e.code==0;i++) {
            var target=Flight.Target.of(e.guide,i,!FlightLab.climb(trial.jumps()),e.course.world);
            if (general!=null) {
                float[] decision=flight.scores(e.body,target,general,approach);
                System.arraycopy(decision,0,scores,0,scores.length);
            } else {
                for (int id=0;id<scores.length;id++) scores[id]=FIXED.equals(actor) ? -id
                        : (float)-flight.evaluate(e.body,target,id,null);
            }
            int skipped=0;
            while (flight.choose(e.body,target,scores,true,plan)) {
                if (!target.terminal() || settles(e,plan)) break;
                skipped++;
                scores[plan.id]=Float.NEGATIVE_INFINITY;
            }
            if (plan.length==0) {
                outcome="no safe jump";
                break;
            }
            plan.rank+=skipped;
            for (int step=0;step<plan.length && e.code==0;step++) {
                Keys k=plan.inputs[step];
                e.step(k);
                samples.accept(e);
                FlightLab.tick(replay,e.body,k,i,plan,step+1);
            }
        }
        if (outcome==null) {
            while (e.code==0) {
                e.step(Keys.NONE);
                samples.accept(e);
                FlightLab.tick(replay,e.body,Keys.NONE,e.guide.last(),plan,plan.length);
            }
            outcome=Episode.OUTCOMES[e.code];
        }
        return replay.append("],\"outcome\":\"").append(outcome).append("\"}").toString();
    }
}
