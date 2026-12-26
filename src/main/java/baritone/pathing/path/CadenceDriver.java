/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.path;

import baritone.Baritone;
import baritone.behavior.look.CombatAimMath;
import baritone.altoclef.AltoClefSettings;
import baritone.api.Settings.CadenceModelChoice;
import baritone.api.pathing.calc.IPath;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.Rotation;
import baritone.api.utils.input.Input;
import baritone.behavior.PathingBehavior;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.movements.*;
import baritone.pathing.neural.*;
import baritone.utils.BlockStateInterface;
import baritone.utils.ExperimentalMovement;
import baritone.utils.InputOverrideHandler;
import baritone.utils.accessor.ILivingEntity;
import baritone.utils.accessor.ILocalPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.UseEffects;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/**
 * One bounded commitment to a sequence of ordinary, already planned movements.
 * A* keeps owning the goal. The network chooses how to get there, including a
 * direct line to a later point in the sequence. Re-observe from the live player
 * every tick so equipment, changed geometry and lost momentum take effect.
 */
final class CadenceDriver {
    enum Result { ACTIVE, ARRIVED, RESUME, REBASE, YIELD }
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private static final boolean PROFILE = Boolean.getBoolean("soprano.cadence.profile");
    private static final boolean RECORD_LINE = Boolean.getBoolean("soprano.cadence.recordLine");
    private static final int WINDOW = 72;
    private static final double ASTRAY = 6;
    private static final Action[] ACTIONS = Action.values();

    private static final class Weights {
        private static final String OVERRIDE = System.getProperty("soprano.cadence.model");
        private static CadenceModelChoice selected;
        private static CompletableFuture<CadenceModel> current;
        private static volatile CadenceModel jumpModel, approachModel, lineModel, cornerModel, neoModel;

        static synchronized boolean loading() {
            return current!=null && !current.isDone();
        }

        private static CadenceModel loadJumps(String name) throws IOException {
            try (InputStream input=CadenceDriver.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-"+name+".bin")) {
                CadenceModel jumps=CadenceModel.readFlight(input);
                var session=jumps.new Session();
                float[] sample=new float[Flight.INPUTS];
                for (int i=0;i<4;i++) session.logits(sample);
                if (TRACE) System.out.println("CADENCE jumpModel parameters="+jumps.parameters()+" surface="+name);
                return jumps;
            }
        }

        private static CadenceModel loadLines() throws IOException {
            try (InputStream input=CadenceDriver.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-Line.bin")) {
                CadenceModel lines=CadenceModel.readLineTime(input);
                var session=lines.new Session();
                float[] sample=new float[LineTime.INPUTS];
                for (int i=0;i<4;i++) session.logits(sample);
                if (TRACE) System.out.println("CADENCE lineModel parameters="+lines.parameters());
                return lines;
            }
        }

        private static CadenceModel loadCorners() throws IOException {
            try (InputStream input=CadenceDriver.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-Corner.bin")) {
                CadenceModel corners=CadenceModel.readCorner(input);
                var session=corners.new Session();
                float[] sample=new float[Corner.INPUTS];
                for (int i=0;i<4;i++) session.logits(sample);
                if (TRACE) System.out.println("CADENCE cornerModel parameters="+corners.parameters());
                return corners;
            }
        }

        private static CadenceModel loadNeos() throws IOException {
            try (InputStream input=CadenceDriver.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1-Neo.bin")) {
                CadenceModel neos=CadenceModel.readNeo(input);
                var session=neos.new Session();
                float[] sample=new float[Neo.INPUTS];
                for (int i=0;i<4;i++) session.logits(sample);
                if (TRACE) System.out.println("CADENCE neoModel parameters="+neos.parameters());
                return neos;
            }
        }

        // Keep at most one load in flight. A switch during a jump is handled
        // like a request to disable, retaining the previous landing plan.
        static synchronized CadenceModel ready() {
            CadenceModelChoice wanted = OVERRIDE == null ? Baritone.settings().cadenceModel.value
                    : CadenceModelChoice.BUNDLED;
            if (current != null && !current.isDone()) return null;
            if (selected != wanted || current == null) {
                Minecraft mc = Minecraft.getInstance();
                selected = wanted;
                current = CompletableFuture.supplyAsync(() -> load(mc,wanted), Baritone.getExecutor())
                        .exceptionally(error -> {
                            System.err.println("Cadence-1 loader failed. " + error);
                            return null;
                        });
            }
            return current.getNow(null);
        }

        private static InputStream bundled() {
            return CadenceDriver.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1.bin");
        }

        private static InputStream open(Minecraft mc, CadenceModelChoice choice) throws IOException {
            if (OVERRIDE != null) return Files.newInputStream(Path.of(OVERRIDE));
            if (choice == CadenceModelChoice.BUNDLED) return bundled();
            String suffix = switch (choice) {
                case FULL -> "Full";
                case DISTILLED -> "Distilled";
                case BASELINE -> "Baseline";
                case MEDIUM -> "Medium";
                case TAKEOFF -> "Takeoff";
                case TAKEOFF_FULL -> "Takeoff-Full";
                default -> throw new IOException("Unknown model");
            };
            return Files.newInputStream(mc.gameDirectory.toPath().resolve("baritone/cadence/Cadence-1-" + suffix + ".bin"));
        }

        static CadenceModel load(Minecraft mc, CadenceModelChoice choice) {
            long started = System.nanoTime();
            boolean fallback=false;
            String requested=OVERRIDE==null ? choice.name():"override";
            try {
                CadenceModel model;
                try (InputStream in=open(mc,choice)) {
                    model=CadenceModel.read(in);
                } catch (IOException | RuntimeException error) {
                    // Keep the learned controller in charge when only the
                    // optional file is missing or corrupt. Never label the
                    // included student as the model the player requested.
                    if (OVERRIDE==null && choice==CadenceModelChoice.BUNDLED) throw error;
                    System.err.println("Cadence-1 failed to read "+requested+". "+error.getMessage());
                    try (InputStream in=bundled()) {
                        model=CadenceModel.read(in);
                    }
                    fallback=true;
                }
                if (jumpModel==null) jumpModel=loadJumps("Flight");
                if (approachModel==null) approachModel=loadJumps("Approach");
                if (lineModel==null) lineModel=loadLines();
                if (cornerModel==null) cornerModel=loadCorners();
                if (neoModel==null) neoModel=loadNeos();
                // The first invocation can cost more than a client tick while
                // HotSpot compiles the inner loops and starts the helper.
                // Exercise both the matrix products and action selection here,
                // before publishing the model to the game thread.
                CadenceModel.Session warmup = model.new Session();
                Frame sample = new Frame();
                for (int i=0; i<3; i++) warmup.choose(sample);
                Trajectory.warmup(model,jumpModel,lineModel);
                Flow.warmup();
                if (fallback) mc.execute(() -> Baritone.settings().logger.value.accept(Component.literal(
                        "Cadence-1 could not load "+requested+". Using the bundled model. Check the game log.")));
                if (TRACE) System.out.println("CADENCE loaded parameters=" + model.parameters()
                        + " choice=" + (fallback ? "BUNDLED" : requested)
                        + " loadMs=" + (System.nanoTime()-started)/1_000_000);
                return model;
            } catch (IOException | RuntimeException error) {
                System.err.println("Cadence-1 could not load the selected model. " + error.getMessage());
                mc.execute(() -> Baritone.settings().logger.value.accept(Component.literal(
                        "Cadence-1 could not load " + (OVERRIDE == null ? choice : "the model override")
                                + ". Using Soprano movement. Check the game log.")));
                return null;
            }
        }
    }

    /** The game thread never waits for disk or decompression. */
    static CadenceModel readyModel() {
        return Weights.ready();
    }

    static boolean loading() {
        return Weights.loading();
    }

    int from;
    int end;
    private final PathingBehavior behavior;
    private IPath path;
    private boolean extended;
    private final CadenceTerrain terrain;
    private final MotionGuard guard;
    private final Trajectory forecast;
    private List<Vec3> projection = List.of();
    private int drawnAt = -1;
    private final CadenceModel model;
    private final CadenceModel.Session actor;
    private long decisionNs, setupNs;
    private double offset;
    private final Guide advice, route;
    private final Flight jump;
    private RunUp runUp;
    private Flight.Target brakingFor;
    private final Flight.Plan plan=new Flight.Plan();
    private Flight.Target retryStep;
    private float[] retryRanks;
    private final CadenceModel.Session jumpActor, approachActor;
    private final Corner corner;
    private final CadenceModel.Session cornerActor;
    private Corner.Turn turn;
    private final Neo neo;
    private final CadenceModel.Session neoActor;
    private Neo.Edge wrap;
    // outlives the driver, so a new window is just more map and not a new idea
    private Flow flow;
    private Flow.Pool pool;
    private boolean handover;
    private int jumpTick=-1, adviceIndex, launchFrom;
    private double takeoffFloor;
    private boolean committed;
    private final float[] choices=new float[ACTIONS.length];
    private final Frame frame = new Frame();
    private final boolean rolling;
    private final int reconsiderAt;
    private double lastFloor, high;
    private double previousX=Double.NaN,previousY,previousZ;
    private int ticks, flowIndex, flowStuck, stalled, contacts, airborne, settled, reached;
    private boolean safe, sprint, stopping, settlingGoal, changedAhead;
    private boolean needsStroke;
    private MotionGuard.Exit exit = MotionGuard.Exit.RELEASE;
    private Keys sent = Keys.NONE;

    private CadenceDriver(PathingBehavior behavior, IPath path, int from, CadenceTerrain terrain, Guide route,
                          CadenceModel model,boolean ford) {
        this.behavior = behavior;
        this.path = path;
        this.from = from;
        this.end = from+route.last();
        this.rolling = route.last() == WINDOW && end < path.movements().size();
        this.terrain = terrain;
        this.advice = route;
        int window=RacingLine.window(advice,terrain);
        reconsiderAt=RacingLine.nextWindow(advice,terrain,window);
        Guide selected=advice;
        if (window>0) {
            RacingLine lines=new RacingLine(terrain,advice,window);
            selected=lines.choose(snapshot(behavior.ctx.player()),Weights.lineModel.new Session(),jumpsAllowed(behavior));
            if (TRACE && lines.proposals()>1) System.out.printf(Locale.ROOT,
                    "CADENCE lines choices=%d selected=%b length=%.2f via=%.2f peak=%.2f saving=%.2f%n",
                    lines.proposals(),selected!=advice,selected.length(),advice.length(),lines.peak(),lines.savedTicks());
        }
        this.route=RacingLine.corners(terrain,selected);
        this.jump = new Flight(terrain,advice);
        this.jumpActor = Weights.jumpModel.new Session();
        this.approachActor = Weights.approachModel.new Session();
        this.corner = new Corner(terrain,advice);
        this.cornerActor = Weights.cornerModel.new Session();
        this.neo = new Neo(terrain,advice);
        this.neoActor = Weights.neoModel.new Session();
        this.lastFloor = route.y(0);
        Passages passages=new Passages(terrain,advice,ford);
        this.guard = new MotionGuard(terrain,Baritone.settings().maxFallHeightNoWater.value>=2,advice,
                fallLimit(behavior.ctx.player()),passages);
        this.forecast = new Trajectory(terrain,advice,model,Weights.jumpModel,Weights.approachModel,guard);
        this.model = model;
        this.actor = model.new Session();
        if (TRACE) System.out.println("CADENCE start from=" + from + " end=" + end);
    }

    static CadenceDriver begin(PathingBehavior behavior, IPath path, int from, BlockStateInterface bsi) {
        return begin(behavior,path,from,bsi,null);
    }

    /** Same run, next window. The flow cuts corners, so the feet only have to be near the node. */
    static CadenceDriver follow(CadenceDriver last, IPath path, int from, BlockStateInterface bsi) {
        Vec3 feet=last.behavior.ctx.player().position();
        BetterBlockPos node=path.positions().get(from);
        if (Math.hypot(feet.x-node.x-.5,feet.z-node.z-.5)>ASTRAY || Math.abs(feet.y-node.y)>3) return null;
        return begin(last.behavior,path,from,bsi,last.flow);
    }

    boolean flowing() { return flow!=null && flow.active(); }
    /** Still running, or let go of the keys this very tick. */
    boolean flowed() { return flowing() || handover; }

    private static CadenceDriver begin(PathingBehavior behavior, IPath path, int from, BlockStateInterface bsi, Flow flow) {
        long started=PROFILE ? System.nanoTime() : 0;
        LocalPlayer player = behavior.ctx.player();
        CadenceModel model = readyModel();
        if (model == null || !player.onGround() || !eligible(behavior) || busy(behavior)
                || behavior.wantsMovementHandoff()
                || flow==null && !path.positions().get(from).equals(behavior.ctx.playerFeet())) return null;
        CadenceTerrain terrain = new CadenceTerrain();
        terrain.refresh(bsi);
        Guide route = new Guide(WINDOW+1);
        BetterBlockPos start = path.positions().get(from);
        boolean ford=false;
        int lastBank=0;
        double base = terrain.feet(start,from<path.movements().size() && path.movements().get(from) instanceof MovementCadenceWade);
        if (!Double.isFinite(base) || flow==null && Math.abs(player.getY()-base) > 0.51) return null;
        route.start(start.x+0.5,base,start.z+0.5);
        for (int i=from; i<Math.min(from+WINDOW,path.movements().size()); i++) {
            Movement movement=(Movement)path.movements().get(i);
            if (!clear(movement,bsi,behavior)) {
                if (TRACE) System.out.println("CADENCE boundary index="+i+" movement="
                        +movement.getClass().getSimpleName()+" reason=interaction-or-special");
                break;
            }
            BetterBlockPos dest = movement.getDest();
            boolean crossing=movement instanceof MovementCadenceWade;
            double feet = terrain.feet(dest,crossing);
            if (!Double.isFinite(feet) || (crossing ? feet>base || base-feet>Math.min(2,fallLimit(player))
                    : movement instanceof MovementFall
                    ? base-feet<2 || base-feet>fallLimit(player) || Math.floor(base)!=base || Math.floor(feet)!=feet
                    || Flight.floorAt(terrain,dest.x+0.5,feet,dest.z+0.5)!=Material.STONE
                    : Math.abs(base-feet)>1.1251)) {
                if (TRACE) System.out.println("CADENCE boundary index="+i+" movement="
                        +movement.getClass().getSimpleName()+" reason=unsupported-height");
                break;
            }
            // The node coordinates of a fence and an ordinary exit platform
            // can have identical Y. Flight verifies the actual half-block drop.
            if (movement instanceof MovementParkour && feet<base-0.5001) break;
            ford|=crossing;
            route.add(dest.x+0.5,feet,dest.z+0.5);
            base = feet;
            if (!crossing || !Passages.stream(terrain,dest.x,dest.y,dest.z)) lastBank=route.last();
        }
        // The bank can be a regular ascend or descend. Include it only
        // after checking the same headroom, clicks, floor and height as
        // any other step. Never end a partial segment in a current.
        if (lastBank == 0) return null;
        if (lastBank<route.last()) {
            Guide dry=new Guide(lastBank+1);
            dry.start(route.x(0),route.y(0),route.z(0));
            for (int i=1;i<=lastBank;i++) dry.add(route.x(i),route.y(i),route.z(i));
            route=dry;
        }
        CadenceDriver driver=new CadenceDriver(behavior,path,from,terrain,route,model,ford);
        if (flow!=null) {
            flow.world(terrain);
            driver.flow=flow;
            driver.lastFloor=player.getY();
        }
        driver.pool=driver.pool();
        if (PROFILE) driver.setupNs=System.nanoTime()-started;
        return driver;
    }

    // the guide stops at the bank because the network can't swim. running in is fine though, unless there's a boat to launch
    private Flow.Pool pool() {
        if (end>=path.movements().size() || BoatTrip.ready(behavior.ctx.player())) return null;
        Movement m=(Movement)path.movements().get(end);
        BlockStateInterface bsi=behavior.baritone.bsi;
        if (!(m instanceof MovementTraverse || m instanceof MovementDescend || m instanceof MovementDiagonal || m instanceof MovementFall)
                || !m.toBreak(bsi).isEmpty() || !m.toPlace(bsi).isEmpty() || !m.toWalkInto(bsi).isEmpty()) return null;
        BetterBlockPos in=m.getDest(),far=in;
        double drop=advice.y(advice.last())-in.y;
        // a proper cliff wants a proper lake under it
        if (drop>Math.min(3,fallLimit(behavior.ctx.player())) && (drop>14 || !still(in.below())) || !still(in)) return null;
        for (int i=end+2;i<path.positions().size() && i<=end+4;i++) {
            BetterBlockPos next=path.positions().get(i);
            if (next.y!=in.y || !still(next)) break;
            far=next;
        }
        return new Flow.Pool(in.x+.5,in.y,in.z+.5,far.x+.5,far.z+.5);
    }

    private boolean still(BetterBlockPos p) {
        return terrain.at(p.x,p.y,p.z)==Material.WATER && terrain.liquidState(p.x,p.y,p.z)==0;
    }

    private static int fallLimit(LocalPlayer p) {
        return Math.min(3,Math.min(Baritone.settings().maxFallHeightNoWater.value,
                (int)Math.floor(p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE))));
    }

    private static boolean clear(Movement m, BlockStateInterface bsi, PathingBehavior behavior) {
        if (m instanceof MovementTraverse t) {
            if (t.onLavaShore()) return false;
        } else if (m instanceof MovementDiagonal d) {
            if (d.onLavaShore(bsi)) return false;
        } else if (m instanceof MovementParkour || m instanceof MovementCadenceJump
                || m instanceof MovementMomentum || m instanceof MovementNeo) {
            // The stock table may have offered the same wall jump first.
            if (m instanceof MovementNeo && (!ExperimentalMovement.allowNeos()
                    || !Baritone.settings().sprintJumpingDiagonals.value
                    || Math.abs(m.getSrc().x-m.getDest().x)+Math.abs(m.getSrc().z-m.getDest().z)>3)) return false;
            if (m instanceof MovementMomentum momentum && (!ExperimentalMovement.allowMomentumJumps()
                    || !momentum.cadenceFlight())) return false;
            int dx = Math.abs(m.getSrc().x-m.getDest().x), dz = Math.abs(m.getSrc().z-m.getDest().z);
            boolean wide=m instanceof MovementCadenceJump && Flight.Gap.supports(dx,dz);
            if (wide && (m.getSrc().y!=m.getDest().y
                    || Math.max(dx,dz)==5 && !ExperimentalMovement.allowMomentumJumps())) return false;
            if (!ExperimentalMovement.allowParkour() || !jumpsAllowed(behavior) || !Baritone.settings().allowSprint.value
                    || behavior.ctx.player().getFoodData().getFoodLevel() <= 6
                    || dx*dz!=0 && !Baritone.settings().sprintJumpingDiagonals.value || !wide && Math.hypot(dx,dz)>4
                    || m.getDest().y>m.getSrc().y && !ExperimentalMovement.allowParkourAscend()
                    || m.getDest().y<m.getSrc().y && fallLimit(behavior.ctx.player())<1) return false;
        } else if (m instanceof MovementCadenceWade) {
            if (Baritone.settings().assumeWalkOnWater.value || CalculationContext.frostWalkerLevel(behavior.ctx.player())>0
                    || m.getSrc().y-m.getDest().y>fallLimit(behavior.ctx.player())) return false;
        } else if (m instanceof MovementPillar) {
            if (!bsi.get0(m.getSrc()).is(net.minecraft.world.level.block.Blocks.LADDER)) return false;
        } else if (m instanceof MovementFall) {
            int drop=m.getSrc().y-m.getDest().y;
            if (drop<2 || drop>fallLimit(behavior.ctx.player())) return false;
        } else if (!(m instanceof MovementAscend || m instanceof MovementDescend)) {
            return false;
        }
        if (m.isTargetingBlock() || !bsi.worldContainsLoadedChunk(m.getDest().x,m.getDest().z)) return false;
        m.resetBlockCache();
        if (!m.toBreak(bsi).isEmpty() || !m.toPlace(bsi).isEmpty()) return false;
        // A diagonal records both optional side columns. A solid outside
        // corner does not require interaction. The exact swept body must
        // still fit, and doors, gates and other interactions stay with Soprano.
        for (var pos:m.toWalkInto(bsi)) {
            if (!(m instanceof MovementDiagonal) || !bsi.worldContainsLoadedChunk(pos.getX(),pos.getZ())
                    || !bsi.get0(pos).isCollisionShapeFullBlock(bsi.access,pos)) return false;
        }
        return true;
    }

    private static boolean eligible(PathingBehavior behavior) {
        LocalPlayer p = behavior.ctx.player();
        return Baritone.settings().cadenceMovement.value && !Baritone.settings().pathThroughCachedOnly.value
                && !ExperimentalMovement.inNether(behavior.ctx.world()) && !p.isPassenger() && !p.isFallFlying()
                && !p.getAbilities().flying && !p.noPhysics && !p.isSleeping() && !p.isSwimming()
                && !p.isInLava() && !p.hasEffect(MobEffects.LEVITATION)
                && p.getBbWidth()==0.6f && (p.getBbHeight()==1.8f || p.getBbHeight()==1.5f)
                && !SprintPolicy.careful(false,false,p.getHealth(),false);
    }

    private static boolean busy(PathingBehavior behavior) {
        InputOverrideHandler keys = behavior.baritone.getInputOverrideHandler();
        return keys.settleActive() || keys.isInputForcedDown(Input.CLICK_LEFT) || keys.isInputForcedDown(Input.CLICK_RIGHT)
                || behavior.baritone.getLookBehavior().hasBlockTarget() || keys.sprintLocked()
                || behavior.baritone.getInventoryBehavior().handWaitingOnSwap();
    }

    private static boolean jumpsAllowed(PathingBehavior behavior) {
        return ExperimentalMovement.jumpMoveAllowed(ExperimentalMovement.inNether(behavior.ctx.world()),false,
                Baritone.settings().cadenceMovement.value,AltoClefSettings.getInstance().jumpsOffUntilTick(),
                behavior.ctx.world().getGameTime());
    }

    private boolean stillClear() {
        // Only inspect the window the policy can act upon. A moving piston,
        // broken support or a new interaction hands control back immediately.
        int fromPoint = adviceIndex;
        int toPoint = Math.min(advice.last(),fromPoint+Frame.LOOK);
        for (int i=fromPoint; i<toPoint; i++) {
            Movement m = (Movement)path.movements().get(from+i);
            if (!clear(m,behavior.baritone.bsi,behavior) || terrain.feet(m.getDest(),m instanceof MovementCadenceWade) != advice.y(i+1)) return false;
        }
        return true;
    }

    boolean safeToCancel() { return safe; }
    boolean sprinting() { return sprint; }
    int position() { return from + reached; }
    boolean settlingGoal() { return settlingGoal; }

    // A plain splice keeps every movement under the current guide. Keep
    // steering a committed flight through touchdown, then let the new guide
    // see beyond the former endpoint before choosing the next input.
    void append(SplicedPath continuation) {
        if (end == path.movements().size() && end < continuation.movements().size()) {
            extended = true;
            settlingGoal = false;
        }
        path = continuation;
    }

    // The guide and any active jump use coordinates relative to 'from'.
    // Only the absolute indices move when old history is discarded.
    void trim(IPath shorter, int removed) {
        from -= removed;
        end -= removed;
        path = shorter;
    }

    List<Vec3> preview() {
        int age=behavior.ctx.player().tickCount-drawnAt;
        return age>=0 && age<=1 ? projection : List.of();
    }

    // Project from measured velocity with the actual movement yaw. Only
    // the first input or the current jump is committed. Replace it
    // next tick, including through jumps, vetoes and coast corrections.
    private void predict(Body actual, Keys effective) {
        if (!Baritone.settings().renderPath.value || !Baritone.settings().cadencePreview.value) return;
        if (flowing()) {
            List<Vec3> line=new ArrayList<>();
            for (double[] p:flow.ahead(30)) line.add(new Vec3(p[0],p[1],p[2]));
            projection=List.copyOf(line);
            drawnAt=behavior.ctx.player().tickCount;
            return;
        }
        forecast.predict(actual,effective,behavior.ctx.player().getYRot(),lastFloor,route,!rolling,plan,jumpTick,
                jumpsAllowed(behavior),ExperimentalMovement.allowParkour(),Baritone.settings().sprintJumpingDiagonals.value);
        List<Vec3> line=new ArrayList<>(forecast.size());
        for (int i=0; i<forecast.size(); i++) line.add(new Vec3(forecast.x(i),forecast.y(i),forecast.z(i)));
        projection=List.copyOf(line);
        drawnAt=behavior.ctx.player().tickCount;
    }

    private Result done(Result result, String why) {
        if (TRACE) System.out.println("CADENCE " + result + " reason=" + why + " ticks=" + ticks);
        return result;
    }

    Result tick() {
        if (!PROFILE) return next();
        long started = System.nanoTime();
        decisionNs = -1;
        Result result = next();
        long totalNs = System.nanoTime()-started+setupNs;
        setupNs=0;
        // The lab can keep the actual rendered forecast alongside the
        // inputs. Serialize after timing and only with profiling enabled.
        if (RECORD_LINE && !projection.isEmpty()) {
            StringBuilder line=new StringBuilder("CADENCE_PROJECTION ").append(drawnAt);
            for (Vec3 p:projection) line.append(' ').append(p.x).append(' ').append(p.y).append(' ').append(p.z);
            System.out.println(line);
        }
        if (decisionNs >= 0) System.out.println("CADENCE profile actorNs=" + decisionNs + " controlNs=" + totalNs
                + " playerTick=" + behavior.ctx.player().tickCount);
        return result;
    }

    private Result next() {
        projection=List.of();
        settlingGoal = false;
        LocalPlayer player=behavior.ctx.player();
        Body b = snapshot(player);
        terrain.refresh(behavior.baritone.bsi);
        offset=Math.sqrt(advice.lateralSquared(b.x,b.z));
        if (b.water && !guard.wading(b,previousX,previousY,previousZ)) return done(Result.RESUME,"water-depth");
        previousX=b.x;
        previousY=b.y;
        previousZ=b.z;
        if (b.climbing && !guard.onLadder(b) && !corner.crossingVine(b,turn)) return done(Result.RESUME,"ladder-changed");
        if (b.ground || b.climbing) {
            lastFloor = b.y;
            airborne = 0;
        } else if (++airborne > 48 || b.lava || player.isPassenger()) {
            return done(Result.RESUME,"lost-footing");
        }
        ticks++;
        boolean approach=jumpTick>0 && turn==null && wrap==null && plan.target.gap()!=null
                && jumpTick<=plan.approach();
        if (brakingFor!=null || approach && (busy(behavior) || behavior.wantsMovementHandoff()
                || !eligible(behavior) || readyModel()!=model || !jumpsAllowed(behavior))) {
            return stopAtLip(b);
        }
        // whoever wants the wheel gets it once we're down. letting go halfway over a gap is how you find out how deep it is
        if (!b.ground && flow!=null && flow.flying() && (stopping || busy(behavior) || behavior.wantsMovementHandoff() || !eligible(behavior))) {
            InputOverrideHandler keys=behavior.baritone.getInputOverrideHandler();
            keys.setInputForceState(Input.CLICK_LEFT,false);
            keys.setInputForceState(Input.CLICK_RIGHT,false);
            adviceIndex=advice.nearestNode(b);
            if (flow(b)) return Result.ACTIVE;
        }
        if (busy(behavior)) {
            // an airborne hop of ours is an ordinary carry from here on
            if (flow!=null) flow.drop();
            boolean planned = committed && jumpTick>=0;
            // An ordinary hop can also depend on holding forward to reach
            // support, or crouching to avoid bouncing off a slime landing.
            boolean needsInput = exit==MotionGuard.Exit.CARRY || exit==MotionGuard.Exit.CUSHION;
            if (b.ground || !(planned || needsInput)) {
                // Before takeoff or after landing, leave the interaction and its aim alone.
                stopping = true;
                releaseMovement();
                safe = b.ground;
                return done(Result.YIELD,"interaction");
            }
            // Dropping the movement keys mid-flight can strand the player in a gap.
            // Keep checking the planned landing. Do not aim a bot click at whatever
            // the landing turn happens to face. The owner can request it again.
            InputOverrideHandler keys=behavior.baritone.getInputOverrideHandler();
            keys.setInputForceState(Input.CLICK_LEFT,false);
            keys.setInputForceState(Input.CLICK_RIGHT,false);
            if (keys.sprintLocked()) b.sprintAllowed=false;
            if (TRACE) System.out.println("CADENCE landingBeforeInteraction playerTick=" + player.tickCount
                    + " exit=" + (planned ? "FLIGHT" : exit));
            if (!planned) return completeLanding(b);
        }
        if (jumpTick>=0) {
            if (jumpTick<plan.length && (committed || !behavior.wantsMovementHandoff()
                    && eligible(behavior) && readyModel()==model) && continueJump(b)) return Result.ACTIVE;
            if (TRACE) System.out.printf(Locale.ROOT,
                    "CADENCE %s from=%d targetError=%.4f ground=%b step=%d/%d%n",
                    b.ground && jumpTick==plan.length ? "landed":"arcChanged",from+launchFrom,plan.target.distance(b),
                    b.ground,jumpTick,plan.length);
            if (approach) return stopAtLip(b);
            jumpTick=-1;
            turn=null;
            wrap=null;
            committed=false;
        }
        route.update(b,terrain,frame,!rolling);
        // the guide's cursor waits for us at steps we went around
        boolean flowed=flowing();
        adviceIndex=route==advice && !flowed ? route.index() : advice.nearestNode(b);
        if (route.progress()>high+0.06) {
            high=route.progress();
            stalled=0;
        } else stalled++;
        // so count nodes instead
        flowStuck=adviceIndex==flowIndex ? flowStuck+1 : 0;
        flowIndex=adviceIndex;
        if (flowed) stalled=flowStuck>40 ? 19 : 0;
        // dead still in the middle of a path means everything got vetoed, and it'll be vetoed again next tick. don't sleep on it
        // same for shuffling back and forth on the spot
        else if (b.ground && ticks>4 && b.vx*b.vx+b.vz*b.vz<.004 && !frame.finalEdge()) stalled+=3;
        // Sliding along a face can still make full progress down the path.
        contacts = stalled>0 && b.horizontal && !b.minor && !b.climbing ? contacts+1 : 0;
        // Expose real grounded progress for lookahead and the path renderer.
        // A projected cursor alone can be several nodes ahead of a landing.
        boolean onRoute = b.ground && behavior.ctx.playerFeet().equals(path.positions().get(from+adviceIndex));
        boolean near=flowing() && b.ground && Math.hypot(b.x-advice.x(adviceIndex),b.z-advice.z(adviceIndex))<ASTRAY
                && Math.abs(b.y-advice.y(adviceIndex))<=3;
        if (onRoute || near) reached = adviceIndex;
        if (near && reached>0 && !behavior.wantsMovementHandoff() && !stopping && eligible(behavior)
                && (extended || rolling && reached>=WINDOW/2)) return done(Result.REBASE,"next-window");
        if (onRoute && !b.water && !guard.wading(b) && !behavior.wantsMovementHandoff()
                && (extended && !stopping && exit==MotionGuard.Exit.RELEASE || rolling && reached>=WINDOW/2
                || reached>=reconsiderAt && reached+5<=advice.last() && !busy(behavior) && eligible(behavior))) {
            return done(Result.REBASE,"next-window");
        }
        // same at a run. whatever comes next starts with our speed instead of our leftovers
        if (!rolling && end<path.movements().size() && flowing() && b.ground && exit==MotionGuard.Exit.RELEASE
                && path.positions().get(end).equals(behavior.ctx.playerFeet()) && Math.abs(b.y-advice.y(advice.last()))<=.075
                && !behavior.wantsMovementHandoff()) {
            return done(Result.ARRIVED,"next-movement");
        }
        if (!rolling && end<path.movements().size() && frame.finalEdge() && b.ground
                && exit==MotionGuard.Exit.RELEASE && path.positions().get(end).equals(behavior.ctx.playerFeet())
                && Math.abs(frame.verticalError(b))<=0.075 && !behavior.wantsMovementHandoff()) {
            // A gate or a specialized edge beyond the segment needs the next
            // movement's controls immediately. The trip is still in progress.
            return done(Result.ARRIVED,"next-movement");
        }
        if (frame.settled(b) && path.positions().get(end).equals(behavior.ctx.playerFeet())) {
            if (++settled>=2) return done(Result.ARRIVED,"settled");
        } else settled=0;
        if (!eligible(behavior) || readyModel()!=model || behavior.wantsMovementHandoff() || stalled>18 || contacts>7
                || ticks > 90+route.length()*24 || offset>Guide.MAX_DEVIATION) {
            stopping=true;
            changedAhead=false;
        } else if (!stopping && !(flowed && !b.ground) && !stillClear()) {
            // it's ten nodes away. the hop we're in the middle of gets checked against the real world every tick anyway
            stopping=changedAhead=true;
        }
        if (stopping && b.ground) {
            if (exit==MotionGuard.Exit.STEP && guard.assess(b,Keys.NONE,player.getYRot(),lastFloor,route)==MotionGuard.Exit.REJECT
                    && apply(b,sent,"step-through")) return Result.ACTIVE;
            if (exit==MotionGuard.Exit.BRAKE && apply(b,Action.BRAKE.keys(frame,b),"handoff-brake")) {
                return Result.ACTIVE;
            }
            if (behavior.wantsMovementHandoff()) {
                releaseMovement();
                safe = true;
                return done(Result.YIELD,"pause");
            }
            // A new obstacle several nodes ahead can shorten the usable
            // stretch. Rebuild it on the same tick as a verified landing,
            // without an unrelated steering input. Advancing at least one
            // real node prevents re-entering the same refusal recursively.
            if (changedAhead && (onRoute || near) && reached>0 && reached<advice.last()) {
                return done(Result.REBASE,"changed-ahead");
            }
            return done(Result.RESUME,"interrupted");
        }

        boolean predicted=false;
        if (!stopping && settled==0) {
            // The segment ends at the start of a runway. Treating it as a
            // stopping point makes the ordinary policy walk the last block.
            if (flow(b)) return Result.ACTIVE;
            // whoever is next steers by the guide's cursor, and that can be a hill behind us. they'd turn around for it
            if (flowed && b.ground && adviceIndex>0 && adviceIndex<advice.last()) {
                reached=adviceIndex;
                handover=true;
                return done(Result.REBASE,"flow-handover");
            }
            if (carryIntoRun(b)) return Result.ACTIVE;
            if (turnAhead(b) || neoAhead(b) || jumpAhead(b)) return Result.ACTIVE;
            long start=PROFILE ? System.nanoTime() : 0;
            System.arraycopy(actor.logits(frame.vector),0,choices,0,choices.length);
            // tiptoeing over a ledge is for when nothing else works. there's a whole clutch department for the rest
            for (int i=0;i<choices.length;i++) if (i!=Action.CREEP.ordinal())
                choices[Action.CREEP.ordinal()]=Math.min(choices[Action.CREEP.ordinal()],choices[i]-1);
            if (PROFILE) decisionNs=Math.max(0,decisionNs)+System.nanoTime()-start;
            needsStroke=guard.needsStroke(b,frame);
            predicted=true;
            if (retryStep!=null && stepSetup(b)) return Result.ACTIVE;
            Action running=guard.downhill(b,frame,route,choices);
            if (running!=null && apply(b,running.keys(frame,b),running.name())) return Result.ACTIVE;
            if (nextChoice(b,true)) return Result.ACTIVE;
            // Feet leave the bottom on the first stroke. Continue ranking
            // the network's swimming inputs while buoyant. The dry landing
            // fallback would just release jump and sink again.
            if ((b.water || guard.onLadder(b)) && !b.ground) {
                for (int attempt=1;attempt<ACTIONS.length;attempt++) {
                    if (nextChoice(b,false)) return Result.ACTIVE;
                }
            }
        } else if (!stopping && apply(b,Keys.NONE,"settled")) return Result.ACTIVE;
        if (b.ground) {
            // A veto is local to this tick. Preserve a previously certified
            // brake or stop, then try the remaining ranked neural actions.
            if (exit==MotionGuard.Exit.STEP && apply(b,sent,"step-through")) return Result.ACTIVE;
            if (exit==MotionGuard.Exit.BRAKE && apply(b,Action.BRAKE.keys(frame,b),"edge-brake")) {
                return Result.ACTIVE;
            }
            // An immediate handoff can run the next movement in this tick.
            // On ice even one more forward press can carry us over the lip.
            // Try a coast, then a brake, then a correction for lateral drift.
            if (!stopping && end==path.movements().size() && route.last()-route.index()<=Frame.LOOK
                    && b.vx*b.vx+b.vz*b.vz>0.0016) {
                if (apply(b,Keys.NONE,"goal-coast",Double.POSITIVE_INFINITY,true)) return Result.ACTIVE;
                Keys steer=guard.steerAfterCoast(b,route);
                if (apply(b,Action.BRAKE.keys(frame,b),"goal-brake",Double.POSITIVE_INFINITY,true)
                        || steer!=null && apply(b,steer,"goal-align",Double.POSITIVE_INFINITY,true)) {
                    return Result.ACTIVE;
                }
            }
            if (predicted) {
                for (int attempt=1;attempt<ACTIONS.length;attempt++) {
                    if (nextChoice(b,false)) return Result.ACTIVE;
                }
            }
            return done(Result.RESUME,"veto");
        }
        return completeLanding(b);
    }

    private boolean flow(Body b) {
        boolean mid=flow!=null && !b.ground && flow.flying();
        if (!mid && (!Baritone.settings().cadenceFlow.value || !jumpsAllowed(behavior) || !Baritone.settings().sprintJumpingDiagonals.value
                || fallLimit(behavior.ctx.player())<3)) {
            flow=null;
            return false;
        }
        if (flow==null) flow=new Flow(terrain,Baritone.getExecutor(),
                CombatAimMath.mouseQuantum(Minecraft.getInstance().options.sensitivity().get()));
        if (!b.ground && !flow.flying()) return false;
        flow.pool(extended ? null : pool);
        flow.parkour(ExperimentalMovement.allowParkour());
        flow.relay(!rolling && end<path.movements().size());
        long start=PROFILE ? System.nanoTime() : 0;
        Rotation current=behavior.ctx.playerRotations();
        Keys keys=flow.next(b,current.getYaw(),Baritone.settings().freeLook.value ? behavior.ctx.player().getYRot() : Float.NaN,
                advice,end==path.movements().size(),guard,this::copyAim);
        if (PROFILE) decisionNs=Math.max(0,decisionNs)+System.nanoTime()-start;
        if (keys==null) {
            if (TRACE) System.out.println("CADENCE flow off reason="+flow.why());
            return false;
        }
        Rotation desired=turnTarget(current,keys.forward()==0 ? current.getYaw() : keys.yaw());
        Rotation actual=behavior.baritone.getLookBehavior().getAimProcessor().peekRotation(desired);
        // if somebody takes over in the air they should hold what we held, and at the goal that's nothing
        exit=keys.forward()>0 && (keys.jump() || !b.ground) ? MotionGuard.Exit.CARRY : MotionGuard.Exit.RELEASE;
        // the goal only looks at which block we're over. it has to wait until we've stopped rolling through it
        settlingGoal=flow.finishing();
        safe=b.ground && !keys.jump() && !settlingGoal;
        return send(b,keys,new Keys(keys.forward(),0,keys.jump(),keys.sprint(),false,actual.getYaw(),actual.getPitch()),desired,"FLOW");
    }

    // During a setup hop, braking on the runway is still possible. After
    // the gap jump itself we must keep steering toward the far landing.
    private Result stopAtLip(Body b) {
        if (brakingFor==null) brakingFor=plan.target;
        jumpTick=-1;
        committed=false;
        Keys brake=jump.stopShort(b,brakingFor,this::copyAim);
        if (brake==null || b.ground && brake==Keys.NONE) {
            brakingFor=null;
            if (!b.ground) return completeLanding(b);
            releaseMovement();
            safe=true;
            return done(busy(behavior) || behavior.wantsMovementHandoff() ? Result.YIELD:Result.RESUME,"runway-stop");
        }
        InputOverrideHandler keys=behavior.baritone.getInputOverrideHandler();
        keys.setInputForceState(Input.CLICK_LEFT,false);
        keys.setInputForceState(Input.CLICK_RIGHT,false);
        Rotation current=behavior.ctx.playerRotations();
        Rotation desired=turnTarget(current,brake.forward()==0 ? current.getYaw():brake.yaw());
        Rotation actual=behavior.baritone.getLookBehavior().getAimProcessor().peekRotation(desired);
        Keys effective=new Keys(brake.forward(),0,false,false,false,actual.getYaw(),actual.getPitch());
        safe=false;
        exit=MotionGuard.Exit.RELEASE;
        send(b,brake,effective,desired,"runway-brake");
        return Result.ACTIVE;
    }

    // A pause, interaction or veto in the air cannot cancel the landing
    // we committed to. Recheck the previously simulated exit every tick.
    private Result completeLanding(Body b) {
        Keys continuation = switch (exit) {
            case STEP -> guard.onLadder(b) ? sent : Keys.NONE;
            case CARRY -> new Keys(1,0,false,sent.sprint() && b.canSprint(),false,sent.yaw(),0);
            case CUSHION -> new Keys(0,0,false,false,true,sent.yaw(),0);
            default -> Keys.NONE;
        };
        if (!apply(b,continuation,"landing") && !apply(b,Action.BRAKE.keys(frame,b),"brake")) {
            releaseMovement();
            stopping=true;
            safe=false;
        }
        return Result.ACTIVE;
    }

    // A turn does not press jump. Like a flight it can cross the lip
    // before the center of the player is over the second block. Keep
    // the verified inputs together until there is a safe place to stop.
    private boolean turnAhead(Body b) {
        turn=corner.next(b,route);
        if (turn==null || turn.target().y()<b.y && fallLimit(behavior.ctx.player())<1) {
            turn=null;
            return false;
        }
        long start=PROFILE ? System.nanoTime() : 0;
        float[] scores=cornerActor.logits(corner.observe(b,turn));
        if (PROFILE) decisionNs=Math.max(0,decisionNs)+System.nanoTime()-start;
        for (int i=0;i<3 && corner.choose(b,turn,scores,plan,this::copyAim);i++) {
            jumpTick=0;
            launchFrom=adviceIndex;
            takeoffFloor=b.y;
            if (continueJump(b)) {
                if (TRACE) System.out.println("CADENCE corner id="+plan.id+" rank="+(plan.rank+i)+" ticks="+plan.length);
                return true;
            }
            scores[plan.id]=Float.NEGATIVE_INFINITY;
        }
        turn=null;
        jumpTick=-1;
        return false;
    }

    private Flight.Aim copyAim() {
        var processor=behavior.baritone.getLookBehavior().getAimProcessor().fork();
        return new Flight.Aim() {
            private Rotation prev=behavior.ctx.playerRotations();

            public float turn(Keys request) {
                float yaw=request.forward()==0 ? prev.getYaw() : request.yaw();
                prev=processor.nextRotation(turnTarget(prev,yaw));
                return prev.getYaw();
            }
        };
    }

    private static Rotation turnTarget(Rotation current,float yaw) {
        return new Rotation(current.getYaw()+Rotation.normalizeYaw(yaw-current.getYaw()),current.getPitch());
    }

    private boolean neoAhead(Body b) {
        if (!ExperimentalMovement.allowNeos() || !ExperimentalMovement.allowParkour()
                || !Baritone.settings().sprintJumpingDiagonals.value || !jumpsAllowed(behavior)) return false;
        for (int side=0;side<2;side++) {
            wrap=neo.next(b,route,side!=0);
            if (wrap==null) continue;
            long start=PROFILE ? System.nanoTime():0;
            float[] scores=neoActor.logits(neo.observe(b,wrap));
            if (PROFILE) decisionNs=Math.max(0,decisionNs)+System.nanoTime()-start;
            for (int i=0;i<3 && neo.choose(b,wrap,scores,plan,this::copyAim);i++) {
                jumpTick=0;
                launchFrom=adviceIndex;
                takeoffFloor=b.y;
                if (continueJump(b)) {
                    if (TRACE) System.out.println("CADENCE neo span="+wrap.span()+" id="+plan.id+
                            " rank="+(plan.rank+i)+" lead="+Neo.lead(plan.id)+" ticks="+plan.length);
                    return true;
                }
                scores[plan.id]=Float.NEGATIVE_INFINITY;
            }
            wrap=null;
            jumpTick=-1;
        }
        return false;
    }

    private boolean jumpAhead(Body b) {
        retryStep=null;
        if (!jumpsAllowed(behavior)) return false;
        boolean parkour=ExperimentalMovement.allowParkour();
        if (parkour && ExperimentalMovement.allowMomentumJumps() && Baritone.settings().sprintJumpingDiagonals.value) {
            Flight.Target gap=RunUp.ahead(b,route,terrain);
            if (gap!=null && momentum(b,gap)) return true;
        }
        return jump.targets(b,route,parkour,target -> {
            if (corner.dropsBeside(b,target,advice,adviceIndex,behavior.ctx.player().getYRot())) return false;
            if (target.terminal() && end<path.movements().size()
                    && path.movements().get(end) instanceof MovementCadenceStair next
                    && jump.runningRise(b,target.x(),target.y(),target.z(),
                    Integer.signum(next.getDest().x-next.getSrc().x),Integer.signum(next.getDest().z-next.getSrc().z),
                    running -> launch(b,running))) return true;
            return launch(b,target);
        });
    }

    private boolean momentum(Body b,Flight.Target gap) {
        if (runUp==null) runUp=new RunUp(terrain,jump);
        long start=PROFILE ? System.nanoTime():0;
        boolean found=runUp.choose(b,gap,jumpActor,plan,this::copyAim);
        if (PROFILE) decisionNs=Math.max(0,decisionNs)+System.nanoTime()-start;
        if (!found) return false;
        jumpTick=0;
        takeoffFloor=b.y;
        launchFrom=adviceIndex;
        if (continueJump(b)) {
            if (TRACE) System.out.println("CADENCE momentum id="+plan.id+" rank="+plan.rank
                    +" hop="+plan.firstJump()+" launch="+plan.approach()+" ticks="+plan.length);
            return true;
        }
        jumpTick=-1;
        return false;
    }

    private boolean launch(Body b, Flight.Target target) {
        long start=PROFILE ? System.nanoTime() : 0;
        float[] scores=jump.scores(b,target,jumpActor,approachActor);
        if (PROFILE) decisionNs=Math.max(0,decisionNs)+System.nanoTime()-start;
        boolean diagonals=Baritone.settings().sprintJumpingDiagonals.value;
        for (int attempt=0;attempt<3;attempt++) {
            if (!jump.choose(b,target,scores,diagonals,plan,this::copyAim)) break;
            jumpTick=0;
            takeoffFloor=b.y;
            launchFrom=adviceIndex;
            if (continueJump(b)) {
                if (TRACE) System.out.printf(Locale.ROOT,
                        "CADENCE flight id=%d rank=%d lead=%d ticks=%d goal=%.2f,%.2f,%.2f surface=%s precise=%b%n",
                        plan.id,plan.rank+attempt,plan.approach(),plan.length,target.x(),target.y(),target.z(),
                        target.surface(),target.precise());
                return true;
            }
            // A quantized rotation can invalidate an otherwise good arc.
            // Try the next prediction from the same network output.
            scores[plan.id]=Float.NEGATIVE_INFINITY;
        }
        jumpTick=-1;
        retryStep=target;
        retryRanks=scores;
        return false;
    }

    // An uphill step can have just a fraction of a block where the
    // player can clear both the face of the step and the ceiling.
    // Ask both networks before sending a stride into that opening.
    private boolean stepSetup(Body b) {
        boolean diagonals=Baritone.settings().sprintJumpingDiagonals.value;
        if (!jump.setup(b,retryStep,frame,choices,retryRanks,diagonals,plan,this::copyAim)) return false;
        jumpTick=0;
        takeoffFloor=b.y;
        launchFrom=adviceIndex;
        if (continueJump(b)) {
            if (TRACE) System.out.printf(Locale.ROOT,
                    "CADENCE setup id=%d rank=%d strides=%d lead=%d ticks=%d%n",
                    plan.id,plan.rank,plan.setupSteps(),plan.approach(),plan.length);
            return true;
        }
        jumpTick=-1;
        return false;
    }

    private boolean continueJump(Body b) {
        if (jumpTick<0 || jumpTick>=plan.length) return false;
        Keys k=plan.requested[jumpTick];
        if (turn==null && wrap==null && plan.target.gap()!=null && jumpTick<=plan.approach()
                && (!ExperimentalMovement.allowParkour() || !Baritone.settings().sprintJumpingDiagonals.value
                || plan.target.gap().momentum() && !ExperimentalMovement.allowMomentumJumps())) return false;
        if (k.sprint() && !b.canSprint()) k=new Keys(k.forward(),k.left(),k.jump(),false,k.sneak(),k.yaw(),0);
        if (k.jump() && (!jumpsAllowed(behavior) || !eligible(behavior))) return false;
        if (apply(b,k,turn!=null ? "CORNER" : wrap!=null ? "NEO" : "FLIGHT")) {
            committed=turn!=null || wrap!=null || jumpTick>=plan.firstJump();
            jumpTick++;
            if (PROFILE && decisionNs<0) decisionNs=0;
            return true;
        }
        return false;
    }

    private boolean carryIntoRun(Body b) {
        // The public path cursor stays at takeoff during a jump. Use the
        // live guide here so the last airborne stride keeps its sprint.
        if (rolling || !b.canSprint() || b.water || b.climbing || !frame.finalEdge() && advice.last()-adviceIndex!=2
                || end>=path.movements().size() || !(path.movements().get(end) instanceof Movement stair)
                || !(stair instanceof MovementCadenceStair || stair instanceof MovementCurrentHop || stair instanceof MovementCliffJump || stair instanceof MovementCadenceWater
                && Math.abs(stair.getDest().x-stair.getSrc().x)+Math.abs(stair.getDest().z-stair.getSrc().z)>1)
                || !(path.movements().get(end-1) instanceof MovementTraverse last)) return false;
        int dx=last.getDest().x-last.getSrc().x, dz=last.getDest().z-last.getSrc().z;
        // A perpendicular entry can carry its speed too. The runway steers
        // out the lateral velocity before choosing the first jump.
        int forward=dx*(stair.getDest().x-stair.getSrc().x)+dz*(stair.getDest().z-stair.getSrc().z);
        if (forward<0 || forward==0 && !(stair instanceof MovementCadenceStair)
                || b.ground && b.y!=stair.getSrc().y
                || !b.ground && (forward==0 || b.vy>=0 || b.y<stair.getSrc().y || b.y>stair.getSrc().y+1)
                || Math.abs(b.vx*dz-b.vz*dx)>0.04
                || Math.abs((b.x-stair.getSrc().x-0.5)*dz-(b.z-stair.getSrc().z-0.5)*dx)>0.25) return false;
        if (!frame.finalEdge() && (end<2 || !(path.movements().get(end-2) instanceof MovementTraverse prev)
                || prev.getDest().x-prev.getSrc().x!=dx || prev.getDest().z-prev.getSrc().z!=dz)) return false;
        return apply(b,Action.SPRINT.keys(frame,b),"stair-runup");
    }

    private boolean nextChoice(Body b,boolean first) {
        Action action=Action.take(choices);
        if (action==null) return false;
        Keys keys=action.keys(frame,b);
        if (!action.usable(b,keys,needsStroke)) return false;
        // a pirouette on the way down doesn't move the feet, it just looks broken
        if (!b.ground && !b.water && !b.climbing && keys.forward()>0 && sent.forward()>0
                && Math.abs(Math.IEEEremainder(keys.yaw()-sent.yaw(),360))>90) return false;
        if (keys.jump() && corner.approach(b,route)) return false;
        // the purple block at a bend is something to run around, not hop beside or over
        if (keys.jump() && !stepNext(b) && corner.hopsBeside(b,keys,advice,adviceIndex,behavior.ctx.player().getYRot())) return false;
        if (first && !needsStroke) {
            Keys steady=guard.steadyRun(b,frame,route,lastFloor,action,behavior.ctx.player().getYRot());
            if (steady!=null && apply(b,steady,"steady-run")) return true;
        }
        // The sprint trigger can turn a second forward tap into a sprint.
        boolean doubleTap=!b.previousForward && b.sprintTriggerTime>1 && b.canSprint();
        if (keys.jump() && b.ground && (!jumpsAllowed(behavior) || (keys.sprint() || doubleTap)
                && !Baritone.settings().sprintJumpingDiagonals.value && diagonal(keys.yaw()))) return false;
        return apply(b,keys,action.name());
    }

    private static boolean diagonal(float yaw) {
        return Math.abs(Math.IEEEremainder(yaw,90))>10;
    }

    private boolean apply(Body b, Keys keys, String action) {
        return apply(b,keys,action,Double.POSITIVE_INFINITY,false);
    }

    private boolean apply(Body b, Keys keys, String action, double improveOn, boolean requireGoal) {
        var look = behavior.baritone.getLookBehavior();
        Rotation current = behavior.ctx.playerRotations();
        float yaw = keys.forward()==0 ? current.getYaw() : keys.yaw();
        Rotation desired = turnTarget(current,yaw);
        Rotation actual = look.getAimProcessor().peekRotation(desired);
        Keys effective = new Keys(keys.forward(),keys.left(),keys.jump(),keys.sprint(),keys.sneak(),actual.getYaw(),actual.getPitch());
        if (jumpTick>=0 && (action.equals("FLIGHT") || action.equals("CORNER") || action.equals("NEO"))) {
            float camera=behavior.ctx.player().getYRot();
            boolean clear=turn!=null ? corner.safe(b,turn,plan,jumpTick,effective,camera)
                    : wrap!=null ? neo.safe(b,wrap,plan,jumpTick,effective,camera)
                    : jump.safe(b,plan,jumpTick,effective,camera,takeoffFloor);
            if (!clear) {
                if (TRACE && wrap!=null) System.out.printf(Locale.ROOT,
                        "CADENCE wallChange at=%d error=%.6f predicted=%.4f yaw=%.4f%n",
                        jumpTick,plan.difference(jumpTick,b),this.plan.inputs[jumpTick].yaw(),effective.yaw());
                return false;
            }
            safe=false;
            settlingGoal=plan.target.terminal() && end==path.movements().size();
            exit=MotionGuard.Exit.RELEASE;
            return send(b,keys,effective,desired,action);
        }
        MotionGuard.Exit plan = guard.assess(b,effective,behavior.ctx.player().getYRot(),lastFloor,route);
        // A downhill sprint jump can drive the player into leaves that
        // fit above a walk. Ask for the next neural choice on level and
        // descending ground. A riser may still require a low head hit.
        if (guard.clippedJump() && !riseAhead(b)) return false;
        if (plan == MotionGuard.Exit.REJECT) {
            if (TRACE) System.out.println(String.format(Locale.ROOT,
                    "CADENCE veto t=%d action=%s index=%d xyz=%.3f,%.3f,%.3f speed=%.3f yaw=%.2f jump=%b",
                    ticks,action,from+route.index(),b.x,b.y,b.z,Math.hypot(b.vx,b.vz),actual.getYaw(),keys.jump()));
            return false;
        }
        boolean finalApproach = !stopping && end==path.movements().size() && frame.finalEdge();
        double error = guard.stopError(route);
        if (error>=improveOn) return false;
        if (requireGoal && !guard.stopsAtGoal(plan,route)
                && !guard.canAlignTwice(plan,b,effective,behavior.ctx.player().getYRot(),lastFloor,route)) return false;
        // The goal process can see the player's feet enter the block many
        // ticks before momentum is gone. Try a single brake before sending
        // any inputs, and only keep it when the predicted stop improves.
        if (finalApproach && b.ground && !keys.jump() && keys.forward()>=0
                && frame.distance()<1.3) {
            Keys brake = guard.goalBrake(b,route);
            if (brake!=null && apply(b,brake,"goal-brake",error,requireGoal)) return true;
        }
        exit = plan;
        safe = b.ground && !keys.jump() && plan == MotionGuard.Exit.RELEASE;
        settlingGoal = finalApproach && (!safe || error>0.32);
        if (settlingGoal) safe=false;
        return send(b,keys,effective,desired,action);
    }

    private boolean riseAhead(Body b) {
        return rises(4,b.y+0.05);
    }

    // the line can climb where A* walks around, and then the jump at its face isn't optional
    private boolean stepNext(Body b) {
        return rises(2,b.y+b.step);
    }

    private boolean rises(int nodes,double above) {
        for (int i=route.index()+1;i<=Math.min(route.last(),route.index()+nodes);i++) {
            if (route.y(i)>above) return true;
        }
        return false;
    }

    private boolean send(Body b, Keys keys, Keys effective, Rotation desired, String action) {
        sent=effective;
        InputOverrideHandler out = behavior.baritone.getInputOverrideHandler();
        out.setInputForceState(Input.MOVE_FORWARD,keys.forward()>0);
        out.setInputForceState(Input.MOVE_BACK,keys.forward()<0);
        out.setInputForceState(Input.MOVE_LEFT,keys.left()>0);
        out.setInputForceState(Input.MOVE_RIGHT,keys.left()<0);
        out.setInputForceState(Input.JUMP,keys.jump());
        out.setInputForceState(Input.SNEAK,keys.sneak());
        out.setInputForceState(Input.SPRINT,false);
        sprint = keys.sprint();
        if (!sprint) behavior.ctx.player().setSprinting(false);
        // Vanilla can turn a second forward press into a sprint even when
        // the sprint key is up. Respect the user's no-sprint setting.
        if (!b.sprintAllowed && b.sprintTriggerTime>0 && behavior.ctx.player() instanceof ILocalPlayer local) {
            local.baritone$clearSprintTriggerTime();
        }
        behavior.baritone.getLookBehavior().updateTarget(desired,false);
        predict(b,effective);
        // One write keeps asynchronous chunk saves out of the middle of an input row.
        if (TRACE) System.out.println(String.format(Locale.ROOT,
                "CADENCE tick=%d action=%s index=%d offset=%.3f yaw=%.2f jump=%b sprint=%b exit=%s playerTick=%d",
                ticks,action,from+adviceIndex,offset,effective.yaw(),keys.jump(),sprint,exit,
                behavior.ctx.player().tickCount));
        return true;
    }

    private void releaseMovement() {
        InputOverrideHandler keys = behavior.baritone.getInputOverrideHandler();
        for (Input input : new Input[]{Input.MOVE_FORWARD,Input.MOVE_BACK,Input.MOVE_LEFT,Input.MOVE_RIGHT,
                Input.JUMP,Input.SNEAK,Input.SPRINT}) keys.setInputForceState(input,false);
        sprint=false;
        behavior.ctx.player().setSprinting(false);
    }

    private static Body snapshot(LocalPlayer player) {
        Body b = new Body();
        Vec3 v=player.getDeltaMovement();
        b.x=player.getX(); b.y=player.getY(); b.z=player.getZ();
        b.vx=v.x; b.vy=v.y; b.vz=v.z;
        b.fallDistance=player.fallDistance;
        b.ground=player.onGround();
        if (b.ground && player.mainSupportingBlockPos.isPresent()) {
            var support=player.mainSupportingBlockPos.get();
            b.support(support.getX(),support.getY(),support.getZ());
        }
        b.horizontal=player.horizontalCollision;
        b.vertical=player.verticalCollision;
        b.minor=player.minorHorizontalCollision;
        b.sprint=player.isSprinting();
        b.crouch=player.isCrouching();
        b.swim=player.isSwimming();
        b.water=player.isInWater();
        b.lava=player.isInLava();
        b.climbing=player.onClimbable();
        b.height=player.getBbHeight();
        if (player instanceof ILivingEntity living) b.jumpDelay=living.getNoJumpDelay();
        b.previousForward=player.input.hasForwardImpulse();
        b.previousSneak=player.input.keyPresses.shift();
        if (player instanceof ILocalPlayer local) b.sprintTriggerTime=local.baritone$getSprintTriggerTime();
        b.sprintWindow=Minecraft.getInstance().options.sprintWindow().get();
        b.walkSpeed=player.getAttributeValue(Attributes.MOVEMENT_SPEED)/(b.sprint ? 1+(double)0.3f : 1);
        b.gravity=player.getAttributeValue(Attributes.GRAVITY);
        b.bounce=player.getAttributeValue(Attributes.BOUNCINESS);
        b.step=player.maxUpStep();
        b.jumpStrength=(float)player.getAttributeValue(Attributes.JUMP_STRENGTH);
        b.sneakSpeed=(float)player.getAttributeValue(Attributes.SNEAKING_SPEED);
        b.frictionModifier=(float)player.getAttributeValue(Attributes.FRICTION_MODIFIER);
        b.airDragModifier=(float)player.getAttributeValue(Attributes.AIR_DRAG_MODIFIER);
        b.efficiency=(float)player.getAttributeValue(Attributes.MOVEMENT_EFFICIENCY);
        b.waterEfficiency=(float)player.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY);
        var jump = player.getEffect(MobEffects.JUMP_BOOST);
        b.safeFallDistance=player.getAttributeValue(Attributes.SAFE_FALL_DISTANCE);
        if (jump != null) {
            b.jumpBoost=jump.getAmplifier()+1;
            if (!jump.isInfiniteDuration()) b.jumpBoostTicks=jump.getDuration();
        }
        b.food=player.getFoodData().getFoodLevel();
        b.soulSpeed=CalculationContext.soulSpeedLevel(player);
        b.blind=player.hasEffect(MobEffects.BLINDNESS);
        b.slowFall=player.hasEffect(MobEffects.SLOW_FALLING);
        b.dolphinsGrace=player.hasEffect(MobEffects.DOLPHINS_GRACE);
        b.weaving=player.hasEffect(MobEffects.WEAVING);
        b.leatherBoots=player.getItemBySlot(EquipmentSlot.FEET).is(Items.LEATHER_BOOTS);
        if (player.isUsingItem()) {
            UseEffects effects=player.getUseItem().getOrDefault(DataComponents.USE_EFFECTS,UseEffects.DEFAULT);
            b.useSpeed=effects.speedMultiplier();
            b.itemBlocksSprint=!effects.canSprint();
        }
        b.sprintAllowed=Baritone.settings().allowSprint.value;
        b.downhillAllowed=fallLimit(player)>=1;
        return b;
    }
}
