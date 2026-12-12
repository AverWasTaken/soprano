/*
 * Scripted input and block placements only. The client and the fast simulator
 * each execute these instructions independently.
 */
package baritone.pathing.neural;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import static baritone.pathing.neural.Material.*;

public final class Trials {
    // Replay at the same world coordinates. Tiny rounding differences in the
    // angle between the requested and realized motion can flip a graze flag.
    public static final int X = 312, Y = 240, Z = 306;
    public enum Loadout {
        NORMAL, HUNGRY, BLIND, SPEED_II, SLOWNESS, JUMP_II, SLOW_FALL, LEVITATE, USE_ITEM,
        SWIFT_SNEAK_III, SOUL_SPEED_III, DEPTH_STRIDER_III, DOLPHIN, LEATHER, WEAVING,
        HIGH_STEP, LOW_GRAVITY, LOW_DRAG, HIGH_BOUNCE
    }

    @FunctionalInterface
    public interface Place {
        void put(int x, int y, int z, Material block);
        default void fill(int x0, int y0, int z0, int x1, int y1, int z1, Material block) {
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) put(x, y, z, block);
                }
            }
        }
    }

    @FunctionalInterface
    public interface Terrain {
        void build(Place p);
    }

    public record Trial(String name, Terrain terrain, Loadout kit, double x, double y, double z,
                        int ticks, IntFunction<Keys> keys) {
        public boolean grounded() { return y <= 0; }
        public double initialVy() { return grounded() ? -0.08 * 0.98f : 0; }
    }

    private static Keys run(boolean jump) {
        return new Keys(1, 0, jump, true, false, 0, 0);
    }

    private static Keys sneak() {
        return new Keys(1, 0, false, false, true, 0, 0);
    }

    private static final Loadout NORMAL = Loadout.NORMAL;
    private static final IntFunction<Keys> RUN = t -> t < 32 ? run(false) : Keys.NONE;
    private static final IntFunction<Keys> HOP = t -> t < 32 ? run(t == 7) : Keys.NONE;
    private static final Terrain FLOOR = lane(STONE);

    private static Terrain lane(Material material) {
        return p -> p.fill(-2, -1, -3, 2, -1, 29, material);
    }

    private static Trial ground(String name, Terrain terrain, Loadout kit, IntFunction<Keys> keys) {
        return new Trial(name, terrain, kit, 0.5, 0, 0.5, 50, keys);
    }

    public static List<Trial> all() {
        List<Trial> list = new ArrayList<>();
        list.add(ground("walk-stop", FLOOR, NORMAL, t -> t < 23 ? new Keys(1,0,false,false,false,0,0) : Keys.NONE));
        list.add(ground("sprint-stop", FLOOR, NORMAL, RUN));
        list.add(ground("sprint-jump", FLOOR, NORMAL, HOP));
        list.add(ground("held-jump", FLOOR, NORMAL, t -> run(true)));
        list.add(ground("double-tap", FLOOR, NORMAL, t -> new Keys(t == 3 ? 0 : 1,0,false,false,false,0,0)));
        list.add(ground("diagonal", FLOOR, NORMAL, t -> new Keys(1, -1, t == 8, true, false, -45, 0)));
        list.add(ground("turn", p -> p.fill(-12,-1,-4,12,-1,15,STONE), NORMAL,
                t -> new Keys(1, t >= 17 && t < 22 ? 1 : 0, false, true, false, 7.25f + t * 3.375f, 0)));
        list.add(ground("wall", p -> { FLOOR.build(p); p.fill(-2,0,4,2,3,4,STONE); }, NORMAL, RUN));
        list.add(ground("glance", p -> { FLOOR.build(p); p.fill(1,0,1,1,2,20,STONE); }, NORMAL,
                t -> new Keys(1,0,false,true,false,-6,0)));
        list.add(ground("ceiling", p -> { FLOOR.build(p); p.fill(-1,2,1,1,2,12,STONE); }, NORMAL, HOP));
        list.add(ground("sneak-edge", p -> p.fill(-1,-1,-1,1,-1,2,STONE), NORMAL, t -> sneak()));
        list.add(ground("sneak-release", FLOOR, NORMAL, t -> t < 18 ? sneak() : run(false)));
        list.add(ground("slab-up", p -> { FLOOR.build(p); p.fill(-1,0,3,1,0,15,SLAB); }, NORMAL, RUN));
        list.add(ground("lower-slab", p -> { FLOOR.build(p); p.fill(-1,-1,3,1,-1,15,SLAB); }, NORMAL, RUN));
        list.add(ground("stairs", p -> {
            FLOOR.build(p);
            for (int i = 0; i < 4; i++) p.fill(-1,i,i+3,1,i,i+3,STAIRS);
            p.fill(-1,3,7,1,3,17,STONE);
        }, NORMAL, RUN));
        list.add(ground("one-up", p -> { FLOOR.build(p); p.fill(-1,0,4,1,0,15,STONE); }, NORMAL, HOP));
        list.add(ground("walk-off", p -> { FLOOR.build(p); p.fill(-1,-1,3,1,-1,19,AIR); p.fill(-1,-3,3,1,-3,19,STONE); }, NORMAL, RUN));
        list.add(ground("jump-gap", p -> { FLOOR.build(p); p.fill(-1,-1,3,1,-1,4,AIR); }, NORMAL, HOP));
        for (Material m : new Material[] {ICE, PACKED_ICE, BLUE_ICE, SLIME}) {
            list.add(ground(m.name().toLowerCase(java.util.Locale.ROOT), lane(m), NORMAL, RUN));
        }
        list.add(ground("ice-transition", p -> { FLOOR.build(p); p.fill(-1,-1,2,1,-1,7,BLUE_ICE); }, NORMAL, HOP));
        list.add(new Trial("slime-drop", lane(SLIME), NORMAL, 0.5, 4, 0.5, 50, t -> Keys.NONE));
        list.add(new Trial("slime-sneak", lane(SLIME), NORMAL, 0.5, 4, 0.5, 35, t -> sneak()));
        list.add(new Trial("honey", lane(HONEY), NORMAL, 0.5, -0.0625, 0.5, 46, HOP));
        list.add(new Trial("honey-slide", p -> { FLOOR.build(p); p.fill(1,0,-1,1,5,1,HONEY); },
                NORMAL, 0.7625 - 0.000001, 5, 0.5, 52, t -> Keys.NONE));
        list.add(new Trial("soul-sand", lane(SOUL_SAND), NORMAL, 0.5, -0.125, 0.5, 50, HOP));
        list.add(new Trial("soul-speed-iii", lane(SOUL_SAND), Loadout.SOUL_SPEED_III, 0.5, -0.125, 0.5, 50, RUN));
        for (Loadout kit : new Loadout[] {Loadout.SPEED_II, Loadout.SLOWNESS, Loadout.HUNGRY, Loadout.BLIND,
                Loadout.JUMP_II, Loadout.SLOW_FALL, Loadout.LEVITATE, Loadout.LOW_GRAVITY, Loadout.LOW_DRAG,
                Loadout.HIGH_BOUNCE, Loadout.USE_ITEM}) {
            list.add(ground(kit.name().toLowerCase(java.util.Locale.ROOT), FLOOR, kit, HOP));
        }
        list.add(ground("swift-sneak-iii", FLOOR, Loadout.SWIFT_SNEAK_III, t -> sneak()));
        list.add(ground("high-step", p -> { FLOOR.build(p); p.fill(-1,0,3,1,0,19,STONE); }, Loadout.HIGH_STEP, RUN));
        for (Loadout kit : new Loadout[] {NORMAL, Loadout.WEAVING}) {
            list.add(ground(kit == NORMAL ? "web" : "web-weaving",
                    p -> { FLOOR.build(p); p.fill(-1,0,2,1,1,3,COBWEB); }, kit, RUN));
        }
        list.add(ground("berry", p -> { FLOOR.build(p); p.fill(-1,0,2,1,0,3,BERRY); }, NORMAL, RUN));
        list.add(ground("ladder", p -> {
            FLOOR.build(p); p.fill(0,0,3,0,9,3,STONE); p.fill(0,0,2,0,9,2,LADDER);
        }, NORMAL, t -> t < 24 ? run(false) : t < 36 ? Keys.NONE : new Keys(0,0,false,false,true,0,0)));
        list.add(ground("ladder-jump", p -> {
            FLOOR.build(p); p.fill(0,0,1,0,10,1,STONE); p.fill(0,0,0,0,10,0,LADDER);
        }, NORMAL, t -> new Keys(0,0,t < 24,false,false,0,0)));
        list.add(ground("wade", p -> { FLOOR.build(p); p.fill(-2,0,1,2,0,14,WATER); }, NORMAL, RUN));
        Terrain tank = p -> { FLOOR.build(p); p.fill(-2,0,-3,2,4,23,WATER); };
        for (Loadout kit : new Loadout[] {NORMAL, Loadout.DEPTH_STRIDER_III, Loadout.DOLPHIN}) {
            list.add(ground(kit == NORMAL ? "swim" : kit == Loadout.DOLPHIN ? "dolphin" : "depth-strider-iii",
                    tank, kit, t -> new Keys(1,0,t >= 6 && t < 16,true,t >= 31,t < 20 ? 0 : 7,t < 24 ? -22 : 28)));
        }
        list.add(ground("water-jump", tank, NORMAL, t -> new Keys(1,0,t < 20,false,t > 35,0,0)));
        list.add(ground("lava", p -> { FLOOR.build(p); p.fill(-2,0,-3,2,2,14,LAVA); }, NORMAL,
                t -> new Keys(1,0,t < 22,false,false,0,0)));
        list.add(ground("powder", p -> { FLOOR.build(p); p.fill(-1,0,2,1,0,4,POWDER_SNOW); }, NORMAL, RUN));
        list.add(ground("leather-boots", p -> { FLOOR.build(p); p.fill(-1,-1,2,1,-1,14,POWDER_SNOW); }, Loadout.LEATHER, RUN));
        return List.copyOf(list);
    }
}
