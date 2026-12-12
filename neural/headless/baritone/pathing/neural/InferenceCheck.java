package baritone.pathing.neural;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class InferenceCheck {
    public static void main(String[] args) throws IOException {
        Path path=Path.of(args[0]);
        byte[] bytes=Files.readAllBytes(path);
        CadenceModel model=CadenceModel.read(new ByteArrayInputStream(bytes));
        CadenceModel.Session session=model.new Session();
        bytes[bytes.length/2] ^= 1;
        try {
            CadenceModel.read(new ByteArrayInputStream(bytes));
            throw new AssertionError("Corrupt model accepted");
        } catch (IOException expected) {
            // Expected rejection of a corrupted file.
        }
        int n=0;
        double worst=0;
        for (String line : Files.readAllLines(Path.of(args[1]))) {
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
        if (n==0 || !(worst < 0.0002)) throw new AssertionError("Max logit error " + worst);
        System.out.printf(Locale.ROOT,"%s: %d parameters, %d/%d actions match, max logit error %.8g, corruption rejected%n",
                CadenceModel.NAME,model.parameters(),n,n,worst);
    }
}
