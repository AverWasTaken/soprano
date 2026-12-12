package baritone.pathing.neural;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.stream.IntStream;

/**
 * Binary, lock-step vector environment. All numbers are little endian.
 * Header: magic, schema, feature count, action count (int32). A frame is N
 * rows of float32 observations, teacher label, reward, terminal, course ID.
 * The learner returns N uint8 actions. Terminal rows include the next reset.
 * firstLane is local to the split. Course IDs are global across curricula.
 * For a detailed policy evaluation, keep finished lanes at their final state.
 * Write statistics only after the caller has finished sending actions.
 */
public final class Batch {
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
        Course.Split split = Course.Split.valueOf(args[2]);
        boolean labels = switch (args[3]) {
            case "teacher" -> true;
            case "policy" -> false;
            default -> throw new IllegalArgumentException("Unknown mode");
        };
        Path report = args.length>5 ? Path.of(args[5]) : null;
        if (report!=null && (labels || split.fold()==Course.Split.train)) {
            throw new IllegalArgumentException("Lane reports require a teacher-free evaluation split");
        }
        Episode[] lanes = new Episode[n];
        for (int i=0; i<n; i++) {
            lanes[i]=new Episode(seed,split,firstLane+i);
            lanes[i].reset();
        }
        DataInputStream in = new DataInputStream(System.in);
        OutputStream out = new FileOutputStream(FileDescriptor.out);
        ByteBuffer buf = ByteBuffer.allocate(n*(Frame.SIZE+4)*4).order(ByteOrder.LITTLE_ENDIAN);
        byte[] actions = new byte[n];
        buf.putInt(0x534E4231).putInt(Frame.SCHEMA).putInt(Frame.SIZE).putInt(Action.ALL.length);
        out.write(buf.array(),0,16);
        for (;;) {
            buf.clear();
            var frame=buf.asFloatBuffer();
            for (Episode e : lanes) {
                int code = e.code;
                float reward = e.reward;
                if (code != 0 && report == null) e.reset();
                frame.put(e.frame.vector).put(labels ? e.expert().ordinal() : -1).put(reward).put(code)
                        .put(e.course.kind.ordinal());
            }
            out.write(buf.array());
            out.flush();
            int read = in.readNBytes(actions,0,n);
            if (read == 0) {
                if (report != null) report(report, lanes, firstLane);
                return;
            }
            if (read != n) throw new EOFException("Short action batch");
            if (threads==1 || n<64) {
                step(lanes,actions,0,n);
            } else {
                // Workers only touch their own episodes. Join before writing
                // the next frame in lane order, independent of scheduling.
                IntStream.range(0,threads).parallel().forEach(i ->
                        step(lanes,actions,n*i/threads,n*(i+1)/threads));
            }
        }
    }

    private static void step(Episode[] lanes, byte[] actions, int start, int end) {
        for (int i=start; i<end; i++) {
            if (lanes[i].code == 0) lanes[i].step(Action.ALL[Byte.toUnsignedInt(actions[i])]);
        }
    }

    private static void report(Path target, Episode[] lanes, int firstLane) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(target,StandardOpenOption.CREATE_NEW)) {
            writer.write("lane\tcourse\toutcome\tticks\tjumps\tsprint_ticks\tcollision_ticks\tstalls"
                    + "\tovershoot\tmax_deviation\ttravelled\troute_length\n");
            for (int i=0; i<lanes.length; i++) {
                Episode e = lanes[i];
                if (e.code == 0) throw new IOException("Evaluation stopped before the last lane finished");
                writer.write((firstLane+i) + "\t" + e.course.kind + "\t" + Episode.OUTCOMES[e.code] + "\t"
                        + e.ticks + "\t" + e.jumps + "\t" + e.sprintTicks + "\t" + e.collisions + "\t"
                        + e.stalled + "\t" + e.overshoot + "\t" + e.maxDeviation + "\t" + e.travelled
                        + "\t" + e.guide.length() + "\n");
            }
        }
    }
}
