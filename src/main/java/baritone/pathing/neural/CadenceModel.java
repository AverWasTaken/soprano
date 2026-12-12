/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** Dependency-free inference. The game only loads the actor, never Python or a training checkpoint. */
public final class CadenceModel {
    public static final String NAME = "Cadence-1";
    private static final int MAGIC = 0x534E4D31;
    private static final int MAX_HIDDEN = 2048;
    private final Layer first, second, actor;

    private CadenceModel(ByteBuffer source, int width) throws IOException {
        first = new Layer(source,Frame.SIZE,width);
        second = new Layer(source,width,width);
        actor = new Layer(source,width,Action.ALL.length);
    }

    private static int bytes(int h) {
        return 52 + 4 * ((Frame.SIZE+1)*h + (h+1)*h + (h+1)*Action.ALL.length);
    }

    public static CadenceModel read(InputStream in) throws IOException {
        if (in == null) throw new IOException("Missing " + NAME + " model");
        byte[] data = in.readNBytes(bytes(MAX_HIDDEN)+1);
        if (data.length < 52) throw new IOException("Truncated " + NAME + " model");
        ByteBuffer source = ByteBuffer.wrap(data);
        if (source.getInt() != MAGIC || source.getInt() != Frame.SCHEMA || source.getInt() != Frame.SIZE) {
            throw new IOException("Incompatible " + NAME + " observation schema");
        }
        int h = source.getInt();
        if (h < 1 || h > MAX_HIDDEN || source.getInt() != Action.ALL.length || data.length != bytes(h)) {
            throw new IOException("Invalid " + NAME + " model dimensions");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(data,0,data.length-32);
            if (!MessageDigest.isEqual(digest.digest(),Arrays.copyOfRange(data,data.length-32,data.length))) {
                throw new IOException("Invalid " + NAME + " checksum");
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        return new CadenceModel(source,h);
    }

    public int parameters() { return (bytes(first.outputs)-52)/4; }

    public final class Session {
        private final float[] a = new float[first.outputs], b = new float[second.outputs];
        private final float[] scores = new float[actor.outputs];
        private final float[] partial = new float[4 * Layer.BLOCK];

        /** Output buffer belongs to this session and is reused on each call. */
        public float[] logits(float[] observation) {
            first.run(observation,a,true,partial);
            second.run(a,b,true,partial);
            actor.run(b,scores,false,partial);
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

    private static final class Layer {
        // Independent outputs in a block are consecutive, so HotSpot can
        // vectorize across them. Each dot product still accumulates its
        // four partial sums in exactly the same order as the scalar path.
        static final int BLOCK = 64;
        final int inputs, outputs;
        final boolean blocked;
        final float[] weights, bias;

        Layer(ByteBuffer in, int inputs, int outputs) throws IOException {
            this.inputs=inputs;
            this.outputs=outputs;
            blocked = outputs % BLOCK == 0 && inputs % 4 == 0;
            if (blocked) {
                weights = new float[inputs*outputs];
                for (int j=0; j<outputs; j+=BLOCK) {
                    for (int k=0; k<BLOCK; k++) {
                        for (int i=0; i<inputs; i++) {
                            weights[j*inputs + i*BLOCK + k] = readFloat(in);
                        }
                    }
                }
            } else {
                weights=read(in,inputs*outputs);
            }
            bias=read(in,outputs);
        }

        static float[] read(ByteBuffer in, int n) throws IOException {
            float[] values = new float[n];
            for (int i=0; i<n; i++) {
                values[i] = readFloat(in);
            }
            return values;
        }

        static float readFloat(ByteBuffer in) throws IOException {
            float v = in.getFloat();
            if (!Float.isFinite(v)) throw new IOException("Non-finite model parameter");
            return v;
        }

        void run(float[] x, float[] y, boolean tanh, float[] partial) {
            if (blocked) {
                for (int j=0; j<outputs; j+=BLOCK) {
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
