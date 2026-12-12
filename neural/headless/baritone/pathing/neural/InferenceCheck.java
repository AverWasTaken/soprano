package baritone.pathing.neural;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class InferenceCheck {
    private static void checkCorruption(Path path) throws IOException {
        try (InputStream tail = Files.newInputStream(path)) {
            // Byte 27 is the low byte of a weight in both formats. Flipping it
            // preserves finiteness so only the checksum can catch this change.
            byte[] prefix = tail.readNBytes(28);
            if (prefix.length != 28) throw new EOFException("Truncated model");
            prefix[27] ^= 1;
            try {
                CadenceModel.read(new SequenceInputStream(new ByteArrayInputStream(prefix), tail));
                throw new AssertionError("Corrupt model accepted");
            } catch (IOException expected) {
                // The unmodified stream must still pass below.
            }
        }
    }

    public static void main(String[] args) throws IOException {
        Path path=Path.of(args[0]);
        // Reject the corrupt stream first so only one model is live at a time.
        checkCorruption(path);
        CadenceModel model;
        try (InputStream in = Files.newInputStream(path)) {
            model = CadenceModel.read(in);
        }
        CadenceModel.Session session=model.new Session();
        int n=0;
        double worst=0;
        try (BufferedReader rows = Files.newBufferedReader(Path.of(args[1]))) {
            for (String line; (line = rows.readLine()) != null; ) {
                String[] fields = line.split(" +");
                if (fields.length != Frame.SIZE+Action.ALL.length) throw new IOException("Invalid verification row");
                float[] x=new float[Frame.SIZE];
                for (int j=0;j<x.length;j++) x[j]=Float.parseFloat(fields[j]);
                float[] scores=session.logits(x);
                int actual=0, expected=0;
                float best=Float.NEGATIVE_INFINITY;
                for (int j=0;j<scores.length;j++) {
                    float want=Float.parseFloat(fields[x.length+j]);
                    worst=Math.max(worst,Math.abs(want-scores[j]));
                    if (want>best) { expected=j; best=want; }
                    if (scores[j]>scores[actual]) actual=j;
                }
                if (actual!=expected) throw new AssertionError("Action mismatch on row " + n);
                n++;
            }
        }
        if (n==0 || !(worst < 0.0002)) throw new AssertionError("Max logit error " + worst);
        System.out.printf(Locale.ROOT,"%s: %d parameters, %d/%d actions match, max logit error %.8g, corruption rejected%n",
                CadenceModel.NAME,model.parameters(),n,n,worst);
    }
}
