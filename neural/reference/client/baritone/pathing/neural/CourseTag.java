package baritone.pathing.neural;

import baritone.api.BaritoneAPI;
import baritone.api.event.events.PathEvent;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Only the disposable loopback lab loads this scripted second player. */
final class CourseTag {
    private enum Stage { SETUP, WAIT, AVOID, FARTHER, RESET, COVER, CHASE, PREP, PURSUE, SPRINT, HUNT }
    private static final Vec3 START=new Vec3(312.5,280,320.5);
    // one big flat floor for every check. the old 27x27 pad left about six blocks
    // to steer in once #run overshot, and past the edge there is only the void
    private static final int X0=280, X1=344, Z0=284, Z1=388;
    // vanilla sprint on flat ground, blocks per tick. a friend holding w and ctrl
    private static final double SPRINT=.2806;
    // survival attack range, eye to hitbox. that is what decides a tag, not feet distance
    private static final double REACH=3;
    // the pursuer waits a moment at 12 blocks (outside keep, nothing should happen),
    // then sprints straight at Dev for 8 seconds. plenty for #run to settle into a pace
    private static final int BEHIND=12, LURK=15, PURSUIT=160, REACT=20;
    // Recorded flat course, steady sprint jump in 26.4, ticks 51 through 62.
    // Replay horizontal displacement and height so reach uses the actual eye.
    private static final double[] JUMP_STEP={.6119,.3595,.3527,.3464,.3407,.3355,.3308,.3265,.3226,.3190,.3158,.3129};
    private static final double[] JUMP_Y={.42,.7532,1.0013,1.1661,1.2492,1.2522,1.1768,1.0244,.7967,.4952,.1213,0};
    private static final int[] KEEPS={8,7,8};
    private static final int JUMP_TRIAL=2;
    private static final int FLAT_HUNT=KEEPS.length, JUMP_HUNT=FLAT_HUNT+1, DROP_HUNT=JUMP_HUNT+1;
    private static final Vec3 FLEE=new Vec3(312.5,280,300.5);
    // terraces for #hunt: top stands at 283, one block down at z 320, two more down at z 334
    private static final Vec3 HUNTER=new Vec3(312.5,283,293.5), QUARRY=new Vec3(312.5,283,300.5);
    private static final double QUARRY_STOP=348.5;
    private static final int HUNT_DELAY=5, CATCH_WINDOW=140;
    // a stop shorter than this is just a path splice. anything longer gets its own line
    private static final int STALL=5, LONG_STALL=20;

    private final Consumer<String> command;
    private final Path console;
    private final BufferedWriter tsv;
    private final List<String> failures=new ArrayList<>();
    private final Map<PathEvent,Integer> stageEvents=new EnumMap<>(PathEvent.class);
    private RemotePlayer other;
    private LocalPlayer dev;
    private Measure measure;
    private Stage stage=Stage.SETUP;
    private int ticks, hidden, trial;
    private boolean warnedWait, warnedSwing;
    private final int previous=BaritoneAPI.getSettings().runDistance.value;
    private final boolean fastBefore=BaritoneAPI.getSettings().fastMode.value;
    private final boolean breakBefore=BaritoneAPI.getSettings().allowBreak.value;
    private final boolean placeBefore=BaritoneAPI.getSettings().allowPlace.value;
    private final boolean sprintBefore=BaritoneAPI.getSettings().allowSprint.value;
    private final int historyBefore=BaritoneAPI.getSettings().maxPathHistoryLength.value;
    private final int cutoffBefore=BaritoneAPI.getSettings().pathHistoryCutoffAmount.value;
    private double quarryFall;

    CourseTag(Path console, Consumer<String> command) throws IOException {
        this.console=console;
        this.command=command;
        tsv=Files.newBufferedWriter(console.getParent().getParent().resolve("tag-ticks.tsv"));
        tsv.write("case\ttick\tmeasured\tx\ty\tz\tother_x\tother_y\tother_z\tseparation\tstep\tground\tsprint\tclear\treach\tswing\n");
        // Rebuild only after the last timed trial. fill caps out at 32768 blocks, so the air goes in bands.
        // course leftovers reach y 289, clear up to 290 so nothing hangs over the run
        StringBuilder cmd=new StringBuilder();
        for (int z=Z0; z<=Z1; z+=27) cmd.append(fill(X0,280,z,X1,290,Math.min(z+26,Z1),"air"));
        cmd.append(fill(X0,279,Z0,X1,279,Z1,"stone"))
                // two high rim, nobody gets to sprint off into the void
                .append(fill(X0,280,Z0,X1,281,Z0,"stone")).append(fill(X0,280,Z1,X1,281,Z1,"stone"))
                .append(fill(X0,280,Z0,X0,281,Z1,"stone")).append(fill(X1,280,Z0,X1,281,Z1,"stone"))
                .append("tp Dev 312.5 280 320.5 0 0\n");
        Files.writeString(console,cmd,StandardOpenOption.APPEND);
    }

    private static String fill(int x0, int y0, int z0, int x1, int y1, int z1, String block) {
        return "fill "+x0+" "+y0+" "+z0+" "+x1+" "+y1+" "+z1+" minecraft:"+block+"\n";
    }

    private static boolean is(Minecraft mc, int x, int y, int z, Block block) {
        return mc.level.getBlockState(new BlockPos(x,y,z)).is(block);
    }

    // client side check, an unloaded chunk reads as void air so it fails the stone probes too
    private static boolean arenaReady(Minecraft mc) {
        for (int z=Z0; z<=Z1; z+=27) if (!is(mc,312,285,Math.min(z+13,Z1-1),Blocks.AIR) || !is(mc,X0+3,281,Math.min(z+13,Z1-1),Blocks.AIR)) return false;
        return is(mc,X0+1,279,Z0+1,Blocks.STONE) && is(mc,X1-1,279,Z1-1,Blocks.STONE)
                && is(mc,X0+1,279,Z1-1,Blocks.STONE) && is(mc,X1-1,279,Z0+1,Blocks.STONE)
                && is(mc,312,281,Z0,Blocks.STONE) && is(mc,312,281,Z1,Blocks.STONE)
                && is(mc,X0,281,336,Blocks.STONE) && is(mc,X1,281,336,Blocks.STONE);
    }

    private static boolean terracesReady(Minecraft mc) {
        return is(mc,312,282,319,Blocks.STONE) && is(mc,312,281,333,Blocks.STONE)
                && is(mc,312,282,320,Blocks.AIR) && is(mc,312,280,334,Blocks.AIR);
    }

    // where the scripted runner stands. its hitbox hangs 0.3 past its feet, same as a real player
    private static double ground(double z) {
        return z-.3<320 ? 283 : z-.3<334 ? 282 : 280;
    }

    private void fail(String why) {
        failures.add(why);
        System.out.println("SOPRANO_TAG check failed stage="+stage+" ticks="+ticks+": "+why);
    }

    private void next(Stage s, LocalPlayer p) {
        System.out.println("SOPRANO_TAG "+stage+" ticks="+ticks+" at="+p.position()
                +" distance="+p.distanceTo(other)+" events="+stageEvents);
        stageEvents.clear();
        ticks=0;
        stage=s;
    }

    private void place(Vec3 pos) {
        place(pos,Vec3.ZERO);
    }

    private void place(Vec3 pos, Vec3 motion) {
        other.setPos(pos);
        other.setOnGround(pos.y<=(stage==Stage.HUNT ? ground(pos.z) : 280)+1e-6);
        // anything that leads the target reads its motion, so give it what a real client would see
        other.setDeltaMovement(motion);
        other.setSprinting(motion.horizontalDistance()>.2);
        if (motion.horizontalDistanceSqr()>1e-6) {
            float yaw=(float) Math.toDegrees(Math.atan2(-motion.x,motion.z));
            other.setYRot(yaw);
            other.setYHeadRot(yaw);
            other.setYBodyRot(yaw);
        }
    }

    // the pursuer has to land a hit, so measure from its eye to Dev's box
    private boolean threatReach(LocalPlayer p) {
        return p.getBoundingBox().distanceToSqr(other.getEyePosition())<=REACH*REACH;
    }

    // and for a catch, from Dev's eye to the runner
    private boolean devReach(LocalPlayer p) {
        return other.getBoundingBox().distanceToSqr(p.getEyePosition())<=REACH*REACH;
    }

    void pathEvent(PathEvent event) {
        stageEvents.merge(event,1,Integer::sum);
        if (measure==null || dev==null) return;
        measure.events.merge(event,1,Integer::sum);
        System.out.println("SOPRANO_TAG_EVENT case="+measure.name+" tick="+ticks+" event="+event
                +" at="+fmt(dev.position())+" separation="+fmt(dev.distanceTo(other)));
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT,"%.2f",v);
    }

    private static String fmt(Vec3 v) {
        return fmt(v.x)+","+fmt(v.y)+","+fmt(v.z);
    }

    // everything both jars get scored on. hard failures in here would hide the
    // second half of the run, so a bad old build just collects failures and keeps going
    private final class Measure {
        final String name;
        final int keep; // 0 for #hunt
        final Map<PathEvent,Integer> events=new EnumMap<>(PathEvent.class);
        int from=-1, hitFrom=-1, measured, reach, lateReach, clear, sprint, swings, still, stalls, longest, caught=-1, stopped=-1;
        double nearest=Double.MAX_VALUE, farthest, end;
        boolean early;
        int inside;
        Vec3 was, stallAt;

        Measure(String name, int keep) {
            this.name=name;
            this.keep=keep;
        }

        void sample(LocalPlayer p, boolean threatInReach) throws IOException {
            Vec3 at=p.position();
            double step=was==null ? 0:Math.hypot(at.x-was.x,at.z-was.z);
            was=at;
            double sep=p.distanceTo(other);
            boolean see=p.hasLineOfSight(other), swing=p.isSwinging();
            boolean on=from>=0 && ticks>=from;
            tsv.write(name+"\t"+ticks+"\t"+(on ? 1:0)+"\t"+at.x+"\t"+at.y+"\t"+at.z+"\t"+other.getX()+"\t"+other.getY()
                    +"\t"+other.getZ()+"\t"+sep+"\t"+step+"\t"+p.onGround()+"\t"+p.isSprinting()+"\t"+see
                    +"\t"+threatInReach+"\t"+swing+"\n");
            if (ticks%10==0) System.out.println("SOPRANO_TAG_SAMPLE case="+name+" tick="+ticks+" measured="+on
                    +" dev="+fmt(at)+" other="+fmt(other.position())+" separation="+fmt(sep)+" step="+fmt(step)
                    +" sprint="+p.isSprinting()+" clear="+see+" reach="+threatInReach);
            // a hit inside the reaction window still counts. the old build gets tagged right there
            if (hitFrom>=0 && ticks>=hitFrom) {
                if (threatInReach) reach++;
                if (swing) swings++;
            }
            if (!on) return;
            measured++;
            if (sep<keep) inside++;
            nearest=Math.min(nearest,sep);
            farthest=Math.max(farthest,sep);
            end=sep;
            if (threatInReach) lateReach++;
            if (see) clear++;
            if (p.isSprinting()) sprint++;
            // Count a stop even when a slow chaser hasn't caught up yet.
            boolean stuck=step<.03 && p.onGround() && (keep>0 || !threatInReach);
            if (stuck) {
                if (still++==0) stallAt=at;
            } else endStall();
        }

        void endStall() {
            if (still>=STALL) {
                stalls++;
                longest=Math.max(longest,still);
                System.out.println("SOPRANO_TAG_STALL case="+name+" tick="+(ticks-still)+" ticks="+still+" at="+fmt(stallAt));
            }
            still=0;
        }

        void report(boolean passed) throws IOException {
            endStall();
            tsv.flush();
            System.out.println("SOPRANO_TAG_CASE case="+name+" result="+(passed ? "pass":"fail")
                    +" keep="+keep+" fastMode="+BaritoneAPI.getSettings().fastMode.value
                    +" measuredFrom="+from+" measuredTicks="+measured+" nearest="+fmt(nearest==Double.MAX_VALUE ? -1:nearest)
                    +" farthest="+fmt(farthest)+" end="+fmt(end)+" reachTicks="+reach+" reachFrom="+hitFrom+" reachAfterReaction="+lateReach+" clearTicks="+clear
                    +" sprintTicks="+sprint+" insideTicks="+inside+" swingTicks="+swings+" stalls="+stalls+" longestStall="+longest
                    +" searches="+events.getOrDefault(PathEvent.CALC_STARTED,0)
                    +" planAhead="+events.getOrDefault(PathEvent.NEXT_SEGMENT_CALC_STARTED,0)
                    +" failedSearches="+events.getOrDefault(PathEvent.CALC_FAILED,0)
                    +" waitedOnNext="+events.getOrDefault(PathEvent.PATH_FINISHED_NEXT_STILL_CALCULATING,0)
                    +" ranEarly="+early+" runnerStopped="+stopped+" caught="+caught+" events="+events);
        }
    }

    boolean advance(Minecraft mc,LocalPlayer p) throws IOException {
        dev=p;
        ticks++;
        switch (stage) {
            case SETUP -> {
                if (ticks>600) throw new IllegalStateException("Tag arena never showed up at "+p.position());
                if (p.position().distanceTo(START)>.08 || !p.onGround() || ticks<12 || !arenaReady(mc)) return false;
                other=new RemotePlayer(mc.level,new GameProfile(UUID.randomUUID(),"CourseRunner")) {
                    @Override public GameType gameMode() { return GameType.SURVIVAL; }
                };
                other.setId(1_800_000_001);
                place(START.add(0,0,6));
                mc.level.addEntity(other);
                var settings=BaritoneAPI.getSettings();
                settings.allowBreak.value=settings.allowPlace.value=settings.fastMode.value=false;
                settings.allowSprint.value=true;
                command.accept("#runDistance 4");
                command.accept("#run");
                next(Stage.WAIT,p);
            }
            case WAIT -> {
                if (p.position().distanceTo(START)>.35 && !warnedWait) {
                    warnedWait=true;
                    fail("Ran from a distant player");
                }
                if (ticks>=20) {
                    place(START.add(0,0,2));
                    next(Stage.AVOID,p);
                }
            }
            case AVOID -> {
                if (p.isSwinging() && !warnedSwing) {
                    warnedSwing=true;
                    fail("Swung during #run");
                }
                boolean settled=p.distanceTo(other)>=4 && p.onGround() && p.getDeltaMovement().horizontalDistance()<.02;
                if (settled || ticks>180) {
                    double d=p.distanceTo(other);
                    if (!settled) fail("Never settled at distance 4, at "+fmt(d));
                    if (d>=8) {
                        fail("Ran too far at distance 4: "+fmt(d));
                        // already past 8, so the live change below would prove nothing.
                        // put the threat back next to Dev on the side it ran from
                        Vec3 away=new Vec3(other.getX()-p.getX(),0,other.getZ()-p.getZ()).normalize();
                        place(new Vec3(p.getX()+away.x*2,280,p.getZ()+away.z*2));
                    }
                    command.accept("#runDistance 8");
                    if (BaritoneAPI.getSettings().runDistance.value!=8) fail("Distance ignored");
                    next(Stage.FARTHER,p);
                }
            }
            case FARTHER -> {
                boolean far=p.distanceTo(other)>=8 && p.onGround();
                if (far || ticks>180) {
                    if (!far) fail("Never reached 8 after the live change, at "+fmt(p.distanceTo(other)));
                    command.accept("#stop");
                    command.accept("#runDistance "+previous);
                    place(START.add(0,0,2));
                    Files.writeString(console,"fill 311 280 321 313 284 321 minecraft:bedrock\n"
                            +"tp Dev 312.5 280 320.5 0 0\n",StandardOpenOption.APPEND);
                    next(Stage.RESET,p);
                }
            }
            case RESET -> {
                if (ticks>180) {
                    fail("Never got back behind the wall, at "+p.position());
                    toArena(p);
                    return false;
                }
                if (ticks<12 || p.position().distanceTo(START)>.1 || !p.onGround()
                        || !mc.level.getBlockState(new BlockPos(312,281,321)).is(Blocks.BEDROCK)) return false;
                if (p.hasLineOfSight(other)) fail("Missing cover");
                command.accept("#hunt");
                next(Stage.COVER,p);
            }
            case COVER -> {
                if (!p.hasLineOfSight(other)) {
                    hidden++;
                    if (p.isSwinging()) fail("Swung through cover");
                }
                if (ticks>=8) {
                    if (hidden<3) fail("Too little time behind cover");
                    place(START.add(-5,0,8));
                    next(Stage.CHASE,p);
                }
            }
            case CHASE -> {
                // Cross the original path. Staying on the old goal sends Dev the wrong way.
                if (ticks<=40) place(START.add(-5+ticks*.25,0,8),ticks<40 ? new Vec3(.25,0,0):Vec3.ZERO);
                if (ticks>=35 && p.distanceTo(other)<3.5 && p.hasLineOfSight(other) && p.isSwinging()) {
                    System.out.println("SOPRANO_TAG chase caught hidden="+hidden+" chaseTicks="+ticks+" distance="+p.distanceTo(other));
                    toArena(p);
                } else if (ticks>180) {
                    fail("Chase never landed a swing, distance "+fmt(p.distanceTo(other)));
                    toArena(p);
                }
            }
            case PREP -> {
                boolean terraces=trial==DROP_HUNT;
                Vec3 spot=terraces ? HUNTER:FLEE;
                if (ticks>300) {
                    // could not stage this one. skip it, the rest still gets measured
                    fail("Could not stage trial "+trial+", at "+p.position());
                    return nextCase(mc,p);
                }
                if (ticks<12 || Math.hypot(p.getX()-spot.x,p.getZ()-spot.z)>.1 || Math.abs(p.getY()-spot.y)>.01
                        || !p.onGround() || p.getDeltaMovement().horizontalDistance()>.001
                        || !arenaReady(mc) || terraces && !terracesReady(mc)) return false;
                var settings=BaritoneAPI.getSettings();
                settings.allowBreak.value=settings.allowPlace.value=false;
                settings.fastMode.value=settings.allowSprint.value=true;
                // Exercise long-run history trimming more than once in this arena.
                settings.maxPathHistoryLength.value=16;
                settings.pathHistoryCutoffAmount.value=10;
                if (terraces) {
                    place(QUARRY);
                    quarryFall=0;
                    measure=new Measure("hunt",0);
                    measure.from=measure.hitFrom=HUNT_DELAY+REACT;
                    next(Stage.HUNT,p);
                    command.accept("#hunt");
                } else if (trial==FLAT_HUNT || trial==JUMP_HUNT) {
                    place(FLEE.add(0,0,7));
                    measure=new Measure(trial==JUMP_HUNT ? "huntjump":"huntflat",0);
                    measure.from=measure.hitFrom=HUNT_DELAY+1;
                    next(Stage.SPRINT,p);
                    command.accept("#hunt");
                } else {
                    int keep=KEEPS[trial];
                    command.accept("#runDistance "+keep);
                    if (settings.runDistance.value!=keep) fail("runDistance "+keep+" ignored");
                    place(FLEE.add(0,0,-BEHIND));
                    measure=new Measure((trial==JUMP_TRIAL ? "jump":"pursue")+keep,keep);
                    measure.hitFrom=LURK+1;
                    next(Stage.PURSUE,p);
                    command.accept("#run");
                }
            }
            case PURSUE -> {
                Measure m=measure;
                double sep=p.distanceTo(other);
                if (ticks<=LURK) {
                    if (Math.hypot(p.getX()-FLEE.x,p.getZ()-FLEE.z)>.5) m.early=true;
                    place(other.position());
                } else {
                    // steer straight at Dev every tick, the way a person chases with the mouse
                    Vec3 to=new Vec3(p.getX()-other.getX(),0,p.getZ()-other.getZ());
                    int phase=(ticks-LURK-1)%JUMP_STEP.length;
                    double speed=trial==JUMP_TRIAL ? JUMP_STEP[phase] : SPRINT;
                    double y=280+(trial==JUMP_TRIAL ? JUMP_Y[phase] : 0);
                    double step=Math.min(speed,Math.max(0,to.length()-.7));
                    Vec3 motion=to.length()<1e-6 ? Vec3.ZERO:to.normalize().scale(step);
                    place(new Vec3(other.getX()+motion.x,y,other.getZ()+motion.z),motion.add(0,y-other.getY(),0));
                }
                if (m.from<0 && ticks>LURK && sep<m.keep) m.from=ticks+REACT;
                // never got inside keep. start the clock anyway so the numbers still mean something
                if (m.from<0 && ticks==LURK+REACT*2) m.from=ticks;
                m.sample(p,threatReach(p));
                if (ticks>=LURK+PURSUIT) {
                    m.endStall();
                    boolean passed=m.reach==0 && m.swings==0 && !m.early && m.inside==0 && m.stalls==0;
                    if (m.stalls>0) fail(m.name+": stopped for "+m.longest+" ticks during pursuit");
                    if (m.early) fail(m.name+": ran before the pursuer moved");
                    if (m.inside>0) fail(m.name+": inside requested distance for "+m.inside+" measured ticks");
                    if (m.reach>0) fail(m.name+": pursuer had Dev in reach for "+m.reach+" ticks");
                    if (m.swings>0) fail(m.name+": swung during #run");
                    m.report(passed);
                    command.accept("#stop");
                    return nextCase(mc,p);
                }
            }
            case SPRINT -> {
                // Keep running. Catching a stationary target cannot pass this test.
                boolean jumping=trial==JUMP_HUNT;
                int phase=Math.max(0,ticks-HUNT_DELAY-1)%JUMP_STEP.length;
                double step=ticks<=HUNT_DELAY ? 0 : jumping ? JUMP_STEP[phase] : SPRINT;
                double y=FLEE.y+(jumping && ticks>HUNT_DELAY ? JUMP_Y[phase] : 0);
                place(new Vec3(FLEE.x,y,other.getZ()+step),new Vec3(0,y-other.getY(),step));
                boolean reach=devReach(p);
                measure.sample(p,reach);
                boolean caught=step>0 && reach && p.hasLineOfSight(other) && p.isSwinging();
                if (caught || ticks>=HUNT_DELAY+PURSUIT) {
                    if (caught) measure.caught=ticks;
                    // Equal-speed sprint jumpers need only keep pace. Losing more
                    // than one block over the whole chase is a regression.
                    measure.endStall();
                    boolean passed=caught || jumping && measure.farthest<=8 && measure.stalls==0;
                    if (!passed) fail(measure.name+": failed to "+(jumping ? "keep pace":"catch the runner"));
                    measure.report(passed);
                    command.accept("#stop");
                    return nextCase(mc,p);
                }
            }
            case HUNT -> {
                Measure m=measure;
                if (ticks>HUNT_DELAY && m.stopped<0) {
                    double z=Math.min(QUARRY_STOP,other.getZ()+SPRINT);
                    // drop off the steps like a player would, not teleport down them
                    double y=other.getY();
                    double floor=ground(z);
                    if (y>floor) {
                        quarryFall=(quarryFall-.08)*.98;
                        y=Math.max(floor,y+quarryFall);
                    }
                    if (y<=floor) quarryFall=0;
                    place(new Vec3(QUARRY.x,y,z),new Vec3(0,quarryFall,z-other.getZ()));
                    if (z>=QUARRY_STOP && y<=floor) {
                        m.stopped=ticks;
                        place(other.position());
                        System.out.println("SOPRANO_TAG_RUNNER stopped tick="+ticks+" at="+fmt(other.position()));
                    }
                } else place(other.position());
                boolean reach=devReach(p);
                m.sample(p,reach);
                if (m.stopped>=0 && reach && p.hasLineOfSight(other) && p.isSwinging()) {
                    m.caught=ticks;
                    m.endStall();
                    int starts=m.events.getOrDefault(PathEvent.CALC_STARTED,0);
                    boolean passed=m.longest<LONG_STALL && starts<=3;
                    if (m.longest>=LONG_STALL) fail("hunt: stood still for "+m.longest+" ticks while chasing");
                    if (starts>3) fail("hunt: restarted the straight chase "+starts+" times");
                    m.report(passed);
                    command.accept("#stop");
                    return nextCase(mc,p);
                }
                if (m.stopped>=0 && ticks>m.stopped+CATCH_WINDOW) {
                    m.endStall();
                    fail("hunt: never caught the stopped runner, separation "+fmt(p.distanceTo(other)));
                    if (m.longest>=LONG_STALL) fail("hunt: stood still for "+m.longest+" ticks while chasing");
                    m.report(false);
                    command.accept("#stop");
                    return nextCase(mc,p);
                }
            }
        }
        return false;
    }

    // after the legacy checks, park the wall and head to the open floor
    private void toArena(LocalPlayer p) throws IOException {
        command.accept("#stop");
        Files.writeString(console,"fill 311 280 321 313 284 321 minecraft:air\n"
                +"tp Dev "+FLEE.x+" "+FLEE.y+" "+FLEE.z+" 0 0\n",StandardOpenOption.APPEND);
        place(FLEE.add(0,0,-BEHIND));
        next(Stage.PREP,p);
    }

    private boolean nextCase(Minecraft mc, LocalPlayer p) throws IOException {
        measure=null;
        trial++;
        if (trial<=JUMP_HUNT) {
            Files.writeString(console,"tp Dev "+FLEE.x+" "+FLEE.y+" "+FLEE.z+" 0 0\n",StandardOpenOption.APPEND);
            next(Stage.PREP,p);
            return false;
        }
        if (trial==DROP_HUNT) {
            Files.writeString(console,"fill 300 280 290 324 282 319 minecraft:stone\n"
                    +"fill 300 280 320 324 281 333 minecraft:stone\n"
                    +"tp Dev "+HUNTER.x+" "+HUNTER.y+" "+HUNTER.z+" 0 0\n",StandardOpenOption.APPEND);
            next(Stage.PREP,p);
            return false;
        }
        // everything measured. put the world back the way the courses found it
        System.out.println("SOPRANO_TAG "+stage+" ticks="+ticks+" at="+p.position()+" events="+stageEvents);
        command.accept("#stop");
        var settings=BaritoneAPI.getSettings();
        settings.runDistance.value=previous;
        settings.fastMode.value=fastBefore;
        settings.allowBreak.value=breakBefore;
        settings.allowPlace.value=placeBefore;
        settings.allowSprint.value=sprintBefore;
        settings.maxPathHistoryLength.value=historyBefore;
        settings.pathHistoryCutoffAmount.value=cutoffBefore;
        mc.level.removeEntity(other.getId(),Entity.RemovalReason.DISCARDED);
        tsv.close();
        if (failures.isEmpty()) System.out.println("SOPRANO_TAG passed hidden="+hidden);
        else System.out.println("SOPRANO_TAG finished failures="+failures.size()+" "+String.join(" | ",failures));
        return true;
    }
}
