/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static baritone.pathing.neural.Material.*;
import static baritone.pathing.neural.Trials.Loadout.*;

/** A flying finish isolates speed from stopping accuracy. All trials start from rest. */
final class Pace {
    private enum Strategy { RUN, HOLD_JUMP, JUMP_ON_LANDING, MODEL }

    private static final int DISTANCE = 64;

    public static void main(String[] args) throws IOException {
        System.out.println("course\tcontroller\tticks\tblocks_per_second\tjumps\tsprint_ticks");
        for (Strategy s : Strategy.values()) {
            if (s != Strategy.MODEL) run(s, s.name(), null);
        }
        for (String arg : args) {
            Path path = Path.of(arg);
            try (InputStream in = Files.newInputStream(path)) {
                run(Strategy.MODEL, path.getFileName().toString(), CadenceModel.read(in).new Session());
            }
        }
    }

    private static void run(Strategy strategy, String label, CadenceModel.Session model) {
        for (String course : new String[]{"STONE","SPEED_II","SLOWNESS","JUMP_II","SLOW_FALL",
                "TUNNEL","PACKED_ICE","BLUE_ICE","SOUL_SPEED_III","HUNGRY"}) {
            Guide guide = new Guide(81);
            GridWorld world = new GridWorld(-4,-2,-4,9,8,86);
            Body b = new Body();
            b.x = b.z = 0.5;
            b.ground = b.vertical = true;
            b.vy = -b.gravity * b.airDrag(0.98f);
            Loadouts.apply(b, switch (course) {
                case "TUNNEL","STONE","PACKED_ICE","BLUE_ICE" -> NORMAL;
                default -> Trials.Loadout.valueOf(course);
            });
            Material ground = switch (course) {
                case "PACKED_ICE" -> PACKED_ICE;
                case "BLUE_ICE" -> BLUE_ICE;
                case "SOUL_SPEED_III" -> SOUL_SOIL;
                default -> STONE;
            };
            guide.start(b.x,b.y,b.z);
            for (int z=-4; z<=80; z++) {
                for (int x=-4; x<=4; x++) {
                    world.put(x,-1,z,ground);
                    if (course.equals("TUNNEL")) world.put(x,2,z,STONE);
                }
                if (z>0) guide.add(0.5,0,z+0.5);
            }
            MotionSim sim = new MotionSim(world);
            sim.reset(b);
            Frame frame = new Frame();
            int ticks = 0, jumps = 0, sprint = 0;
            while (b.z < DISTANCE+0.5 && ticks<600 && Math.abs(b.x-0.5)<4.5) {
                Keys input;
                if (strategy == Strategy.MODEL) {
                    guide.update(b,world,frame,false);
                    input = model.choose(frame).keys(frame,b);
                } else {
                    boolean jump = strategy == Strategy.HOLD_JUMP || strategy == Strategy.JUMP_ON_LANDING && b.ground;
                    input = new Keys(1,0,jump,true,false,0,0);
                }
                if (!input.sprint()) b.sprint=false;
                boolean down = b.ground;
                sim.step(input);
                if (down && b.jumpDelay==10) jumps++;
                if (b.sprint) sprint++;
                ticks++;
            }
            boolean crossed = b.z >= DISTANCE+0.5 && Math.abs(b.x-0.5)<4.5;
            System.out.printf(Locale.ROOT, "%s\t%s\t%s\t%.3f\t%d\t%d%n", course, label,
                    crossed ? ticks : "miss", crossed ? DISTANCE*20.0/ticks : 0, jumps, sprint);
        }
    }
}
