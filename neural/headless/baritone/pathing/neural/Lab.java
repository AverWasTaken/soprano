package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;

/** Evaluation uses the same pure Java observation, action decoder and inference as the game. */
public final class Lab {
    public static void main(String[] args) throws IOException {
        Locale.setDefault(Locale.ROOT);
        switch (args[0]) {
            case "bench" -> bench(args.length > 1 ? Integer.parseInt(args[1]) : 200_000);
            case "eval" -> evaluate(args);
            case "replay" -> replay(args,load(args[1]));
            case "gallery" -> gallery(args);
            default -> throw new IllegalArgumentException("Expected bench, eval, replay or gallery");
        }
    }

    static Function<Episode,Action> load(String path) throws IOException {
        if (path.equals("teacher")) return Episode::expert;
        try (InputStream in=Files.newInputStream(Path.of(path))) {
            CadenceModel.Session policy=CadenceModel.read(in).new Session();
            return e -> policy.choose(e.frame);
        }
    }

    private static void bench(int samples) {
        Episode[] lanes = new Episode[128];
        for (int i=0; i<lanes.length; i++) {
            lanes[i] = new Episode(773,Course.Split.train,i);
            lanes[i].reset();
        }
        double checksum=0;
        long start=0;
        for (int i=-40_000; i<samples; i++) {
            if (i==0) start=System.nanoTime();
            Episode e=lanes[i & 127];
            e.step(e.expert());
            checksum += e.frame.vector[i & 255] + e.reward;
            if (e.code != 0) e.reset();
        }
        double seconds=(System.nanoTime()-start)*1e-9;
        System.out.printf("%d physics + observations + teacher: %.2f s, %.0f steps/s, checksum %.8f%n",
                samples,seconds,samples/seconds,checksum);
    }

    private static void evaluate(String[] args) throws IOException {
        var policy = load(args[1]);
        int runs = args.length>2 ? Integer.parseInt(args[2]) : 20;
        Course.Split split = args.length>3 ? Course.Split.valueOf(args[3]) : Course.Split.validation;
        long seed = args.length>5 ? Long.parseLong(args[5]) : split.seed();
        Course.Kind[] kinds = args.length>4 && !args[4].equals("all")
                ? new Course.Kind[]{Course.Kind.valueOf(args[4])}
                : Arrays.copyOfRange(Course.KINDS,split.first(),split.first()+split.count());
        System.out.println("course,episodes,success,fall,timeout,off_course,stalls,mean_success_ticks,mean_jumps,mean_collision_ticks,max_overshoot,max_deviation,mean_blocks_saved,first_failure_lane");
        int wins=0, steps=0;
        long start=System.nanoTime();
        for (Course.Kind kind : kinds) {
            int[] result = new int[5];
            int jumps=0, hits=0, stalled=0, goodTicks=0, first=-1;
            double overshoot=0, deviation=0, saved=0;
            for (int i=0; i<runs; i++) {
                int lane = split.lane(kind,i);
                Episode e = new Episode(seed,split,lane);
                e.reset(kind);
                while (e.code==0) e.step(policy.apply(e));
                result[e.code]++;
                steps+=e.ticks;
                if (e.code == Episode.SUCCESS) {
                    wins++;
                    goodTicks+=e.ticks;
                    saved+=e.guide.length()-e.travelled;
                } else if (first<0) first=lane;
                jumps+=e.jumps;
                hits+=e.collisions;
                stalled+=e.stalled;
                overshoot=Math.max(overshoot,e.overshoot);
                deviation=Math.max(deviation,e.maxDeviation);
            }
            int successes=result[Episode.SUCCESS];
            System.out.printf("%s,%d,%d,%d,%d,%d,%d,%.2f,%.2f,%.2f,%.3f,%.3f,%.3f,%d%n",kind,runs,successes,result[2],
                    result[3],result[4],stalled,goodTicks/(double)Math.max(1,successes),jumps/(double)runs,hits/(double)runs,
                    overshoot,deviation,saved/Math.max(1,successes),first);
        }
        System.err.printf("%s: %d/%d complete, %d ticks, %.1f steps/s including inference%n",
                split,wins,kinds.length*runs,steps,steps*1e9/(System.nanoTime()-start));
    }

    // Reuse one inference session for the gallery. Reloading a 400 MB model
    // for each of several dozen short replays dominates preview time.
    private static void gallery(String[] args) throws IOException {
        var policy=load(args[1]);
        Path folder=Path.of(args[2]);
        for (int i=3; i<args.length; i++) {
            String[] spec=args[i].split(",",-1);
            String name;
            if (spec.length==3 && spec[0].equals("auto")) {
                name=Course.Split.valueOf(spec[2]).name()+"-"+Integer.parseInt(spec[1]);
            } else {
                name=Course.Kind.valueOf(spec[0]).name().toLowerCase(Locale.ROOT);
            }
            Path out=folder.resolve(name+".json");
            if (spec.length==1) {
                replay(new String[]{"replay",args[1],spec[0],out.toString()},policy);
            } else if (spec.length==3) {
                replay(new String[]{"replay",args[1],spec[0],out.toString(),spec[1],spec[2]},policy);
            } else throw new IllegalArgumentException("Use COURSE or COURSE,LANE,SPLIT");
        }
    }

    private static void replay(String[] args, Function<Episode,Action> policy) throws IOException {
        boolean fromLane=args[2].equalsIgnoreCase("auto");
        if (fromLane && args.length<=4) throw new IllegalArgumentException("auto needs a numeric lane");
        Course.Split split = args.length>5 ? Course.Split.valueOf(args[5]) : Course.Split.validation;
        Course.Kind kind=fromLane ? split.kind(Integer.parseInt(args[4]))
                : Course.Kind.valueOf(args[2].toUpperCase(Locale.ROOT));
        int first = split.lane(kind,0);
        int lane = args.length>4 ? Integer.parseInt(args[4]) : first;
        long seed = args.length>6 ? Long.parseLong(args[6]) : split.seed();
        Episode e=new Episode(seed,split,lane);
        e.reset(kind);
        String replay=record(e,policy,seed,args[1].equals("teacher") ? "Teacher" : CadenceModel.NAME,
                kind.name().toLowerCase(Locale.ROOT).replace('_',' '));
        Path target=Path.of(args[3]);
        Files.createDirectories(target.toAbsolutePath().getParent());
        Files.writeString(target,replay+"\n");
    }

    // The command-line recorder and desktop launcher consume an independent
    // episode with the same observation and guard. Both labels come from enums.
    static String record(Episode e, Function<Episode,Action> policy, long seed, String label, String title) {
        return record(e,policy,null,seed,label,title);
    }

    // Re-simulate only the movement controls, never keyboard events from outside the lab.
    static String recordInputs(Episode e, List<Keys> inputs, long seed, String title) {
        return record(e,null,inputs,seed,"You",title);
    }

    private static String record(Episode e, Function<Episode,Action> policy, List<Keys> inputs,
                                 long seed, String label, String title) {
        Course.Kind kind=e.course.kind;
        StringBuilder out=new StringBuilder();
        out.append("{\"version\":1,\"course\":\"").append(title)
                .append("\",\"policy\":\"").append(label)
                .append("\",\"source\":\"simulator\",\"profile\":\"").append(e.course.kit)
                .append("\",\"split\":\"").append(e.split).append("\",\"lane\":").append(e.lane)
                .append(",\"seed\":\"").append(seed).append("\",\"tps\":20,\"boxes\":[");
        BoxList box=new BoxList();
        e.course.world.visit((x,y,z,m)->{
            if (kind.ordinal()>=Course.FIRST_CAVE && !visibleCaveBlock(e,x,y,z)) return;
            box.clear();
            e.course.world.boxes(x,y,z,box);
            if (box.size()==0) box.add(x,y,z,x+1,y+(m.liquid()?8f/9:1),z+1);
            for (int i=0; i<box.size(); i++) {
                if (out.charAt(out.length()-1)==']') out.append(',');
                out.append('[');
                for (int n=0;n<6;n++) out.append(box.get(i,n)).append(',');
                out.append('"').append(m).append("\"]");
            }
        });
        out.append("],\"route\":[");
        Guide g=e.guide;
        for (int i=0;i<=g.last();i++) {
            if (i!=0) out.append(',');
            out.append('[').append(g.x(i)).append(',').append(g.y(i)).append(',').append(g.z(i)).append(']');
        }
        out.append("],\"ticks\":[");
        sample(out,e,Keys.NONE,"Start",1,null);
        // Explain a dry-movement veto without replacing the actor's choice.
        // Report the result on the state reached by that action. Matching
        // terrain and camera yaw are assumed, as in GuardRate.
        MotionGuard guard = new MotionGuard(e.course.world);
        double floor = e.body.y;
        while (e.code==0) {
            Action action=inputs==null ? policy.apply(e) : null;
            int target=g.index()+(action==Action.CENTER ? 0 : action==Action.LINE || action==Action.BOUND ? e.frame.line : 1);
            if (e.body.ground) floor = e.body.y;
            Keys proposed = inputs==null ? action.keys(e.frame,e.body) : inputs.get(e.ticks);
            MotionGuard.Exit exit = guard.assess(e.body,proposed,proposed.yaw(),floor,g);
            Keys keys=e.step(proposed);
            out.append(',');
            sample(out,e,keys,inputs==null ? action.name() : inputName(keys),target,exit);
        }
        if (inputs!=null && inputs.size()!=e.ticks) throw new IllegalStateException("Trial length changed");
        out.append("],\"outcome\":\"").append(Episode.OUTCOMES[e.code]).append("\"}");
        System.out.printf("%s: %s in %d ticks, %.2f blocks travelled on a %.2f block route, %d jumps%n",
                kind,Episode.OUTCOMES[e.code],e.ticks,e.travelled,g.length(),e.jumps);
        return out.toString();
    }

    private static String inputName(Keys k) {
        String keys=(k.forward()>0?"W ":k.forward()<0?"S ":"")+(k.left()>0?"A ":k.left()<0?"D ":"")
                +(k.jump()?"Jump ":"")+(k.sprint()?"Sprint ":"")+(k.sneak()?"Sneak ":"");
        return keys.isEmpty() ? "Coast" : keys.strip();
    }

    // Keep nearby surfaces in the portable view. The simulation always sees
    // all 28,800 cells, including rock far behind the walls of the tunnel.
    private static boolean visibleCaveBlock(Episode e,int x,int y,int z) {
        GridWorld w=e.course.world;
        if (w.at(x-1,y,z)!=Material.AIR && w.at(x+1,y,z)!=Material.AIR
                && w.at(x,y-1,z)!=Material.AIR && w.at(x,y+1,z)!=Material.AIR
                && w.at(x,y,z-1)!=Material.AIR && w.at(x,y,z+1)!=Material.AIR) return false;
        Guide g=e.guide;
        for (int i=0; i<=g.last(); i++) {
            if (Math.abs(g.x(i)-x-0.5)<=4 && Math.abs(g.z(i)-z-0.5)<=4
                    && y>=g.y(i)-3 && y<=g.y(i)+4) return true;
        }
        return false;
    }

    private static void sample(StringBuilder out, Episode e, Keys keys, String action, int target, MotionGuard.Exit exit) {
        Body b=e.body;
        out.append("{\"x\":").append(b.x).append(",\"y\":").append(b.y).append(",\"z\":").append(b.z)
                .append(",\"vx\":").append(b.vx).append(",\"vy\":").append(b.vy).append(",\"vz\":").append(b.vz)
                .append(",\"yaw\":").append(keys.yaw()).append(",\"pitch\":").append(keys.pitch())
                .append(",\"height\":").append(b.height).append(",\"ground\":").append(b.ground).append(",\"sprint\":").append(b.sprint)
                .append(",\"action\":\"").append(action).append("\",\"target\":").append(target)
                .append(",\"index\":").append(e.guide.index());
        if (exit!=null) out.append(",\"guard\":\"").append(exit).append('"');
        out.append('}');
    }
}
