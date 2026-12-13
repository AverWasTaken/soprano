/*
 * Scripted input and block placements only. The client and the fast simulator
 * each execute these instructions independently.
 */
package baritone.pathing.neural;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.IntFunction;
import static baritone.pathing.neural.Material.*;

public final class Trials {
    // Replay at the same world coordinates. Tiny rounding differences in the
    // angle between the requested and realized motion can flip a graze flag.
    public static final int X = 312, Y = 240, Z = 306;
    public enum Loadout {
        NORMAL, HUNGRY, BLIND, SPEED_II, SLOWNESS, JUMP_II, SLOW_FALL, LEVITATE, USE_ITEM,
        SWIFT_SNEAK_III, SOUL_SPEED_III, DEPTH_STRIDER_III, DOLPHIN, LEATHER, WEAVING,
        HIGH_STEP, LOW_GRAVITY, LOW_DRAG, HIGH_BOUNCE, JUMP_I
    }

    @FunctionalInterface
    public interface Place {
        void put(int x, int y, int z, Material block, int fluid);
        default void put(int x, int y, int z, Material block) { put(x,y,z,block,0); }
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
                        int ticks, IntFunction<Keys> keys, double initialVx, double initialVz) {
        public Trial(String name, Terrain terrain, Loadout kit, double x, double y, double z,
                     int ticks, IntFunction<Keys> keys) {
            this(name,terrain,kit,x,y,z,ticks,keys,0,0);
        }
        public boolean grounded() { return y <= 0; }
        public double initialVy() { return grounded() ? -0.08 * 0.98f : 0; }
    }

    // Measured on the last ice turn. Translate the goal to (0.5,0,2.5)
    // and preserve the player's horizontal momentum at the rejected input.
    record IceStart(String name, int half, double x, double z, double vx, double vz, float yaw) {
        Terrain floor() {
            return p -> p.fill(-half,-1,-2,half,-1,2,BLUE_ICE);
        }

        Trial trial(String input, IntFunction<Keys> keys) {
            return new Trial("ice-stop-"+name+"-"+input,floor(),Loadout.NORMAL,x,0,z,64,keys,vx,vz);
        }
    }

    static final List<IceStart> ICE_STOPS = List.of(
            new IceStart("distilled",2,-0.0301108735492,0.81560729033015,0.07922175243920841,0.18502114927864205,-15.94f),
            new IceStart("medium",1,0.3401982932109,1.0265181304757,0.019407471811406653,0.1901500567097984,-6.61f),
            new IceStart("baseline",1,0.44886560876245,0.825202767348,0.0017521258657967984,0.20709017491924395,-1.78f),
            new IceStart("direct",2,-0.1221291380573,0.62851764382185,0.0960750336121123,0.2258838510363518,-17.38f));

    // On a second Baseline approach a straight brake stopped on the adjacent block.
    static final IceStart OFFSET = new IceStart("offset",1,-0.0139861023567,0.0305100572194,
            -0.0016224715992270568,0.2660608841050081,-15.26f);
    static final Terrain ROOF_ICE = p -> {
        p.fill(-1,-1,-6,1,-1,2,BLUE_ICE);
        p.fill(-1,2,-6,1,2,2,STONE);
    };

    static Trial roofApproach(String name, IntFunction<Keys> input) {
        return new Trial("ice-stop-roof-"+name,ROOF_ICE,Loadout.NORMAL,-0.5628024055684,0,-4.4601561610884,
                64,input,0.023320279911416535,0.7215820872632152);
    }

    // Stone to blue ice, client tick 3783. The feet have reached the last
    // block but there is another block of ice beyond the goal.
    static Trial slowApproach(String name, IntFunction<Keys> input) {
        return new Trial("ice-stop-runout-"+name,p -> p.fill(-1,-1,-1,1,-1,6,BLUE_ICE),
                Loadout.NORMAL,0.4783294990568,0,2.7374455333248,64,input,2.805508185591332E-4,0.029878712694568283);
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

    static final String THIN_MARKER = ", thin=true";
    static final String GROUND_MARKER = ", ground=true";
    static final String TURN_MARKER = ", turns=true";
    static final String STRAFE_MARKER = ", strafe=true";

    public static List<Trial> all() {
        return all(true, true, true, true);
    }

    static List<Trial> all(boolean includeThin, boolean includeGround, boolean includeTurns, boolean includeStrafe) {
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
        list.add(ground("tunnel-jumps",p -> {
            FLOOR.build(p);
            p.fill(-1,2,3,1,2,7,STONE);
            p.fill(-1,3,8,1,3,18,STONE);
        }, NORMAL, t -> run(t%3==1)));
        list.add(ground("slime-run-jump",lane(SLIME),NORMAL,
                t -> t%15==11 ? sneak() : run(t%15==0)));
        list.add(ground("ice-brake",lane(BLUE_ICE),NORMAL,
                t -> t<23 ? run(t==6) : t<30 ? new Keys(-1,0,false,false,false,0,0) : Keys.NONE));
        list.add(ground("three-gap",p -> {
            FLOOR.build(p);
            p.fill(-1,-1,6,1,-1,8,AIR);
        }, NORMAL, t -> run(t==20)));
        // Broader motion scripts are generated independently of the simulator
        // and policy. Keep these seeds fixed to make client captures comparable.
        for (int i=0; i<126; i++) list.add(mixed(i));

        // Enter still water at a run, swim under a lintel, surface and
        // clamber onto the bank. Test both wading and deep water.
        for (Loadout kit : new Loadout[]{NORMAL,Loadout.DEPTH_STRIDER_III,Loadout.DOLPHIN}) {
            for (int depth=1; depth<=3; depth++) {
                int d = depth;
                list.add(new Trial("bank-"+kit.name()+"-"+d, p -> {
                    p.fill(-2,-1,-3,2,-1,27,STONE);
                    p.fill(-2,-d-1,3,2,-d-1,10,STONE);
                    p.fill(-2,-d,3,2,-1,10,WATER);
                    p.fill(-2,1,6,2,1,7,STONE);
                    p.fill(-2,-1,11,2,-1,14,SLAB);
                },kit,0.5,0,0.5,126,t -> new Keys(t<110 ? 1 : 0,0,
                        t>35 && t<86,t<83,t>=12 && t<25,0,t<29 ? 35 : -20)));
            }
        }
        for (Loadout kit : new Loadout[]{NORMAL,Loadout.JUMP_II,Loadout.SPEED_II,Loadout.SLOWNESS,
                Loadout.SLOW_FALL,Loadout.SWIFT_SNEAK_III,Loadout.USE_ITEM}) {
            list.add(new Trial("chamber-"+kit.name(), p -> {
                p.fill(-4,-1,-3,4,-1,30,STONE);
                p.fill(-4,-1,3,4,-1,6,ICE);
                p.fill(-4,2,1,4,2,6,STONE);
                p.fill(-4,0,9,4,0,10,SLAB);
                p.fill(-4,-1,11,4,-1,16,SLIME);
                p.fill(-4,3,14,4,3,19,STONE);
                p.fill(-4,-1,17,4,-1,22,BLUE_ICE);
                p.fill(-4,0,24,4,3,24,STONE);
            },kit,0.5,0,0.5,110,t -> new Keys(t<92 ? 1 : -1,t>=20 && t<26 ? 1 : 0,
                    t%6==1,t<85,t>=53 && t<=57,t>=25 && t<42 ? 12 : 0,0)));
        }
        currents(list);
        for (IceStart start : ICE_STOPS) {
            // Compare the same first input boundary, independent of how
            // the planner happens to approach the corner on a fresh run.
            float yaw=(float)Math.toDegrees(Math.atan2(-start.vx,start.vz));
            Keys brake = new Keys(-1,0,false,false,false,yaw,0);
            Keys forward = new Keys(1,0,false,true,false,start.yaw,0);
            list.add(start.trial("coast", t -> Keys.NONE));
            list.add(start.trial("brake", t -> t==0 ? brake : Keys.NONE));
            list.add(start.trial("press", t -> t<5 ? forward : Keys.NONE));
        }
        float bearing=(float)Math.toDegrees(Math.atan2(-OFFSET.vx,OFFSET.vz));
        Keys back=new Keys(-1,0,false,false,false,bearing,0);
        Keys align=new Keys(1,0,false,true,false,-107.01516f,0);
        Keys forward=new Keys(1,0,false,true,false,OFFSET.yaw,0);
        list.add(OFFSET.trial("coast", t -> Keys.NONE));
        list.add(OFFSET.trial("brake", t -> t==0 ? back : Keys.NONE));
        list.add(OFFSET.trial("align", t -> t==0 ? align : Keys.NONE));
        list.add(OFFSET.trial("press", t -> t<5 ? forward : Keys.NONE));
        Keys roofAlign=new Keys(1,0,false,true,false,-105.342f,0);
        Keys roofBack=new Keys(-1,0,false,false,false,-1.851f,0);
        list.add(roofApproach("coast", t -> Keys.NONE));
        list.add(roofApproach("brake", t -> t==0 ? roofBack : Keys.NONE));
        list.add(roofApproach("align", t -> t==0 ? roofAlign : Keys.NONE));
        list.add(roofApproach("twice", t -> t<2 ? roofAlign : Keys.NONE));
        list.add(roofApproach("press", t -> t<5 ? run(false) : Keys.NONE));
        list.add(slowApproach("coast", t -> Keys.NONE));
        float drift=(float)Math.toDegrees(Math.atan2(-2.805508185591332E-4,0.029878712694568283));
        list.add(slowApproach("brake", t -> t==0 ? new Keys(-1,0,false,false,false,drift,0) : Keys.NONE));
        if (includeThin) thin(list);
        if (includeGround) groundSurfaces(list);
        if (includeTurns) iceTurns(list);
        if (includeStrafe) strafeRise(list);
        return List.copyOf(list);
    }

    // Freeze the actual key sequences used to test the direction of the
    // sprint impulse. No controller, simulation or predicted state is needed
    // to drive these trials in the Minecraft client.
    private static void iceTurns(List<Trial> trials) {
        for (Material surface:new Material[]{ICE,PACKED_ICE,BLUE_ICE}) {
            Terrain slope=p -> {
                p.fill(-2,-1,-3,2,-1,0,surface);
                p.fill(-2,-1,1,2,0,9,STONE);
            };
            String prefix="ice-rise-"+surface.name().toLowerCase(java.util.Locale.ROOT)+"-";
            for (int action=0;action<3;action++) {
                String name=switch (action) { case 0 -> "press"; case 1 -> "back"; default -> "turn"; };
                Keys takeoff=switch (action) {
                    case 0 -> run(true);
                    case 1 -> new Keys(-1,0,true,false,false,0,0);
                    default -> new Keys(1,0,true,true,false,180,0);
                };
                trials.add(new Trial(prefix+name,slope,NORMAL,.5,0,.31,24,
                        t -> t==0 ? takeoff : t<9 ? run(false) : Keys.NONE,0,.285));
            }
            for (int sign:new int[]{-1,1}) {
                Keys takeoff=new Keys(1,0,true,true,false,150*sign,0);
                Keys correct=new Keys(1,0,false,true,false,-47*sign,0);
                trials.add(new Trial(prefix+(sign<0 ? "right":"left"),slope,NORMAL,.5+.08*sign,0,.35,
                        24,t -> t==0 ? takeoff : t<9 ? correct : Keys.NONE,0,.238));
            }
            trials.add(new Trial(prefix+"speed",slope,Loadout.SPEED_II,.5,0,.31,24,
                    t -> t==0 ? new Keys(1,0,true,true,false,180,0) : t<9 ? run(false) : Keys.NONE,0,.305));
        }
    }

    // Fixed digital controls for a last-moment strafe on a rise. These
    // use the same real player and surface on both sides of each mirror.
    private static void strafeRise(List<Trial> trials) {
        for (Material surface:new Material[]{STONE,ICE,PACKED_ICE,BLUE_ICE}) {
            Terrain hill=p -> {
                p.fill(-2,-1,-3,2,-1,0,surface);
                p.fill(-2,-1,1,2,0,9,STONE);
            };
            String name="rise-strafe-"+surface.name().toLowerCase(java.util.Locale.ROOT);
            boolean dry=surface==STONE;
            for (int sign:new int[]{-1,1}) {
                String side=sign==1?"-left":"-right";
                Keys takeoff=new Keys(1,sign,true,true,false,(dry?-128:-143)*sign,0);
                Keys air=new Keys(1,0,false,true,false,(dry?42:47)*sign,0);
                trials.add(new Trial(name+side,hill,NORMAL,.5,0,dry?.63:.41,24,
                        t -> t==0 ? takeoff : t<9 ? air : Keys.NONE,0,dry?.23:.208));
                Keys back=new Keys(-1,0,true,false,false,0,0);
                Keys brake=new Keys(1,sign,false,true,false,-125*sign,0);
                trials.add(new Trial(name+"-back"+side,hill,NORMAL,.5,0,dry?.61:.4,24,
                        t -> t==0 ? back : t==1 ? brake : t<9 ? run(false) : Keys.NONE,0,dry?.165:.185));
            }
        }
    }

    private static void groundSurfaces(List<Trial> trials) {
        for (Material surface : new Material[]{DIRT_PATH,FARMLAND,CARPET}) {
            String prefix = "ground-" + surface.name().toLowerCase(java.util.Locale.ROOT) + "-";
            boolean carpet = surface == CARPET;
            trials.add(ground(prefix+"cross",p -> {
                FLOOR.build(p);
                int y = carpet ? 0 : -1;
                p.fill(-1,y,3,1,y,6,surface);
            },NORMAL,RUN));
            // Keep grounded starts at y <= 0, with stone below the carpet.
            double top = carpet ? -15.0/16 : -1.0/16;
            Terrain pad = p -> {
                p.fill(-1,-2,-1,1,-2,2,STONE);
                p.fill(-1,-1,-1,1,-1,2,surface);
            };
            trials.add(new Trial(prefix+"jump",p -> {
                pad.build(p);
                p.fill(-1,-2,5,1,-2,12,STONE);
                p.fill(-1,-1,5,1,-1,12,surface);
            },NORMAL,0.5,top,0.5,36,HOP));
            trials.add(new Trial(prefix+"sneak",pad,NORMAL,0.5,top,2.5,24,t -> sneak()));
            if (!carpet) {
                // A 9/16 rise from the recessed surface is within the normal step height.
                trials.add(new Trial(prefix+"slab",p -> {
                    pad.build(p);
                    p.fill(-1,-1,3,1,-1,12,STONE);
                    p.fill(-1,0,3,1,0,12,SLAB);
                },NORMAL,0.5,top,0.5,36,RUN));
            }
        }
        // Five layers step up. Six or more should stop the runner until the jump.
        IntFunction<Keys> lateJump = t -> t < 32 ? run(t == 18) : Keys.NONE;
        for (int layers=1; layers<=8; layers++) {
            Material snow = Material.snow(layers);
            trials.add(ground("ground-snow-"+layers,p -> {
                FLOOR.build(p);
                p.fill(-1,0,3,1,0,6,snow);
            },NORMAL,layers <= 5 ? RUN : lateJump));
        }
        // Eight layers have a full support face. Only a joined arm can touch x=0.97.
        trials.add(new Trial("ground-snow-fence",p -> {
            p.fill(1,-1,-1,1,-1,8,STONE);
            p.put(1,-2,3,STONE);
            p.put(1,-1,3,SNOW_8);
            p.put(0,-1,3,FENCE);
        },NORMAL,0.97,0,0.5,28,t -> t<20 ? new Keys(1,0,false,false,false,0,0) : Keys.NONE));
    }

    private static void thin(List<Trial> trials) {
        Keys walk = new Keys(1,0,false,false,false,0,0);
        Keys left = new Keys(0,1,false,false,false,0,0);
        Keys brake = new Keys(-1,0,false,false,false,0,0);
        Keys edge = new Keys(0,1,false,false,true,0,0);
        for (Material type : new Material[]{FENCE,WALL,PANE}) {
            String prefix = "thin-" + type.name().toLowerCase(java.util.Locale.ROOT) + "-";
            // Ground starts must have y <= 0. Put tall blocks one cell lower.
            int base = type == PANE ? -1 : -2;
            double top = type == PANE ? 0 : -0.5;
            Terrain post = p -> p.put(0,base,0,type);
            trials.add(new Trial(prefix+"walk",p -> p.fill(0,base,0,0,base,6,type),
                    NORMAL,0.5,top,0.5,36,t -> t<24 ? walk : Keys.NONE));
            trials.add(new Trial(prefix+"sneak",post,NORMAL,0.5,top,0.5,24,t -> sneak()));
            trials.add(new Trial(prefix+"jump",p -> {
                post.build(p);
                p.put(0,base,3,type);
            },NORMAL,0.5,top,0.65,32,t -> t<12 ? run(t==0) : t==12 ? brake : Keys.NONE));
            // Fall across the post with sideways momentum, then sneak toward its far edge.
            trials.add(new Trial(prefix+"lateral",post,NORMAL,-1,top+2,0.5,30,
                    t -> t<8 ? Keys.NONE : edge,0.245,0));
            trials.add(new Trial(prefix+"corner",p -> {
                p.fill(0,base,0,0,base,3,type);
                p.fill(1,base,3,5,base,3,type);
            },NORMAL,0.5,top,0.5,42,t -> t<14 ? walk : t<30 ? left : Keys.NONE));
            trials.add(new Trial(prefix+"side",p -> {
                p.fill(-1,-1,-1,1,-1,5,STONE);
                p.fill(-1,0,3,1,0,3,type);
            },NORMAL,0.5,0,0.5,24,RUN));
        }
        // Only the arm joined to the stone ledge reaches the player's hitbox.
        trials.add(new Trial("thin-fence-stone-step",p -> {
            p.fill(1,-1,-1,1,-1,8,STONE);
            p.put(0,-1,3,FENCE);
        },NORMAL,0.97,0,0.5,28,t -> t<20 ? walk : Keys.NONE));
        trials.add(new Trial("thin-fence-jump-blocked",p -> {
            p.fill(-1,-1,-1,1,-1,7,STONE);
            p.put(0,0,4,FENCE);
        },NORMAL,0.5,0,0.5,30,HOP));
    }

    private static void currents(List<Trial> trials) {
        // Freeze one tick's fluid levels while sampling player movement.
        // Test both axes, both directions, different depths and gear.
        for (Material fluid : new Material[]{WATER,LAVA}) {
            for (int sign : new int[]{-1,1}) {
                Terrain slope = p -> {
                    FLOOR.build(p);
                    for (int x=-2;x<=2;x++) for (int z=-3;z<=26;z++) {
                        p.put(x,0,z,fluid,Math.max(0,Math.min(7,3+sign*z)));
                    }
                };
                trials.add(ground("stream-"+fluid+"-"+sign,slope,NORMAL,t -> t<20 ? Keys.NONE : run(false)));
            }
            for (int depth : new int[]{1,3}) {
                Terrain cross = p -> {
                    p.fill(-7,-1,-3,7,-1,27,STONE);
                    for (int x=-7;x<=7;x++) for (int z=-3;z<=27;z++) {
                        for (int y=0;y<depth;y++) p.put(x,y,z,fluid,Math.max(0,Math.min(7,4-x)));
                    }
                };
                trials.add(ground("cross-"+fluid+"-"+depth,cross,NORMAL,t -> t<30 ? run(false) : Keys.NONE));
                if (fluid==WATER) trials.add(ground("cross-boots-"+depth,cross,Loadout.DEPTH_STRIDER_III,HOP));
            }
            trials.add(new Trial("falling-"+fluid, p -> {
                FLOOR.build(p);
                p.fill(1,0,-1,1,12,1,STONE);
                for (int y=0;y<=12;y++) p.put(0,y,0,fluid,8);
            },NORMAL,0.5,7,0.5,50,t -> Keys.NONE));
        }
        for (int column : new int[]{MotionWorld.BUBBLE_UP,MotionWorld.BUBBLE_DOWN}) {
            Terrain lift = p -> {
                FLOOR.build(p);
                for (int y=0;y<9;y++) p.put(0,y,0,WATER,column);
            };
            trials.add(new Trial("bubble-"+column,lift,NORMAL,0.5,column==MotionWorld.BUBBLE_UP?0:7,
                    0.5,90,t -> Keys.NONE));
            trials.add(new Trial("bubble-exit-"+column,lift,NORMAL,0.5,3,0.5,56,
                    t -> t<6 ? Keys.NONE : run(false)));
        }
    }

    private static Trial mixed(int n) {
        var rng = new SplittableRandom(2604000+n);
        Loadout[] kits={NORMAL,Loadout.SPEED_II,Loadout.JUMP_II,Loadout.SWIFT_SNEAK_III,Loadout.LOW_DRAG,
                Loadout.SLOW_FALL,Loadout.HIGH_STEP,Loadout.SLOWNESS,Loadout.HUNGRY};
        Terrain arena = p -> {
            Material[] cells={STONE,STONE,STONE,ICE,BLUE_ICE,SLAB,SLIME,SOUL_SAND,PACKED_ICE,HONEY};
            var terrain = new SplittableRandom(372004+n);
            for (int x=-8;x<=8;x++) for (int z=-7;z<=14;z++) {
                if (x==-8 || x==8 || z==-7 || z==14) p.fill(x,-1,z,x,6,z,STONE);
                else if (Math.abs(x)+Math.abs(z)<3) p.put(x,-1,z,STONE);
                else {
                    p.put(x,-1,z,cells[terrain.nextInt(cells.length)]);
                    switch (terrain.nextInt(16)) {
                        case 0 -> p.put(x,0,z,SLAB);
                        case 1 -> p.put(x,0,z,STONE);
                        case 2 -> p.put(x,0,z,STAIRS);
                        case 3 -> p.put(x,2,z,STONE);
                        case 4 -> p.put(x,3,z,STONE);
                    }
                }
            }
        };
        Keys[] keys=new Keys[160];
        double yaw=rng.nextDouble(-15,15);
        for (int t=0;t<keys.length;) {
            int duration = rng.nextInt(3,13);
            int forward=rng.nextInt(9)==0 ? -1 : 1, left=rng.nextInt(3)==0 ? rng.nextBoolean() ? 1 : -1 : 0;
            boolean crouch=rng.nextInt(8)==0, jump=rng.nextInt(3)==0, sprint=!crouch && rng.nextInt(6)!=0;
            yaw+=rng.nextDouble(-55,55);
            double change=rng.nextDouble(-6,6);
            for (int i=0;i<duration && t<keys.length;i++) {
                keys[t++]=new Keys(forward,left,jump && i<3,sprint,crouch,(float)(yaw+=change),0);
            }
        }
        return new Trial("mixed-"+n,arena,kits[n%kits.length],0.5,0,0.5,keys.length,i->keys[i]);
    }
}
