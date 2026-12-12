/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.path;

import baritone.Baritone;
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
    private static final int WINDOW = 32;

    private static final class Weights {
        private static final String OVERRIDE = System.getProperty("soprano.cadence.model");
        private static CadenceModelChoice selected;
        private static CompletableFuture<CadenceModel> current;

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

        private static InputStream open(Minecraft mc, CadenceModelChoice choice) throws IOException {
            if (OVERRIDE != null) return Files.newInputStream(Path.of(OVERRIDE));
            if (choice == CadenceModelChoice.BUNDLED) {
                return CadenceDriver.class.getResourceAsStream("/assets/soprano/cadence/Cadence-1.bin");
            }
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
            try (InputStream in = open(mc,choice)) {
                CadenceModel model = CadenceModel.read(in);
                // The first invocation can cost more than a client tick while
                // HotSpot compiles the inner loops and starts the helper.
                // Exercise both the matrix products and action selection here,
                // before publishing the model to the game thread.
                CadenceModel.Session warmup = model.new Session();
                Frame sample = new Frame();
                for (int i=0; i<4; i++) warmup.choose(sample);
                if (TRACE) System.out.println("CADENCE loaded parameters=" + model.parameters()
                        + " choice=" + (OVERRIDE == null ? choice : "override")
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

    final int from;
    final int end;
    private final PathingBehavior behavior;
    private final IPath path;
    private final CadenceTerrain terrain;
    private final MotionGuard guard;
    private final MotionSim forecast;
    private List<Vec3> projection = List.of();
    private int drawnAt = -1;
    private final CadenceModel model;
    private final CadenceModel.Session actor;
    private long decisionNs;
    private final Guide route;
    private final Frame frame = new Frame();
    private final boolean rolling;
    private double lastFloor, high;
    private int ticks, stalled, contacts, airborne, settled, reached;
    private boolean safe, sprint, stopping, settlingGoal;
    private MotionGuard.Exit exit = MotionGuard.Exit.RELEASE;
    private Keys sent = Keys.NONE;

    private CadenceDriver(PathingBehavior behavior, IPath path, int from, CadenceTerrain terrain, Guide route,
                          CadenceModel model) {
        this.behavior = behavior;
        this.path = path;
        this.from = from;
        this.end = from+route.last();
        this.rolling = route.last() == WINDOW && end < path.movements().size();
        this.terrain = terrain;
        this.route = route;
        this.lastFloor = route.y(0);
        this.guard = new MotionGuard(terrain,Baritone.settings().maxFallHeightNoWater.value>=2);
        this.forecast = new MotionSim(terrain);
        this.model = model;
        this.actor = model.new Session();
        if (TRACE) System.out.println("CADENCE start from=" + from + " end=" + end);
    }

    static CadenceDriver begin(PathingBehavior behavior, IPath path, int from, BlockStateInterface bsi) {
        LocalPlayer player = behavior.ctx.player();
        CadenceModel model = readyModel();
        if (model == null || !player.onGround() || !eligible(behavior) || busy(behavior)
                || player.isCrouching() || player.horizontalCollision || behavior.wantsMovementHandoff()
                || !path.positions().get(from).equals(behavior.ctx.playerFeet())) return null;
        CadenceTerrain terrain = new CadenceTerrain();
        terrain.refresh(bsi);
        Guide route = new Guide(WINDOW+1);
        BetterBlockPos start = path.positions().get(from);
        double base = terrain.feet(start);
        if (!Double.isFinite(base) || Math.abs(player.getY()-base) > 0.51) return null;
        route.start(start.x+0.5,base,start.z+0.5);
        for (int i=from; i<Math.min(from+WINDOW,path.movements().size()); i++) {
            Movement movement=(Movement)path.movements().get(i);
            if (!clear(movement,bsi,behavior)) break;
            BetterBlockPos dest = movement.getDest();
            double feet = terrain.feet(dest);
            if (!Double.isFinite(feet) || Math.abs(base-feet) > 1.0001) break;
            if (movement instanceof MovementParkour && (base != feet || i == from)) break;
            route.add(dest.x+0.5,feet,dest.z+0.5);
            base = feet;
        }
        if (route.last() < 2) return null;
        return new CadenceDriver(behavior,path,from,terrain,route,model);
    }

    private static boolean clear(Movement m, BlockStateInterface bsi, PathingBehavior behavior) {
        if (m instanceof MovementTraverse t) {
            if (t.onLavaShore()) return false;
        } else if (m instanceof MovementDiagonal d) {
            if (d.onLavaShore(bsi)) return false;
        } else if (m instanceof MovementParkour) {
            int dx = Math.abs(m.getSrc().x-m.getDest().x), dz = Math.abs(m.getSrc().z-m.getDest().z);
            if (!ExperimentalMovement.allowParkour() || !jumpsAllowed(behavior) || !Baritone.settings().allowSprint.value
                    || behavior.ctx.player().getFoodData().getFoodLevel() <= 6 || dx*dz != 0 || dx+dz > 4
                    || m.getSrc().y != m.getDest().y) return false;
        } else if (!(m instanceof MovementAscend || m instanceof MovementDescend)) {
            return false;
        }
        if (m.isTargetingBlock() || !bsi.worldContainsLoadedChunk(m.getDest().x,m.getDest().z)) return false;
        m.resetBlockCache();
        return m.toBreak(bsi).isEmpty() && m.toPlace(bsi).isEmpty() && m.toWalkInto(bsi).isEmpty();
    }

    private static boolean eligible(PathingBehavior behavior) {
        LocalPlayer p = behavior.ctx.player();
        return Baritone.settings().cadenceMovement.value && !Baritone.settings().pathThroughCachedOnly.value
                && !ExperimentalMovement.inNether(behavior.ctx.world()) && !p.isPassenger() && !p.isFallFlying()
                && !p.getAbilities().flying && !p.noPhysics && !p.isSleeping() && !p.isSwimming() && !p.isInWater()
                && !p.isInLava() && !p.onClimbable() && !p.hasEffect(MobEffects.LEVITATION)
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
        int fromPoint = route.index();
        int toPoint = Math.min(route.last(),fromPoint+Frame.LOOK);
        for (int i=fromPoint; i<toPoint; i++) {
            Movement m = (Movement)path.movements().get(from+i);
            if (!clear(m,behavior.baritone.bsi,behavior) || terrain.feet(m.getDest()) != route.y(i+1)) return false;
        }
        return true;
    }

    boolean safeToCancel() { return safe; }
    boolean sprinting() { return sprint; }
    int position() { return from + reached; }
    boolean settlingGoal() { return settlingGoal; }

    List<Vec3> preview() {
        int age=behavior.ctx.player().tickCount-drawnAt;
        return age>=0 && age<=1 ? projection : List.of();
    }

    // Project from measured velocity with the actual movement yaw. Only
    // the first input is committed. The new prediction replaces this one
    // next tick, including through jumps, vetoes and coast corrections.
    private void predict(Body actual, Keys effective) {
        if (!Baritone.settings().renderPath.value || !Baritone.settings().cadencePreview.value) return;
        Body b=actual.copy();
        forecast.reset(b);
        List<Vec3> line=new ArrayList<>(25);
        line.add(new Vec3(b.x,b.y,b.z));
        Keys carry=new Keys(effective.forward(),effective.left(),false,effective.sprint(),effective.sneak(),effective.yaw(),0);
        float camera=behavior.ctx.player().getYRot();
        for (int i=0; i<24; i++) {
            Keys k=i==0 ? effective : effective.forward()<0 ? Keys.NONE : carry;
            if (!k.sprint()) b.sprint=false;
            forecast.step(k,camera);
            if (b.y<lastFloor-2.01 || b.lava || b.water || b.climbing
                    || !MotionGuard.dry(terrain.at((int)Math.floor(b.x),(int)Math.floor(b.y),(int)Math.floor(b.z)))) break;
            Vec3 p=new Vec3(b.x,b.y,b.z);
            if (p.distanceToSqr(line.get(line.size()-1))<1e-8 && b.ground) break;
            line.add(p);
            if (b.horizontal && !b.minor || b.ground && Math.hypot(b.x-route.x(route.last()),b.z-route.z(route.last()))<0.28) break;
        }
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
        long totalNs = System.nanoTime()-started;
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
        if (b.ground) {
            lastFloor = b.y;
            airborne = 0;
        } else if (++airborne > 48 || b.water || b.lava || b.climbing || player.isPassenger()) {
            return done(Result.RESUME,"lost-footing");
        }
        ticks++;
        if (busy(behavior)) {
            // Do not clear the click or overwrite a block target.
            stopping = true;
            releaseMovement();
            safe = b.ground;
            return done(Result.YIELD,"interaction");
        }
        route.update(b,terrain,frame,!rolling);
        if (route.progress()>high+0.06) {
            high=route.progress();
            stalled=0;
        } else stalled++;
        contacts = b.horizontal && !b.minor ? contacts+1 : 0;
        // Expose real grounded progress for lookahead and the path renderer.
        // A projected cursor alone can be several nodes ahead of a landing.
        boolean onRoute = b.ground && behavior.ctx.playerFeet().equals(path.positions().get(from+route.index()));
        if (onRoute) reached = route.index();
        if (rolling && onRoute && reached>=WINDOW/2 && !behavior.wantsMovementHandoff()) {
            return done(Result.REBASE,"next-window");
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
                || ticks > 90+route.length()*24 || route.deviation()>3.01 || !stillClear()) {
            stopping=true;
        }
        if (stopping && b.ground) {
            if (exit==MotionGuard.Exit.BRAKE && apply(b,Action.BRAKE.keys(frame,b),"handoff-brake")) {
                return Result.ACTIVE;
            }
            if (behavior.wantsMovementHandoff()) {
                releaseMovement();
                safe = true;
                return done(Result.YIELD,"pause");
            }
            return done(Result.RESUME,"interrupted");
        }

        Action selected = Action.COAST;
        if (!stopping && settled==0) {
            long start = PROFILE ? System.nanoTime() : 0;
            selected = actor.choose(frame);
            if (PROFILE) decisionNs = System.nanoTime()-start;
        }
        Keys proposed = selected.keys(frame,b);
        if (selected == Action.CLIMB || selected == Action.SURFACE || selected == Action.DIVE) {
            stopping=true;
        }
        boolean doubleTap = !b.previousForward && b.sprintTriggerTime>1 && b.canSprint();
        if (proposed.jump() && b.ground && (!jumpsAllowed(behavior) || (proposed.sprint() || doubleTap)
                && !Baritone.settings().sprintJumpingDiagonals.value && diagonal(proposed.yaw()))) {
            proposed = new Keys(proposed.forward(),0,false,proposed.sprint(),false,proposed.yaw(),0);
        }
        if (!stopping && apply(b,proposed,selected.name())) return Result.ACTIVE;
        if (b.ground) {
            // Refusing a jump is local. Try a guarded run, then give Soprano
            // the original edge. A veto is not a movement failure.
            if (exit==MotionGuard.Exit.BRAKE && apply(b,Action.BRAKE.keys(frame,b),"edge-brake")) {
                stopping=true;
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
            if (!stopping && proposed.jump() && apply(b,Action.WALK.keys(frame,b),"veto-walk")) return Result.ACTIVE;
            return done(Result.RESUME,"veto");
        }
        // A pause or a fresh unsafe choice in the air cannot cancel the
        // landing we committed to. Recheck the previously simulated exit.
        Keys continuation = switch (exit) {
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
        Rotation desired = new Rotation(current.getYaw()+Rotation.normalizeYaw(yaw-current.getYaw()),current.getPitch());
        Rotation actual = look.getAimProcessor().peekRotation(desired);
        Keys effective = new Keys(keys.forward(),keys.left(),keys.jump(),keys.sprint(),keys.sneak(),actual.getYaw(),actual.getPitch());
        MotionGuard.Exit plan = guard.assess(b,effective,behavior.ctx.player().getYRot(),lastFloor,route);
        if (plan == MotionGuard.Exit.REJECT) {
            if (TRACE) System.out.printf(Locale.ROOT,
                    "CADENCE veto t=%d action=%s index=%d xyz=%.3f,%.3f,%.3f speed=%.3f yaw=%.2f jump=%b%n",
                    ticks,action,from+route.index(),b.x,b.y,b.z,Math.hypot(b.vx,b.vz),actual.getYaw(),keys.jump());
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
        sent = effective;
        safe = b.ground && !keys.jump() && plan == MotionGuard.Exit.RELEASE;
        settlingGoal = finalApproach && (!safe || error>0.32);
        if (settlingGoal) safe=false;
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
        look.updateTarget(desired,false);
        predict(b,effective);
        if (TRACE) System.out.printf(Locale.ROOT,
                "CADENCE tick=%d action=%s index=%d offset=%.3f yaw=%.2f jump=%b sprint=%b exit=%s playerTick=%d%n",
                ticks,action,from+route.index(),route.deviation(),actual.getYaw(),keys.jump(),sprint,exit,
                behavior.ctx.player().tickCount);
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
        if (jump != null) b.jumpBoost=jump.getAmplifier()+1;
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
        return b;
    }
}
