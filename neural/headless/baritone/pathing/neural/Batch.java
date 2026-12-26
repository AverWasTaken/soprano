package baritone.pathing.neural;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Binary, lock-step vector environment. All numbers are little endian.
 * Header: magic, schema, feature count, action count (int32). A frame is N
 * rows of float32 observations, teacher label, reward, terminal, course ID.
 * The learner returns N uint8 actions. Terminal rows include the next reset.
 * firstLane is local to the split. Course IDs are global across curricula.
 * For a detailed policy evaluation, keep finished lanes at their final state.
 * Write statistics only after the caller has finished sending actions.
 *
 * The optional lookahead mode reads two action vectors. The first holds
 * the frozen actor's proposals, the second the actual controls (255 asks
 * for the improved demonstration). The next message returns the chosen
 * label and its estimated gain for that previous state, including resets.
 */
public final class Batch {
    private static final class Practice {
        private final SplittableRandom rng;
        private final Episode regular;
        private final boolean search;
        private LaunchSearch planner;
        private int label;
        private float gain;

        Practice(long seed, int lane, boolean search) {
            this.search = search;
            rng = new SplittableRandom(seed+lane*638071L);
            regular = new Episode(seed,Course.Split.mixed_caves,lane);
        }

        Episode reset() {
            Episode e = regular;
            if (rng.nextInt(8)==0) e = Approach.create(318867,0,rng.nextInt(1_000_000_000));
            else regular.reset();
            if (search) planner = new LaunchSearch(e);
            return e;
        }

        Action choose(Action proposal, int control) {
            Action target = planner.choose(proposal);
            label = target.ordinal();
            gain = planner.gain();
            return control==255 ? target : Action.ALL[control];
        }
    }

    public static void main(String[] args) throws IOException {
        int n = Integer.parseInt(args[0]);
        if (n < 1 || n > 2048) throw new IllegalArgumentException("Batch size must be 1..2048");
        int threads = Integer.parseInt(System.getenv().getOrDefault("CADENCE_SIM_THREADS","1"));
        if (threads<1 || threads>16) throw new IllegalArgumentException("Use 1..16 simulator threads");
        if (threads>1) {
            System.setProperty("java.util.concurrent.ForkJoinPool.common.parallelism",String.valueOf(threads-1));
        }
        long seed = Long.parseLong(args[1]);
        int firstLane = args.length > 4 ? Integer.parseInt(args[4]) : 0;
        int fold = switch (args[2]) {
            case "runway_validation" -> 1;
            case "runway_test" -> 2;
            default -> 0;
        };
        Course.Split split = fold==0 ? Course.Split.valueOf(args[2]) : null;
        boolean search = args[3].equals("lookahead");
        boolean extra = search || args[3].equals("runways");
        boolean labels = switch (args[3]) {
            case "teacher" -> true;
            case "policy", "lookahead", "runways" -> false;
            default -> throw new IllegalArgumentException("Unknown mode");
        };
        Path report = args.length>5 ? Path.of(args[5]) : null;
        if (extra && split!=Course.Split.mixed_caves || fold!=0 && labels) {
            throw new IllegalArgumentException("Extended training needs mixed_caves. Runway evaluation requires a policy.");
        }
        if (report!=null && (labels || fold==0 && split.fold()==Course.Split.train)) {
            throw new IllegalArgumentException("Lane reports require a teacher-free evaluation split");
        }
        int[] crossing = fold==0 ? null : new int[n];
        Practice[] practice = extra ? new Practice[n] : null;
        Episode[] lanes = new Episode[n];
        for (int i=0; i<n; i++) {
            if (extra) {
                practice[i] = new Practice(seed,firstLane+i,search);
                lanes[i] = practice[i].reset();
            } else if (fold!=0) {
                lanes[i] = Approach.create(seed,fold,firstLane+i);
            } else {
                lanes[i] = new Episode(seed,split,firstLane+i);
                lanes[i].reset();
            }
        }
        DataInputStream in = new DataInputStream(System.in);
        OutputStream out = new FileOutputStream(FileDescriptor.out);
        ByteBuffer buf = ByteBuffer.allocate(n*(Frame.SIZE+4)*4).order(ByteOrder.LITTLE_ENDIAN);
        byte[] actions = new byte[search ? n*2 : n];
        buf.putInt(0x534E4231).putInt(Frame.SCHEMA).putInt(Frame.SIZE).putInt(Action.ALL.length);
        out.write(buf.array(),0,16);
        for (;;) {
            buf.clear();
            var frame=buf.asFloatBuffer();
            for (int i=0; i<n; i++) {
                Episode e = lanes[i];
                int code = e.code;
                float reward = search ? practice[i].gain : e.reward;
                if (fold!=0 && crossing[i]==0 && e.body.z>=e.guide.z(e.guide.last())-11) crossing[i]=e.ticks;
                if (code!=0 && report==null && fold==0) {
                    if (extra) e = lanes[i] = practice[i].reset();
                    else e.reset();
                }
                int label = search ? practice[i].label : labels ? e.expert().ordinal() : -1;
                int kind = fold==0 ? e.course.kind.ordinal() : Course.KINDS.length+Approach.surface(firstLane+i).ordinal();
                frame.put(e.frame.vector).put(label).put(reward).put(code).put(kind);
            }
            out.write(buf.array());
            out.flush();
            int read = in.readNBytes(actions,0,actions.length);
            if (read == 0) {
                if (report != null) report(report, lanes, firstLane, crossing);
                return;
            }
            if (read != actions.length) throw new EOFException("Short action batch");
            if (threads==1 || n<64) {
                step(lanes,actions,search ? practice : null,0,n);
            } else {
                // Workers only touch their own episodes. Join before writing
                // the next frame in lane order, independent of scheduling.
                IntStream.range(0,threads).parallel().forEach(i ->
                        step(lanes,actions,search ? practice : null,n*i/threads,n*(i+1)/threads));
            }
        }
    }

    private static void step(Episode[] lanes, byte[] actions, Practice[] search, int start, int end) {
        for (int i=start; i<end; i++) {
            if (lanes[i].code!=0) continue;
            Action proposed = Action.ALL[Byte.toUnsignedInt(actions[i])];
            lanes[i].step(search==null ? proposed : search[i].choose(proposed,Byte.toUnsignedInt(actions[lanes.length+i])));
        }
    }

    private static void report(Path target, Episode[] lanes, int firstLane, int[] crossing) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(target,StandardOpenOption.CREATE_NEW)) {
            writer.write("lane\tcourse\toutcome\tticks\tjumps\tsprint_ticks\tcollision_ticks\tstalls"
                    + "\tovershoot\tmax_deviation\ttravelled\troute_length" + (crossing==null ? "" : "\tcheckpoint_ticks") + "\n");
            for (int i=0; i<lanes.length; i++) {
                Episode e = lanes[i];
                if (e.code == 0) throw new IOException("Evaluation stopped before the last lane finished");
                String course = crossing==null ? e.course.kind.name() : Approach.surface(firstLane+i).name();
                writer.write((firstLane+i) + "\t" + course + "\t" + Episode.OUTCOMES[e.code] + "\t"
                        + e.ticks + "\t" + e.jumps + "\t" + e.sprintTicks + "\t" + e.collisions + "\t"
                        + e.stalled + "\t" + e.overshoot + "\t" + e.maxDeviation + "\t" + e.travelled
                        + "\t" + e.guide.length()
                        + (crossing==null ? "" : "\t" + crossing[i]) + "\n");
            }
        }
    }
}
