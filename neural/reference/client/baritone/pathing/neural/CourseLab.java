package baritone.pathing.neural;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.event.events.ChatEvent;
import baritone.api.event.events.PathEvent;
import baritone.api.event.listener.AbstractGameEventListener;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.BetterBlockPos;
import net.minecraft.SharedConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.phys.Vec3;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Development client only. Observe real path execution at the end of each client tick. */
public final class CourseLab implements AbstractGameEventListener {
    private static final String SELECTION = System.getProperty("soprano.lab.courses");
    private static final boolean PRACTICE = Boolean.getBoolean("soprano.lab.practice");
    private static final boolean FIRST = Boolean.getBoolean("soprano.lab.cadenceFirst");
    private static final boolean FAST = Boolean.getBoolean("soprano.lab.fast");
    private static final boolean JUMPS = Boolean.getBoolean("soprano.lab.sprintJumping");
    private static final boolean CHASE = Boolean.getBoolean("soprano.lab.chase");
    private static final boolean SIDE = Boolean.getBoolean("soprano.lab.side");
    private static final boolean AIR_CLICK = Boolean.getBoolean("soprano.lab.airClick");
    private static final String MODEL = System.getProperty("soprano.lab.choice","BUNDLED");
    private static CourseLab lab;
    private static CatchLab catches;
    private static AutoClutchLab clutch;
    // Consumed only by the optional recorder's SegmentLimit mixin.
    public static volatile int segmentLimit;
    private static boolean done;

    public static void tick(Minecraft mc) {
        if (SELECTION == null || done) return;
        try {
            LocalPlayer p = mc.player;
            if (p == null || mc.level == null || !p.connection.hasClientLoaded()) {
                if (clutch != null) {
                    clutch.absent();
                    return;
                }
                if (lab != null || catches != null) throw new IllegalStateException("Lost course connection");
                return;
            }
            if (!(p.connection.getConnection().getRemoteAddress() instanceof InetSocketAddress addr)
                    || !addr.getAddress().isLoopbackAddress() || addr.getPort() != Integer.getInteger("soprano.lab.port", -1)
                    || !"Dev".equals(p.getGameProfile().name()) || !"26.4".equals(SharedConstants.getCurrentVersion().id())) {
                throw new IllegalStateException("Expected Dev on the disposable 26.4 loopback server");
            }
            if ("catches".equals(SELECTION)) {
                if (catches == null) {
                    if (!atStart(p, Course.START)) return;
                    verifyJar();
                    catches = new CatchLab();
                }
                done = catches.tick(mc);
                return;
            }
            if (SELECTION.split(",")[0].equals("autoclutch")) {
                if (clutch == null) {
                    if (!atStart(p, Course.START)) return;
                    verifyJar();
                    clutch = new AutoClutchLab(SELECTION);
                }
                done = clutch.tick(mc);
                return;
            }
            if (lab == null) {
                if (!atStart(p, Course.START)) return; // the harness has not teleported Dev to the staging pad yet
                lab = new CourseLab();
                lab.prepare();
            } else {
                lab.advance(mc, p);
            }
        } catch (Throwable error) {
            done = true;
            if (catches != null) catches.release(mc);
            if (clutch != null) clutch.release(mc);
            if (lab != null) {
                try { lab.ticks.close(); } catch (IOException e) { error.addSuppressed(e); }
            }
            error.printStackTrace();
            System.err.println("SOPRANO_COURSES_ERROR " + error);
        }
    }

    private static boolean atStart(LocalPlayer p, net.minecraft.core.BlockPos start) {
        return atStart(p, start, .5, .5);
    }

    private static boolean atStart(LocalPlayer p, net.minecraft.core.BlockPos start, double xOffset, double zOffset) {
        return p.onGround() && !p.isSprinting() && !p.isOnFire()
                && p.getDeltaMovement().horizontalDistance() < 0.001
                && Math.abs(p.getX() - start.getX() - xOffset) < 0.02
                && Math.abs(p.getZ() - start.getZ() - zOffset) < 0.02
                && Math.abs(p.getY() - start.getY()) < 0.01;
    }

    private final IBaritone bot = BaritoneAPI.getProvider().getPrimaryBaritone();
    private final Path dir = Path.of(System.getProperty("soprano.lab.run"));
    private final List<Course> courses;
    private final boolean recordInteractions;
    private final boolean recordDrops;
    private final boolean recordTight;
    private Method walkInto;
    private final BufferedWriter ticks;
    private final List<PathEvent> events = new ArrayList<>();
    private final List<BetterBlockPos> travelled = new ArrayList<>();
    private List<BetterBlockPos> path = List.of();
    private List<BetterBlockPos> firstPath = List.of();
    private Course course;
    private Course.Layout layout;
    private CourseInteraction interaction;
    private GoalBlock goal;
    private boolean enabled, wasGrounded, calcFailed, wasInGoal, gateOpened;
    private boolean releaseAirClick;
    private boolean swamUp, priorInteractions, priorSwimming;
    private int priorClickSpeed, pours;
    private boolean emptyBucket;
    private boolean spentStone, airStone, landedStone, touchedRunoff, clearedFlow;
    private int priorHistory, priorCutoff;
    private double previousY;
    private int trial, waiting, ready, tick, settled;
    // FailedMoves and SwimStalls keep penalties for 30s, even after forceCancel.
    // This harness also runs against obfuscated jars with only the public API.
    private static final long RETRY_MEMORY_MS = 30_000;
    private int pathSearches;
    private long retryUntil;
    private long started;
    private int requested, applied, held, resumed;
    private int menuStep, rubbing;

    private static void verifyJar() throws IOException {
        String expected = System.getProperty("soprano.lab.jar");
        if (expected != null) {
            var source = BaritoneAPI.class.getProtectionDomain().getCodeSource().getLocation();
            try {
                if (!Files.isSameFile(Path.of(source.toURI()), Path.of(expected))) {
                    throw new IOException("Wrong runtime artifact " + source);
                }
            } catch (java.net.URISyntaxException error) {
                throw new IOException(error);
            }
            System.out.println("SOPRANO_COURSE_JAR verified " + source);
        }
    }

    private CourseLab() throws IOException {
        verifyJar();
        courses = switch (SELECTION) {
            case "all" -> Arrays.stream(Course.values()).filter(Course::standard).toList();
            case "caves" -> Arrays.stream(Course.values()).filter(c -> c.natural && c.standard()).toList();
            case "unseen" -> Arrays.stream(Course.values()).filter(Course::unseen).toList();
            case "expedition" -> Arrays.stream(Course.values()).filter(Course::expedition).toList();
            case "outside" -> Arrays.stream(Course.values()).filter(Course::outside).toList();
            case "parkour" -> Arrays.stream(Course.values()).filter(c -> c.parkour() && !c.skyline() && !c.switches() && !c.neo() && !c.iceJump() && !c.circuit()).toList();
            case "circuits" -> Arrays.stream(Course.values()).filter(Course::circuit).toList();
            case "frost" -> Arrays.stream(Course.values()).filter(Course::iceJump).toList();
            case "streams" -> Arrays.stream(Course.values()).filter(Course::stream).toList();
            case "neos" -> Arrays.stream(Course.values()).filter(Course::neo).toList();
            case "switches" -> Arrays.stream(Course.values()).filter(Course::switches).toList();
            case "skyline" -> Arrays.stream(Course.values()).filter(Course::skyline).toList();
            case "village" -> Arrays.stream(Course.values()).filter(Course::village).toList();
            case "detours" -> Arrays.stream(Course.values()).filter(c -> c.detour() && !c.flank() && !c.foothill()).toList();
            case "foothills" -> Arrays.stream(Course.values()).filter(Course::foothill).toList();
            case "grades" -> Arrays.stream(Course.values()).filter(Course::grade).toList();
            case "flanks" -> Arrays.stream(Course.values()).filter(Course::flank).toList();
            case "ascents" -> Arrays.stream(Course.values()).filter(Course::ascent).toList();
            case "downhills" -> Arrays.stream(Course.values()).filter(Course::downhillRun).toList();
            case "drops" -> Arrays.stream(Course.values()).filter(c -> c.sprintDrop() || c.vines() && !c.tight()).toList();
            case "tight" -> Arrays.stream(Course.values()).filter(Course::tight).toList();
            case "carry" -> Arrays.stream(Course.values()).filter(Course::momentumTrial).toList();
            case "beams" -> Arrays.stream(Course.values()).filter(Course::beam).toList();
            case "elbows" -> Arrays.stream(Course.values()).filter(Course::elbow).toList();
            case "corners" -> Arrays.stream(Course.values()).filter(Course::corners).toList();
            case "ravines" -> Arrays.stream(Course.values()).filter(c -> c.ravine() && !c.runwayTest()).toList();
            case "runups" -> Arrays.stream(Course.values()).filter(Course::runwayTest).toList();
            case "risers" -> Arrays.stream(Course.values()).filter(Course::riser).toList();
            case "tracks" -> Arrays.stream(Course.values()).filter(c -> c.standard() && !c.natural && !c.modifier()).toList();
            case "modifiers" -> Arrays.stream(Course.values()).filter(Course::modifier).toList();
            case "changes" -> Arrays.stream(Course.values()).filter(Course::changing).toList();
            case "tasks" -> Arrays.stream(Course.values()).filter(Course::task).toList();
            case "interactions" -> List.of(Course.STEPPLACE, Course.BUCKET3, Course.BUCKET4, Course.STEPBUCKET);
            case "staircases" -> List.of(Course.STACK3, Course.STAIRRUN, Course.STAIRMIRROR, Course.STAIRBEND, Course.STAIRREST, Course.STAIRSHORT);
            case "freerun" -> Arrays.stream(Course.values()).filter(Course::freerun).toList();
            case "shelves" -> Arrays.stream(Course.values()).filter(Course::shelves).toList();
            case "links" -> Arrays.stream(Course.values()).filter(Course::links).toList();
            case "contacts" -> Arrays.stream(Course.values()).filter(Course::contact).toList();
            case "runways" -> Arrays.stream(Course.values()).filter(Course::runway).toList();
            case "landings" -> Arrays.stream(Course.values()).filter(Course::landing).toList();
            case "turns" -> Arrays.stream(Course.values()).filter(Course::iceTurn).toList();
            case "icecheck" -> Arrays.stream(Course.values()).filter(c -> c.landing() || c.iceTurn()).toList();
            default -> Arrays.stream(SELECTION.split(","))
                    .map(id -> Course.valueOf(id.toUpperCase(Locale.ROOT))).distinct().toList();
        };
        if (!SELECTION.equals("unseen") && courses.stream().anyMatch(Course::unseen)) {
            throw new IllegalArgumentException("Use courses unseen for the second world seed");
        }
        if (!SELECTION.equals("risers") && courses.stream().anyMatch(Course::riser)) {
            throw new IllegalArgumentException("Use courses risers for the cave stair regression seed");
        }
        if (courses.stream().anyMatch(c -> c.expedition() || c.outside())
                && (!"26040601".equals(System.getProperty("soprano.lab.seed"))
                    || courses.stream().anyMatch(c -> !c.expedition() && !c.outside()))) {
            throw new IllegalArgumentException("Long caves and outside routes require the expedition seed");
        }
        recordInteractions = courses.stream().anyMatch(Course::interaction);
        recordDrops = courses.stream().anyMatch(c -> c.sprintDrop() || c.vines());
        recordTight = courses.stream().anyMatch(Course::tight);
        ticks = Files.newBufferedWriter(dir.resolve("course-ticks.tsv"), StandardOpenOption.CREATE_NEW);
        ticks.write("course\tmode\ttick\tplayer_tick\tworld_tick\tx\ty\tz\tgoal_x\tgoal_y\tgoal_z"
                + "\tground\tsprint\tjump\tin_goal\tgate_opened\tdeviation\tevents\tresult"
                + "\tapproach_x\tapproach_z\thealth\tpolicy_enabled\tin_water\tmovement_speed\twater_efficiency"
                + "\tvx\tvy\tvz\tyaw\tpitch\theight\tkeys\tchange_requested\tchange_applied\tresumed\telapsed_ns"
                + "\thorizontal\tminor\tswim_pose\thotbar_count\tinteraction_setting"
                + (recordDrops ? "\tdrop_depth\tvines_intact\tin_vine" : "")
                + (recordTight ? "\twalk_into" : "")
                + (recordInteractions ? CourseInteraction.HEADER : "") + "\n");
        // Keep setup commands and the lane menu out of the recorded view.
        // This filter belongs only to the disposable client's HUD. The test
        // still sends the same local commands and keeps the full chat log.
        if (CHASE) Minecraft.getInstance().gui.hud.getChat().setVisibleMessageFilter(message -> false);
        if (Boolean.getBoolean("soprano.lab.checkCommands")) checkCommands();
        if (PRACTICE) {
            // Check the same suggestions a player accepts from the lobby.
            for (String command : List.of("#allowParkour true", "#allowNeos true", "#allowBreak false", "#allowPlace false")) {
                localCommand(command);
            }
            Settings s = BaritoneAPI.getSettings();
            if (!s.allowParkour.value || !s.allowNeos.value || s.allowBreak.value || s.allowPlace.value) {
                throw new IllegalStateException("Practice menu settings did not take effect");
            }
        }
        bot.getGameEventHandler().registerEventListener(this);
        // Start the asynchronous load during course setup. No movement goal is active.
        // Research actors use the JVM model override.
        BaritoneAPI.getSettings().cadenceModel.value = Settings.CadenceModelChoice.valueOf(
                MODEL.equals("DIRECT") || MODEL.equals("CANDIDATE") ? "BUNDLED" : MODEL);
        BaritoneAPI.getSettings().cadenceMovement.value = true;
    }

    // Feed the very same event as the chat mixin without sending any chat packets.
    private void localCommand(String command) {
        ChatEvent event = new ChatEvent(command);
        bot.getGameEventHandler().onSendChatMessage(event);
        if (!event.isCancelled()) throw new IllegalStateException("Unhandled local command " + command);
    }

    private void checkCommands() {
        Settings settings = BaritoneAPI.getSettings();
        boolean before = settings.cadenceMovement.value;
        boolean interactionsBefore = settings.cadenceInteractions.value;
        Settings.CadenceModelChoice initial = settings.cadenceModel.value;
        try {
            for (boolean on : new boolean[]{true, false}) {
                localCommand("#cadenceMovement " + on);
                if (settings.cadenceMovement.value != on) throw new IllegalStateException("Cadence toggle " + on);
                localCommand("#cadenceInteractions " + on);
                if (settings.cadenceInteractions.value != on) throw new IllegalStateException("Cadence interactions " + on);
            }
            for (Settings.CadenceModelChoice model : Settings.CadenceModelChoice.values()) {
                localCommand("#cadenceModel " + model.name().toLowerCase(Locale.ROOT));
                if (settings.cadenceModel.value != model) throw new IllegalStateException("Cadence model " + model);
            }
        } finally {
            localCommand("#cadenceModel " + initial.name().toLowerCase(Locale.ROOT));
            localCommand("#cadenceMovement " + before);
            localCommand("#cadenceInteractions " + interactionsBefore);
        }
        if (settings.cadenceModel.value != initial || settings.cadenceMovement.value != before
                || settings.cadenceInteractions.value != interactionsBefore) {
            throw new IllegalStateException("Could not restore Cadence settings");
        }
        System.out.println("SOPRANO_CADENCE_COMMANDS passed choices=" + Settings.CadenceModelChoice.values().length);
    }

    private void prepare() throws IOException {
        bot.getPathingBehavior().forceCancel();
        bot.getInputOverrideHandler().clearAllKeys();
        // After a replan the same edge can be expensive for the next player.
        // Let the memory expire between attempts, outside both race clocks.
        if (pathSearches > 1) {
            retryUntil = System.currentTimeMillis() + RETRY_MEMORY_MS;
            System.out.println("SOPRANO_REPLAN_COOLDOWN after=" + course.id + " mode=" + mode()
                    + " searches=" + pathSearches + " ms=" + RETRY_MEMORY_MS);
        }
        pathSearches = 0;
        course = courses.get(trial / 2);
        if (CHASE) {
            // A rear camera can be inside a wall on the narrow cave approaches.
            boolean open = (!course.natural || course.outside()) && course != Course.CAVE && course != Course.TUNNEL
                    && course != Course.BLUEROOF && course != Course.TURNLOW && course != Course.STEPROOF && !course.elbow() && !course.tight();
            Minecraft.getInstance().options.setCameraType(open ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
        }
        enabled = trial % 2 == (FIRST ? 0 : 1);
        goal = new GoalBlock(course.goal);
        layout = course.prepare(dir.resolve("server/cmd.txt"), enabled);
        waiting = ready = 0;
    }

    private void begin(Minecraft mc, LocalPlayer player) throws IOException {
        // Practice uses the save's teleport angle. Raise the chase camera
        // behind the runner so the wall jump and the next post stay in view.
        if (CHASE && PRACTICE) player.setXRot(course == Course.ENCORE ? 50 : 36);
        Settings settings = BaritoneAPI.getSettings();
        if (SIDE) {
            settings.renderPath.value = false;
            settings.renderGoal.value = false;
            settings.renderSelectionBoxes.value = false;
        }
        settings.fastMode.value = FAST && course!=Course.RAVINEOFF && course!=Course.RUNUPONLY;
        settings.allowMomentumJumps.value = course==Course.RUNUPONLY;
        settings.allowBreak.value = course == Course.MINE;
        settings.allowPlace.value = course == Course.BRIDGE || course.bucketLanding() || course.interaction() || course.stoneTrial();
        if (course.bucketLanding()) {
            priorClickSpeed=settings.rightClickSpeed.value;
            if (course==Course.BUCKETDRIFT) settings.rightClickSpeed.value=7;
            pours=0;
            emptyBucket=false;
        }
        settings.allowSprint.value = course.allowSprint;
        settings.allowWalkOnBottomSlab.value = true;
        settings.allowParkour.value = course.interaction() || course == Course.GAP || course == Course.LONGGAP
                || course == Course.GAPCARRY || course == Course.GAPUP || course == Course.GAPBRAKE
                || course == Course.SLIMEGAPS || course.gapControl() || course.parkour() || course.oblique()
                || course.ravine() && course != Course.RAVINEOFF;
        settings.allowNeos.value = course.neo() || course.circuit() || course == Course.OFFSETNEO;
        settings.sprintJumping.value = JUMPS || course == Course.SPRINT || course == Course.SPRINTLOCK;
        if (Boolean.getBoolean("soprano.lab.autoClutch")) {
            settings.autoClutch.value = true;
            System.out.println("SOPRANO_AUTO_WATCH " + course.id);
        }
        settings.cadenceMovement.value = enabled || course.interaction() || course.fieldTrial();
        if (course.fieldTrial()) {
            spentStone = airStone = landedStone = touchedRunoff = clearedFlow = false;
            swamUp = false;
            priorSwimming = settings.allowSwimming.value;
            priorInteractions = settings.cadenceInteractions.value;
            settings.allowSwimming.value = false;
            settings.cadenceInteractions.value = enabled;
        }
        if (course.interaction()) {
            interaction = new CourseInteraction(course, settings, enabled, player);
            interaction.observe(mc, player, settings, 0, false);
        }
        layout = null;
        tick = settled = 0;
        requested = applied = held = resumed = 0;
        wasGrounded = true;
        calcFailed = wasInGoal = gateOpened = false;
        events.clear();
        travelled.clear();
        path = firstPath = List.of();
        mark("BEGIN", player, " model=" + MODEL + " fastMode=" + settings.fastMode.value + " sprintJumping=" + settings.sprintJumping.value
                + " parkour=" + settings.allowParkour.value + " momentum=" + settings.allowMomentumJumps.value + " sprintPreset=" + JUMPS
                + " allowSprint=" + settings.allowSprint.value + " diagonalJumps=" + settings.sprintJumpingDiagonals.value
                + (interaction == null && !course.fieldTrial() ? "" : " cadenceMovement=" + settings.cadenceMovement.value
                + " cadenceInteractions=" + settings.cadenceInteractions.value + " allowPlace=" + settings.allowPlace.value
                + " allowBreak=" + settings.allowBreak.value + " parkourAscend=" + settings.allowParkourAscend.value
                + " parkourPlace=" + settings.allowParkourPlace.value + " swimming=" + settings.allowSwimming.value
                + " sprintInWater=" + settings.sprintInWater.value + " waterBucketFall=" + settings.allowWaterBucketFall.value));
        sample(mc, player, false, "");
        segmentLimit = course == Course.SPLICE ? 14 : 0;
        if (segmentLimit>0) {
            priorHistory=settings.maxPathHistoryLength.value;
            priorCutoff=settings.pathHistoryCutoffAmount.value;
            settings.maxPathHistoryLength.value=16;
            settings.pathHistoryCutoffAmount.value=6;
        }
        if (course==Course.STREAMY) {
            localCommand("#goto "+course.goal.getY());
        } else if (PRACTICE || course.links() || course.fieldTrial() || segmentLimit > 0) {
            localCommand("#goto "+course.goal.getX()+" "+course.goal.getY()+" "+course.goal.getZ());
        } else {
            bot.getCustomGoalProcess().setGoalAndPath(goal);
        }
    }

    @Override
    public void onPathEvent(PathEvent event) {
        if (!done && layout == null) {
            if (event == PathEvent.CALC_STARTED) pathSearches++;
            events.add(event);
        }
    }

    private void applyChange(Minecraft mc, LocalPlayer p, boolean idle) throws IOException {
        double z = p.getZ()-course.start.getZ();
        if (requested==0) {
            if (path.isEmpty()) return;
            if (course.gapControl()) {
                if (p.onGround() || z<9 || z>=11) return;
                String command = course==Course.PAUSEGAP ? "pause" : "cancel";
                if (!bot.getCommandManager().execute(command)) throw new IllegalStateException(command);
            } else if (course==Course.SPRINTLOCK) {
                if (z<4 || p.onGround() || !p.isSprinting()) return;
                BaritoneAPI.getSettings().allowSprint.value=false;
            } else {
                if (z<4) return;
                course.change(dir.resolve("server/cmd.txt"));
            }
            requested=tick;
            mark("REQUEST",p," z="+z+" ground="+p.onGround());
            return;
        }
        if (applied==0) {
            if (course.gapControl()) {
                if (course==Course.CANCELGAP && !idle) return;
                if (!p.onGround() || z<11 || z>17 || p.getDeltaMovement().horizontalDistance()>=0.01) return;
            } else if (course==Course.SPRINTLOCK) {
                if (p.isSprinting()) return;
            } else if (!course.changed(mc.level,p)) {
                return;
            }
            applied=tick;
            mark("APPLIED",p," z="+z+" ground="+p.onGround());
        }
        if (course==Course.PAUSEGAP && resumed==0) {
            if (!p.onGround() || p.getDeltaMovement().horizontalDistance()>=0.01) {
                throw new IllegalStateException("Moved while paused");
            }
            if (++held==12) {
                if (!bot.getCommandManager().execute("resume")) throw new IllegalStateException("resume");
                resumed=tick;
                mark("RESUME",p," z="+z);
            }
        }
    }

    // Issue a real cancel during the setup hop or after takeoff across the
    // gap. In the third case revoke momentum permission during the approach.
    // Stock has no off-axis momentum edge and simply walks around.
    private void interruptRunway(LocalPlayer p,boolean idle) {
        double z=p.getZ()-course.start.getZ()-.5;
        boolean across=course==Course.LANDSTOP;
        if (requested==0) {
            if (path.isEmpty() || p.onGround() || (across ? z<1.5 || z>3.5 : z<-.5 || z>.55
                    || p.getDeltaMovement().y>=0)) return;
            if (course==Course.LIPSWITCH) BaritoneAPI.getSettings().fastMode.value=false;
            else if (!bot.getCommandManager().execute("cancel")) throw new IllegalStateException("cancel");
            requested=tick;
            mark("REQUEST",p," z="+z+" ground=false");
        } else if (applied==0 && p.onGround() && (across ? z>=4.5 : z<.5)) {
            if (course!=Course.LIPSWITCH && (!idle || p.getDeltaMovement().horizontalDistance()>=.01)) return;
            applied=tick;
            mark("APPLIED",p," z="+z+" ground=true");
        }
    }

    // Exercise a real empty space between fences, automatic return, retry
    // and lobby selection before starting either clock. Let setup time out
    // on a missing response instead of masking a broken menu with a reset.
    private boolean practiceReady(LocalPlayer p, boolean staged) throws IOException {
        if (menuStep == 7) return true;
        String command;
        switch (menuStep) {
            case 0 -> {
                if (!staged || waiting < 10) return false;
                command = "tp Dev 288.5 280 312.5 0 10";
            }
            case 1 -> {
                if (p.getY() < 279 && Math.abs(p.getZ()-312.5) < .2) menuStep++;
                return false;
            }
            case 2 -> {
                if (!staged) return false;
                command = "tp Dev 288.5 280 308.5 0 10";
            }
            case 3 -> {
                if (!atStart(p, course.start.offset(0, 0, 2))) return false;
                command = "execute as Dev at @s run trigger race set 6";
            }
            case 4 -> {
                if (!staged) return false;
                command = "execute as Dev at @s run trigger race set 5";
            }
            case 5 -> {
                if (!atStart(p, Course.START.offset(0, 0, -10))) return false;
                command = "execute as Dev at @s run trigger race set 1";
            }
            case 6 -> {
                if (!staged) return false;
                System.out.println("SOPRANO_PRACTICE passed fall retry lobby selection");
                menuStep++;
                return true;
            }
            default -> throw new IllegalStateException();
        }
        Files.writeString(dir.resolve("server/cmd.txt"), command + "\n", StandardOpenOption.APPEND);
        menuStep++;
        return false;
    }

    // The normal planner can descend to the bottom of the ravine and
    // climb back to the goal. Only count that as a planned landing while
    // the player's footprint overlaps a low node on the original route.
    // The Fast Mode diagonal stays above it. Missing that turn is a fall.
    private boolean plannedRavineLanding(LocalPlayer p) {
        if (course != Course.CLIFFTURN) return false;
        int floor = Course.START.getY() - 5;
        if (p.getY() < floor - 0.01) return false;
        for (BetterBlockPos step : firstPath) {
            if (step.getY() == floor && Math.abs(p.getX() - (step.getX() + 0.5)) < 0.8
                    && Math.abs(p.getZ() - (step.getZ() + 0.5)) < 0.8) return true;
        }
        return false;
    }

    private void advance(Minecraft mc, LocalPlayer p) throws IOException {
        if (!p.isAlive()) throw new IllegalStateException("Dev died on " + course.id);
        if (layout != null) {
            if (rubbing > 0) {
                if (--rubbing > 0) return;
                if (!p.horizontalCollision || p.getDeltaMovement().z < .05)
                    throw new IllegalStateException("The wall slide did not start in contact");
                begin(mc, p);
                return;
            }
            boolean staged = atStart(p, course.start, course.startOffset(), course.startOffsetZ()) && p.getHealth() >= p.getMaxHealth();
            if (staged && System.currentTimeMillis() < retryUntil) return;
            if (++waiting > 400) throw new IllegalStateException("Setup timed out for " + course.id + " " + mode()
                    + " at " + p.position() + " health=" + p.getHealth());
            // A timed-out attempt can still have edge-settling inputs in
            // flight when the staging teleport arrives. Restore the start
            // after those expire, only between attempts. Keep both the
            // recorded failure and the original setup deadline.
            if (PRACTICE && trial == 0 && !practiceReady(p, staged)) return;
            if (!staged && (waiting==50 || waiting==150)) {
                System.out.println("SOPRANO_STAGE_RESET course="+course.id+" mode="+mode()+" at="+p.position()
                        +" health="+p.getHealth()+" waiting="+waiting);
                bot.getInputOverrideHandler().clearAllKeys();
                layout=course.prepare(dir.resolve("server/cmd.txt"),enabled);
            }
            // Leave the full join notification visible before the first
            // film clip. Timed benchmark runs keep their usual setup.
            int warmup = CHASE ? 300 : 60;
            if (!staged || !layout.ready(mc.level, p)) {
                ready = 0;
            } else if (++ready >= 8 && (trial > 0 || waiting >= warmup)
                    && (!course.stream() || waiting>=55) && (!course.waterfall() || waiting>=100)) {
                if (course == Course.WALLSLIDE) {
                    // Hand off a real W+D wall slide to both controllers.
                    mc.options.keyUp.setDown(true);
                    mc.options.keyRight.setDown(true);
                    rubbing = 4;
                    return;
                }
                begin(mc, p);
            }
            return;
        }

        tick++;
        // The first tick submits the path request. Release the physical
        // keys here so the controller sees contact on its first input.
        if (course == Course.WALLSLIDE && tick == 1) {
            mc.options.keyUp.setDown(false);
            mc.options.keyRight.setDown(false);
            if (!p.horizontalCollision) throw new IllegalStateException("Lost contact before the handoff");
        }
        if (interaction != null) interaction.observe(mc, p, BaritoneAPI.getSettings(), tick, jumping(p));
        var behavior = bot.getPathingBehavior();
        behavior.getPath().ifPresent(current -> path = current.positions());
        if (firstPath.isEmpty() && path.size() >= 2) firstPath = List.copyOf(path);
        calcFailed |= events.contains(PathEvent.CALC_FAILED);
        if (course.bucketLanding()) {
            boolean empty=p.getInventory().getItem(0).is(net.minecraft.world.item.Items.BUCKET);
            if (empty && !emptyBucket) pours++;
            emptyBucket=empty;
            // A one-time lateral position correction just before landing.
            // Keep the velocity, item handling and survival physics intact.
            if (course==Course.BUCKETDRIFT && requested==0 && !p.onGround() && p.getDeltaMovement().y<0
                    && p.getY()<course.goal.getY()+.6) {
                requested=tick;
                p.setPos(p.getX()+.26,p.getY(),p.getZ());
                mark("SHIFT",p," dx=0.26");
            }
            if (applied==0 && p.onGround() && p.isInWater()
                    && Math.abs(p.getX()-course.start.getX()-.5)>.2) applied=tick;
        }
        if (course.waterfall() && p.isSwimming() && p.isSprinting() && p.getY()>course.start.getY()+2
                && p.getY()<course.goal.getY()-1 && p.getDeltaMovement().y>0) swamUp=true;
        if (course==Course.FLOWSKIP) {
            if (p.isInWater()) touchedRunoff=true;
            if (!p.onGround() && p.isSprinting() && p.getZ()>=318 && p.getZ()<319 && p.getBlockX()==312)
                clearedFlow=true;
        }
        if (course.stoneTrial()) {
            if (p.getInventory().getItem(0).getCount()==31) {
                if (!spentStone) airStone=!p.onGround() && p.getY()>course.start.getY();
                spentStone=true;
                if (p.onGround() && p.getY()==course.start.getY()+1
                        && mc.level.getBlockState(p.blockPosition().below()).is(Blocks.COBBLESTONE)) landedStone=true;
            }
            if (p.isInWater() && (course!=Course.FLOWSTEP || p.getZ()<315)) touchedRunoff=true;
        }
        boolean inGoal = (course==Course.STREAMY || goal.isInGoal(bot.getPlayerContext().playerFeet())) && p.onGround()
                && Math.abs(p.getY() - course.standingY()) < 0.01;
        boolean idle = !bot.getCustomGoalProcess().isActive() && behavior.getCurrent() == null
                && behavior.getInProgress().isEmpty();
        if (course.changing()) applyChange(mc,p,idle);
        boolean interrupt=enabled && (course==Course.LIPSTOP || course==Course.LANDSTOP || course==Course.LIPSWITCH);
        if (interrupt) interruptRunway(p,idle);
        boolean stopSwim = enabled && course == Course.BUCKETSTOP;
        if (stopSwim && requested == 0 && p.isSwimming() && p.isSprinting() && p.getY() > course.start.getY() + 1.3) {
            if (!bot.getCommandManager().execute("stop")) throw new IllegalStateException("stop");
            requested = tick;
            mark("REQUEST",p," stop_mid_swim=true");
        }
        if (stopSwim && requested > 0 && applied == 0 && idle && p.onGround()) applied = tick;
        if (course == Course.LAVA && !gateOpened) {
            var gate = mc.level.getBlockState(Course.START.offset(0, 0, 6));
            gateOpened = gate.is(Blocks.WARPED_FENCE_GATE) && gate.getValue(FenceGateBlock.OPEN);
        }
        if (inGoal != wasInGoal) settled = 0;
        wasInGoal = inGoal;
        settled = idle && p.onGround() && p.getDeltaMovement().horizontalDistance() < 0.01 ? settled + 1 : 0;
        String result = "";
        if (p.isInLava() || p.isOnFire()) result = "lava";
        else if (p.getY() < course.lowestFloor() - 1.1 && !plannedRavineLanding(p)) result = "fall";
        else if (p.getHealth() < p.getMaxHealth()) result = "damage";
        else if (settled >= 8) {
            if (interrupt && applied==0) result = "change_missed";
            else if (interrupt && course==Course.LIPSTOP) result = "success";
            else if (course.changing() && (applied==0 || course==Course.PAUSEGAP && resumed==0)) result = "change_missed";
            else if (course==Course.CANCELGAP) result = "success";
            else if (stopSwim) result = applied > requested && Math.abs(p.getY()-course.start.getY()) < 0.01
                    ? interaction.stopped(p) : "missed_stop";
            else if (!inGoal) result = calcFailed ? "no_path" : "miss";
            else if (course.bucketLanding() && (pours!=1 || !p.getInventory().getItem(0).is(net.minecraft.world.item.Items.WATER_BUCKET))) result="bucket_cycle";
            else if (course==Course.BUCKETDRIFT && (requested==0 || applied==0)) result="missed_drift";
            else if (course.vines() && !course.vinesIntact(mc.level)) result = "lost_vine";
            else if (course.waterfall() && !mc.level.getFluidState(course.streamSource()).isSource()) result="lost_source";
            else if (course.waterfall() && enabled && !swamUp) result="missed_climb";
            else if (course==Course.FLOWSKIP && enabled && (!clearedFlow || touchedRunoff)) result="missed_skip";
            else if (course.stoneTrial() && enabled && (touchedRunoff || !airStone || !landedStone
                    || p.getInventory().getItem(0).getCount()!=31)) result="missed_stone";
            else if (course == Course.LAVA && !gateOpened) result = "gate_bypass";
            else if (course.task() && !course.taskComplete(mc.level)) result = "work_bypass";
            else if (course.runningStairs() && enabled && pathSearches>1) result = "stair_replan";
            else if (course.links() && enabled && pathSearches>1) result = "link_replan";
            else if (interaction != null && enabled) result = interaction.result();
            else if (!course.soilIntact(mc.level)) result = "trampled";
            else result = "success";
        }
        else if (tick >= (course == Course.ENDURANCE ? 1600 : course.expedition() || course==Course.SLOWGAP ? 1200 : course.outside() || course.circuit() || course.interaction() ? 600
                : course.stream() || course.parkour() || course.detour() || course.natural || course.task() || course.runway() || course.landing() || course.sprintDrop() ? 460 : 260)) result = "timeout";
        if (course == Course.HANDOFF && BaritoneAPI.getSettings().cadenceMovement.value && !p.onGround()) {
            BaritoneAPI.getSettings().cadenceMovement.value = false;
            mark("DISABLE", p, " airborne=true");
        }
        // Input overrides persist until their owner releases them. A one-tick
        // request must not pin the button through the rest of the course.
        if (releaseAirClick) {
            bot.getInputOverrideHandler().setInputForceState(baritone.api.utils.input.Input.CLICK_LEFT,false);
            releaseAirClick = false;
            mark("AIR_RELEASE",p,"");
        }
        if (AIR_CLICK && enabled && result.isEmpty() && wasGrounded && !p.onGround()
                && p.input.keyPresses.jump() && p.getY()>previousY) {
            // The pathing tick runs before the click handler. Force an interaction
            // after launch so the next decision has to protect the landing.
            bot.getInputOverrideHandler().setInputForceState(baritone.api.utils.input.Input.CLICK_LEFT,true);
            releaseAirClick = true;
            mark("AIR_CLICK",p,"");
        }
        sample(mc, p, inGoal, result);
        if (!result.isEmpty()) {
            if (course==Course.PAUSEGAP && requested>0 && resumed==0) bot.getCommandManager().execute("resume");
            ticks.flush();
            mark("END", p, " result=" + result);
            if (course.bucketLanding()) BaritoneAPI.getSettings().rightClickSpeed.value=priorClickSpeed;
            if (segmentLimit>0) {
                BaritoneAPI.getSettings().maxPathHistoryLength.value=priorHistory;
                BaritoneAPI.getSettings().pathHistoryCutoffAmount.value=priorCutoff;
                segmentLimit=0;
            }
            if (course.fieldTrial()) {
                BaritoneAPI.getSettings().allowSwimming.value = priorSwimming;
                BaritoneAPI.getSettings().cadenceInteractions.value = priorInteractions;
            }
            if (interaction != null) {
                interaction.restore();
                interaction = null;
            }
            CourseScene.write(mc.level, firstPath, travelled, dir.resolve("scenes").resolve(course.id + "-" + mode() + ".txt"));
            if (++trial == courses.size() * 2) {
                done = true;
                ticks.close();
                bot.getPathingBehavior().forceCancel();
                BaritoneAPI.getSettings().cadenceMovement.value = false;
                if (CHASE) mc.gui.hud.getChat().setVisibleMessageFilter(message -> true);
                System.out.println("SOPRANO_COURSES_DONE trials=" + trial);
            } else {
                prepare();
            }
        } else if (tick % 20 == 0) {
            mark("TICK", p, "");
        }
    }

    private String mode() {
        return enabled ? "on" : "off";
    }

    private void mark(String event, LocalPlayer p, String detail) {
        System.out.println("SOPRANO_COURSE_" + event + " course=" + course.id + " mode=" + mode()
                + " tick=" + tick + " playerTick=" + p.tickCount + detail + " wallMs=" + System.currentTimeMillis());
    }

    private boolean jumping(LocalPlayer p) {
        return tick > 0 && wasGrounded && !p.onGround() && p.input.keyPresses.jump() && p.getY() > previousY;
    }

    private void sample(Minecraft mc, LocalPlayer p, boolean inGoal, String result) throws IOException {
        long stamp = System.nanoTime();
        if (tick == 0) started = stamp;
        // Side-by-side recordings already carry course, actor and timing
        // labels. Leave the lower part of the world clear to show footwork.
        if (!CHASE && !SIDE && (tick % 10 == 0 || !result.isEmpty())) {
            String control = enabled ? "Cadence-1" : "Soprano";
            if (interaction != null || course.fieldTrial()) control = enabled ? "Cadence + interactions" : "Cadence-1";
            mc.gui.hud.setOverlayMessage(Component.literal(control + "    /    " + course.id + "    /    "
                    + tick + " ticks  " + result), false);
        }
        // At a low ceiling the feet rise but vertical velocity has already
        // turned downward before this sample is recorded.
        boolean jump = jumping(p);
        wasGrounded = p.onGround();
        previousY = p.getY();
        int dx = 0, dz = course.forward();
        if ((course.natural || course == Course.ENDURANCE || course.tight()) && path.size() >= 2 && path.get(path.size()-1).equals(course.goal)) {
            BetterBlockPos previous = path.get(path.size()-2);
            dx = Integer.signum(goal.x-previous.x);
            dz = Integer.signum(goal.z-previous.z);
        }
        Vec3 v = p.getDeltaMovement();
        var input = p.input.keyPresses;
        if (travelled.isEmpty() || !travelled.getLast().equals(p.blockPosition())) {
            travelled.add(new BetterBlockPos(p.blockPosition()));
        }
        String keys = (input.forward() ? "W " : "") + (input.left() ? "A " : "")
                + (input.backward() ? "S " : "") + (input.right() ? "D " : "")
                + (input.sprint() ? "Sprint " : "")
                + (input.jump() ? "Jump " : "") + (input.shift() ? "Sneak" : "");
        ticks.write(course.id + "\t" + mode() + "\t" + tick + "\t" + p.tickCount + "\t" + mc.level.getGameTime()
                + "\t" + p.getX() + "\t" + p.getY() + "\t" + p.getZ()
                + "\t" + (goal.x + 0.5) + "\t" + course.standingY() + "\t" + (goal.z + 0.5)
                + "\t" + p.onGround() + "\t" + p.isSprinting() + "\t" + jump + "\t" + inGoal
                + "\t" + gateOpened + "\t" + deviation(p.position()) + "\t" + events.stream().map(PathEvent::name)
                .collect(Collectors.joining(",")) + "\t" + result + "\t" + dx + "\t" + dz
                + "\t" + p.getHealth() + "\t" + BaritoneAPI.getSettings().cadenceMovement.value
                + "\t" + p.isInWater() + "\t" + p.getAttributeValue(Attributes.MOVEMENT_SPEED)
                + "\t" + p.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY)
                + "\t" + v.x + "\t" + v.y + "\t" + v.z + "\t" + p.getYRot() + "\t" + p.getXRot()
                + "\t" + p.getBbHeight() + "\t" + keys.trim()
                + "\t" + requested + "\t" + applied + "\t" + resumed + "\t" + (stamp - started)
                + "\t" + p.horizontalCollision + "\t" + p.minorHorizontalCollision
                + "\t" + p.isSwimming()
                + "\t" + p.getInventory().getItem(0).getCount()
                + "\t" + BaritoneAPI.getSettings().cadenceInteractions.value
                + (recordDrops ? dropSample(mc, p) : "")
                + (recordTight ? "\t" + walkIntoSample() : "")
                + (interaction != null ? interaction.sample : recordInteractions ? CourseInteraction.BLANK : "") + "\n");
        events.clear();
    }

    // PathRenderer draws this cached set for the remaining path. Only the
    // development executor exposes it by name, not the public IPathExecutor.
    private String walkIntoSample() throws IOException {
        if (!course.tight()) return "";
        var current = bot.getPathingBehavior().getCurrent();
        if (current == null) return "";
        try {
            if (walkInto == null) walkInto = current.getClass().getMethod("toWalkInto");
            Set<?> blocks = (Set<?>) walkInto.invoke(current);
            return blocks.stream().map(BlockPos.class::cast)
                    .map(pos -> pos.getX() + "," + pos.getY() + "," + pos.getZ())
                    .sorted().collect(Collectors.joining(";"));
        } catch (ReflectiveOperationException e) {
            throw new IOException("Tight courses need an unobfuscated PathExecutor.toWalkInto()", e);
        }
    }

    private String dropSample(Minecraft mc, LocalPlayer p) {
        if (course.sprintDrop()) return "\t" + course.dropDepth(p.getBlockZ() - course.start.getZ()) + "\t\t";
        if (course.vines()) return "\t\t" + course.vinesIntact(mc.level) + "\t"
                + mc.level.getBlockState(p.blockPosition()).is(Blocks.VINE);
        return "\t\t\t";
    }

    // Horizontal distance to the nearest segment of the current path. Keep the last path during coast.
    private String deviation(Vec3 p) {
        if (path.size() < 2) return "";
        double best = Double.POSITIVE_INFINITY;
        for (int i = 1; i < path.size(); i++) {
            BetterBlockPos a = path.get(i - 1), b = path.get(i);
            double x = p.x - a.x - 0.5, z = p.z - a.z - 0.5;
            double dx = b.x - a.x, dz = b.z - a.z, lengthSq = dx * dx + dz * dz;
            double t = lengthSq == 0 ? 0 : Math.clamp((x * dx + z * dz) / lengthSq, 0.0, 1.0);
            best = Math.min(best, Math.hypot(x - dx * t, z - dz * t));
        }
        return Double.toString(best);
    }
}
