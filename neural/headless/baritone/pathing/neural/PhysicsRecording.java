package baritone.pathing.neural;

import baritone.pathing.sim.BoxList;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import static baritone.pathing.neural.Trials.*;

/** Record the continuous simulation and its distance to the measured player at every tick. */
final class PhysicsRecording {
    private final StringBuilder data = new StringBuilder();
    private double low = Double.POSITIVE_INFINITY;
    private final String name;

    PhysicsRecording(Trial trial, Body b) {
        name=trial.name();
        // Every label comes from the fixed scripts. Only use simple file and JSON names.
        if (!name.matches("[a-zA-Z0-9_.-]+")) throw new IllegalArgumentException(name);
        data.append("{\"version\":1,\"source\":\"reference\",\"course\":\"").append(name)
                .append("\",\"profile\":\"").append(trial.kit())
                .append("\",\"policy\":\"Physics checks\",\"tps\":20,\"route\":[],\"ticks\":[");
        add(b,Keys.NONE,0,0);
    }

    void add(Body b, Keys k, double positionError, double velocityError) {
        boolean first=data.charAt(data.length()-1)=='[';
        if (!first) data.append(',');
        low=Math.min(low,b.y);
        data.append("{\"x\":").append(b.x-X).append(",\"y\":").append(b.y-Y).append(",\"z\":").append(b.z-Z)
                .append(",\"vx\":").append(b.vx).append(",\"vy\":").append(b.vy).append(",\"vz\":").append(b.vz)
                .append(",\"ground\":").append(b.ground).append(",\"sprint\":").append(b.sprint)
                .append(",\"yaw\":").append(k.yaw()).append(",\"pitch\":").append(k.pitch())
                .append(",\"height\":").append(b.height)
                .append(",\"action\":\"").append(first ? "Start" : Lab.inputName(k))
                .append("\",\"controller\":\"").append(b.swim ? "Swimming" : b.water ? "In water" : b.lava ? "In lava"
                        : b.climbing ? "Climbing" : b.crouch ? "Crouching" : b.horizontal ? "Wall contact" : "")
                .append("\",\"positionError\":").append(positionError)
                .append(",\"velocityError\":").append(velocityError).append('}');
    }

    void write(Path folder, GridWorld world, int number) throws IOException {
        data.append("],\"boxes\":[");
        BoxList boxes=new BoxList();
        world.visit((x,y,z,material)->{
            // Hide the distant staging pad unless this trajectory actually reaches it.
            if (y==199 && low>201) return;
            boxes.clear();
            world.boxes(x,y,z,boxes);
            if (boxes.size()==0) {
                double top=material.liquid() ? world.fluidTop(x,y,z,material) : y+1;
                boxes.add(x,y,z,x+1,top,z+1);
            }
            for (int i=0;i<boxes.size();i++) {
                if (data.charAt(data.length()-1)==']') data.append(',');
                data.append('[');
                for (int n=0;n<6;n++) {
                    int origin=switch (n%3) { case 0 -> X; case 1 -> Y; default -> Z; };
                    data.append(boxes.get(i,n)-origin).append(',');
                }
                data.append('"').append(material).append("\"]");
            }
        });
        data.append("]}");
        Files.writeString(folder.resolve(String.format(Locale.ROOT,"%03d-%s.json",number,name)),
                data,StandardOpenOption.CREATE_NEW);
    }
}
