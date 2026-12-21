/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Dependency-free inference. The game only loads the actor, never Python or a training checkpoint. */
public final class CadenceModel {
    public static final String NAME = "Cadence-1";
    private static final int SNM1 = 0x534E4D31, SNM2 = 0x534E4D32;
    private static final boolean PARALLEL = Runtime.getRuntime().availableProcessors() > 1
            && Integer.getInteger("soprano.cadence.threads",2) >= 2;

    // One optional helper shared by all clients. It retires after a pause
    // and never queues inference work behind another player's decision.
    private static final class Helper {
        static final Executor RUNNER = new ThreadPoolExecutor(0,1,10,TimeUnit.SECONDS,
                new SynchronousQueue<>(),task -> {
                    Thread thread = new Thread(task,"Cadence-1 inference");
                    thread.setDaemon(true);
                    return thread;
                },new ThreadPoolExecutor.CallerRunsPolicy());
    }
    private final Layer first, actor;
    // SNM1 has one plain hidden layer. SNM2 has a pair per residual block.
    private final Layer[] hidden;

    private CadenceModel(DataInputStream source, int width, int blocks, int inputs, int outputs) throws IOException {
        first = new Layer(source,inputs,width);
        hidden = new Layer[blocks == 0 ? 1 : 2*blocks];
        for (int i=0; i<hidden.length; i++) hidden[i] = new Layer(source,width,width);
        actor = new Layer(source,width,outputs);
    }

    public static CadenceModel read(InputStream in) throws IOException {
        return read(in,Frame.SCHEMA,Frame.SIZE,Action.ALL.length);
    }

    public static CadenceModel readFlight(InputStream in) throws IOException {
        return read(in,Flight.SCHEMA,Flight.INPUTS,Flight.ACTIONS);
    }

    public static CadenceModel readLineTime(InputStream in) throws IOException {
        return read(in,LineTime.SCHEMA,LineTime.INPUTS,LineTime.OUTPUTS);
    }

    public static CadenceModel readNeo(InputStream in) throws IOException {
        return read(in,Neo.SCHEMA,Neo.INPUTS,Neo.ACTIONS);
    }

    public static CadenceModel readCorner(InputStream in) throws IOException {
        return read(in,Corner.SCHEMA,Corner.INPUTS,Corner.ACTIONS);
    }

    public static CadenceModel readStep(InputStream in) throws IOException {
        return read(in,StepPlan.SCHEMA,StepPlan.INPUTS,StepPlan.ACTIONS);
    }

    public static CadenceModel readWaterExit(InputStream in) throws IOException {
        return read(in,WaterExit.SCHEMA,WaterExit.INPUTS,WaterExit.ACTIONS);
    }

    public static CadenceModel readStack(InputStream in) throws IOException {
        return read(in,StackPlan.SCHEMA,StackPlan.INPUTS,StackPlan.ACTIONS);
    }

    public static CadenceModel readStair(InputStream in) throws IOException {
        return read(in,StairPlan.SCHEMA,StairPlan.INPUTS,StairPlan.ACTIONS);
    }

    public static CadenceModel readRecovery(InputStream in) throws IOException {
        return read(in,StairPlan.RECOVERY_SCHEMA,StairPlan.INPUTS,StairPlan.RECOVERY_ACTIONS);
    }

    private static CadenceModel read(InputStream in, int schema, int inputs, int outputs) throws IOException {
        if (in == null) throw new IOException("Missing " + NAME + " model");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            DigestInputStream hashed = new DigestInputStream(in, digest);
            DataInputStream source = new DataInputStream(hashed);
            int magic = source.readInt();
            if ((magic != SNM1 && magic != SNM2) || source.readInt() != schema
                    || source.readInt() != inputs) {
                throw new IOException("Incompatible " + NAME + " observation schema");
            }
            int width = source.readInt();
            int actions = source.readInt();
            int blocks = magic == SNM2 ? source.readInt() : 0;
            if (width < 1 || width > (magic == SNM2 ? 4096 : 2048) || actions != outputs
                    || (magic == SNM2 && (blocks < 1 || blocks > 4))) {
                throw new IOException("Invalid " + NAME + " model dimensions");
            }
            CadenceModel model = new CadenceModel(source,width,blocks,inputs,outputs);
            hashed.on(false);
            byte[] checksum = new byte[32];
            source.readFully(checksum);
            if (!MessageDigest.isEqual(digest.digest(), checksum)) {
                throw new IOException("Invalid " + NAME + " checksum");
            }
            if (source.read() != -1) throw new IOException("Trailing data in " + NAME + " model");
            return model;
        } catch (EOFException e) {
            throw new IOException("Truncated " + NAME + " model", e);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    public int parameters() {
        int h = first.outputs;
        return (first.inputs+1)*h + hidden.length*(h+1)*h + (h+1)*actor.outputs;
    }

    public final class Session {
        private final float[] a = new float[first.outputs], b = new float[first.outputs];
        private final float[] residual = hidden.length == 1 ? null : new float[first.outputs];
        private final float[] scores = new float[actor.outputs];
        private final float[] partial = new float[4 * Layer.BLOCK];
        private final float[] second = PARALLEL && hidden[0].parallel ? new float[4 * Layer.BLOCK] : null;

        private void hiddenLayer(Layer layer, float[] x, float[] y) {
            if (second == null) {
                layer.run(x,y,true,partial);
                return;
            }
            // Compute disjoint rows. Every dot product keeps the same order
            // and its own scratch buffer regardless of thread scheduling.
            int mid = (layer.outputs/2/Layer.BLOCK)*Layer.BLOCK;
            var other = CompletableFuture.runAsync(
                    () -> layer.blocked(x,y,true,second,mid,layer.outputs),Helper.RUNNER);
            layer.blocked(x,y,true,partial,0,mid);
            other.join();
        }

        /** Output buffer belongs to this session and is reused on each call. */
        public float[] logits(float[] observation) {
            first.run(observation,a,true,partial);
            if (hidden.length == 1) {
                hidden[0].run(a,b,true,partial);
                actor.run(b,scores,false,partial);
            } else {
                for (int i=0; i<hidden.length; i+=2) {
                    hiddenLayer(hidden[i],a,b);
                    hiddenLayer(hidden[i+1],b,residual);
                    for (int j=0; j<a.length; j++) a[j] += 0.5f * residual[j];
                }
                actor.run(a,scores,false,partial);
            }
            return scores;
        }

        public Action choose(Frame frame) {
            logits(frame.vector);
            int best=0;
            for (int i=0; i<scores.length; i++) {
                if (!Float.isFinite(scores[i])) throw new IllegalStateException("Invalid Cadence-1 output");
                if (scores[i] > scores[best]) best=i;
            }
            return Action.ALL[best];
        }
    }

    // Keep reads within this layer so the checksum never enters the digest.
    // Read the first chunk before reserving the layer's weight array.
    private static final class LayerInput {
        private final DataInputStream source;
        private final ByteBuffer buffer;
        private int remaining;

        LayerInput(DataInputStream source, int count) throws IOException {
            this.source = source;
            remaining = count * Float.BYTES;
            buffer = ByteBuffer.allocate(Math.min(remaining, 64 * 1024));
            refill();
        }

        private void refill() throws IOException {
            int size = Math.min(buffer.capacity(), remaining);
            source.readFully(buffer.array(), 0, size);
            buffer.clear().limit(size);
            remaining -= size;
        }

        float readFloat() throws IOException {
            if (!buffer.hasRemaining()) refill();
            float v = buffer.getFloat();
            if (!Float.isFinite(v)) throw new IOException("Non-finite model parameter");
            return v;
        }
    }

    private static final class Layer {
        // Independent outputs in a block are consecutive, so HotSpot can
        // vectorize across them. Each dot product still accumulates its
        // four partial sums in exactly the same order as the scalar path.
        // A 1 KiB span at a time keeps the four partial sums in L1 while
        // allowing sequential reads on wide layers. Both 768 and 4096 divide evenly.
        static final int BLOCK = 256;
        final int inputs, outputs;
        final boolean blocked, parallel;
        final float[] weights, bias;

        Layer(DataInputStream source, int inputs, int outputs) throws IOException {
            this.inputs=inputs;
            this.outputs=outputs;
            LayerInput in = new LayerInput(source, (inputs+1)*outputs);
            blocked = outputs % BLOCK == 0 && inputs % 4 == 0;
            parallel = blocked && (long)inputs*outputs >= 8*1024*1024;
            if (blocked) {
                weights = new float[inputs*outputs];
                // Transpose eight rows at a time. One row at a time would
                // touch a fresh cache line on every write.
                final int tile = 8;
                float[] rows = new float[inputs*tile];
                for (int j=0; j<outputs; j+=BLOCK) {
                    for (int k=0; k<BLOCK; k+=tile) {
                        for (int i=0; i<rows.length; i++) rows[i]=in.readFloat();
                        for (int i=0; i<inputs; i++) {
                            int dest = j*inputs + i*BLOCK + k;
                            for (int r=0; r<tile; r++) weights[dest+r]=rows[r*inputs+i];
                        }
                    }
                }
            } else {
                weights=read(in,inputs*outputs);
            }
            bias=read(in,outputs);
        }

        static float[] read(LayerInput in, int n) throws IOException {
            float[] values = new float[n];
            for (int i=0; i<n; i++) {
                values[i] = in.readFloat();
            }
            return values;
        }

        void blocked(float[] x, float[] y, boolean tanh, float[] partial, int from, int to) {
            for (int j=from; j<to; j+=BLOCK) {
                Arrays.fill(partial, 0);
                int row = j*inputs;
                for (int i=0; i<inputs; i++) {
                    int offset = (i & 3)*BLOCK;
                    float factor = x[i];
                    for (int k=0; k<BLOCK; k++) {
                        partial[offset+k] += weights[row+k]*factor;
                    }
                    row += BLOCK;
                }
                for (int k=0; k<BLOCK; k++) {
                    float sum = (partial[k]+partial[BLOCK+k]) + (partial[2*BLOCK+k]+partial[3*BLOCK+k])
                            + bias[j+k];
                    y[j+k] = tanh ? (float)Math.tanh(sum) : sum;
                }
            }
        }

        void run(float[] x, float[] y, boolean tanh, float[] partial) {
            if (blocked) {
                blocked(x,y,tanh,partial,0,outputs);
                return;
            }
            for (int j=0; j<outputs; j++) {
                int row = j*inputs;
                float a=0,b=0,c=0,d=0;
                int i=0;
                for (; i+3<inputs; i+=4) {
                    a += x[i]*weights[row+i];
                    b += x[i+1]*weights[row+i+1];
                    c += x[i+2]*weights[row+i+2];
                    d += x[i+3]*weights[row+i+3];
                }
                float sum = (a+b)+(c+d)+bias[j];
                for (; i<inputs; i++) sum += x[i]*weights[row+i];
                y[j] = tanh ? (float)Math.tanh(sum) : sum;
            }
        }
    }
}
