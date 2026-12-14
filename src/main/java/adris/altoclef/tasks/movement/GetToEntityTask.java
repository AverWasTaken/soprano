package adris.altoclef.tasks.movement;

import adris.altoclef.AltoClef;
import adris.altoclef.Debug;
import adris.altoclef.util.helpers.AnnoyingBlocks;
import adris.altoclef.tasksystem.ITaskRequiresGrounded;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.trackers.BanPolicy;
import adris.altoclef.trackers.EntityTracker;
import adris.altoclef.util.baritone.GoalFollowEntity;
import adris.altoclef.util.helpers.PortalExit;
import adris.altoclef.util.helpers.WorldHelper;
import adris.altoclef.util.progresscheck.MovementProgressChecker;
import adris.altoclef.ui.HudText;
import baritone.api.pathing.goals.GoalNear;
import baritone.behavior.PathingBehavior;
import baritone.pathing.path.MovingPlayerGoal;
import baritone.pathing.path.PathExecutor;
import net.minecraft.world.entity.player.Player;
import baritone.api.utils.input.Input;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.phys.Vec3;

public class GetToEntityTask extends Task implements ITaskRequiresGrounded {
    private final MovementProgressChecker stuckCheck = new MovementProgressChecker();
    private final MovementProgressChecker _progress = new MovementProgressChecker();
    private final TimeoutWanderTask _wanderTask = new TimeoutWanderTask(5);
    private final CalcFailureWatch _calcWatch = new CalcFailureWatch();
    private final ChaseStallWatch _chase = new ChaseStallWatch();
    private final ChaseRetarget _retarget = new ChaseRetarget();
    // see trackMoving
    private boolean _tracksMoving;
    private MovingPlayerGoal _pursuit;
    private Vec3 _anchor, _previousRunner;
    private final Entity _entity;
    private final double _closeEnoughDistance;
    private Task _unstuckTask = null;
    private int _misses = 0;
    // who hears about a dead search instead of the global ban. null = the stock ban
    private final Runnable _onNoPath;

    public GetToEntityTask(Entity entity, double closeEnoughDistance) {
        this(entity, closeEnoughDistance, null);
    }

    // for a caller that has its own idea of what "no way to it" means (the death recovery keeps its own book, a global ban hides
    // the pile's drops from everything else for two minutes)
    public GetToEntityTask(Entity entity, double closeEnoughDistance, Runnable onNoPath) {
        _entity = entity;
        _closeEnoughDistance = closeEnoughDistance;
        _onNoPath = onNoPath;
    }

    public GetToEntityTask(Entity entity) {
        this(entity, 1);
    }

    // Extend the current route when a #hunt player keeps running ahead.
    // A sharp turn can still start a new path from the hunter's feet.
    public GetToEntityTask trackMoving() {
        _tracksMoving = true;
        return this;
    }

    private static BlockPos[] generateSides(BlockPos pos) {
        return new BlockPos[]{
                pos.offset(1, 0, 0),
                pos.offset(-1, 0, 0),
                pos.offset(0, 0, 1),
                pos.offset(0, 0, -1),
                pos.offset(1, 0, -1),
                pos.offset(1, 0, 1),
                pos.offset(-1, 0, -1),
                pos.offset(-1, 0, 1)
        };
    }

    private boolean isAnnoying(AltoClef mod, BlockPos pos) {
        return AnnoyingBlocks.isAnnoying(mod.getWorld().getBlockState(pos).getBlock());
    }

    // This happens all the time in mineshafts and swamps/jungles
    private BlockPos stuckInBlock(AltoClef mod) {
        BlockPos p = mod.getPlayer().blockPosition();
        if (isAnnoying(mod, p)) return p;
        if (isAnnoying(mod, p.above())) return p.above();
        BlockPos[] toCheck = generateSides(p);
        for (BlockPos check : toCheck) {
            if (isAnnoying(mod, check)) {
                return check;
            }
        }
        BlockPos[] toCheckHigh = generateSides(p.above());
        for (BlockPos check : toCheckHigh) {
            if (isAnnoying(mod, check)) {
                return check;
            }
        }
        return null;
    }

    private Task getFenceUnstuckTask() {
        return new SafeRandomShimmyTask();
    }

    @Override
    protected void onStart(AltoClef mod) {
        // same handover as CustomBaritoneGoalTask, GoalFollowEntity has an equals for it
        mod.getClientBaritone().getPathingBehavior().handoverCancel();
        _progress.reset();
        stuckCheck.reset();
        _wanderTask.resetWander();
        _calcWatch.disarm();
        _retarget.reset();
        _pursuit = null;
        _anchor = null;
        _misses = 0;
    }

    @Override
    protected Task onTick(AltoClef mod) {
        if (mod.getClientBaritone().getPathingBehavior().isPathing()) {
            _progress.reset();
        }
        if (WorldHelper.isInNetherPortal(mod)) {
            if (!mod.getClientBaritone().getPathingBehavior().isPathing()) {
                setDebugState("Getting out from nether portal");
                PortalExit.step(mod);
                return null;
            } else {
                mod.getInputControls().release(Input.SNEAK);
                mod.getInputControls().release(Input.MOVE_BACK);
                mod.getInputControls().release(Input.MOVE_FORWARD);
            }
        } else {
            if (mod.getClientBaritone().getPathingBehavior().isPathing()) {
                mod.getInputControls().release(Input.SNEAK);
                mod.getInputControls().release(Input.MOVE_BACK);
                mod.getInputControls().release(Input.MOVE_FORWARD);
            }
        }
        // the checks below all stand down while baritone is pathing (and the shimmy and the wander own the bot), and a swimmer
        // in a flooded pocket replans forever. not going anywhere for 45 s is the same verdict as no path
        if (mod.getPlayer().closerThan(_entity, _closeEnoughDistance)) {
            _chase.reset();
        } else if (!(_entity instanceof Player) && _chase.stalled(WorldHelper.getTicks(), mod.getPlayer().getX(), mod.getPlayer().getY(), mod.getPlayer().getZ())) {
            Debug.logMessage("Not getting anywhere chasing the " + HudText.entityType(_entity.getType()) + ", dropping it.");
            _chase.reset();
            if (_onNoPath != null) {
                _onNoPath.run();
            } else {
                BanPolicy.chaseStalled(mod.getBans(), _entity.getId(), EntityTracker.describe(_entity));
            }
            // the ban stops us at the reachable check below, a callback has to be taken at its word
            mod.getClientBaritone().getCustomGoalProcess().onLostControl();
            setDebugState("No way to get to the target");
            return null;
        }
        if (_unstuckTask != null && _unstuckTask.isActive() && !_unstuckTask.isFinished(mod) && stuckInBlock(mod) != null) {
            setDebugState("Getting unstuck from block.");
            stuckCheck.reset();
            // Stop other tasks, we are JUST shimmying
            mod.getClientBaritone().getCustomGoalProcess().onLostControl();
            mod.getClientBaritone().getExploreProcess().onLostControl();
            _calcWatch.disarm();
            return _unstuckTask;
        }
        if (!_progress.check(mod) || !stuckCheck.check(mod)) {
            BlockPos blockStuck = stuckInBlock(mod);
            if (blockStuck != null) {
                _unstuckTask = getFenceUnstuckTask();
                return _unstuckTask;
            }
            stuckCheck.reset();
        }
        if (_wanderTask.isActive() && !_wanderTask.isFinished(mod)) {
            _progress.reset();
            setDebugState("Failed to get to target, wandering for a bit.");
            return _wanderTask;
        }

        // a search that comes back empty ends the goal process, and the line below used to just start the same search
        // again. every one of those is seconds of standing still, so the second miss bans the mob and the hunter picks
        // another. players are never banned, a follower has to stay on someone who walks back across the river
        if (_calcWatch.failed(mod.getClientBaritone().getPathingBehavior().calcFailures()) && !(_entity instanceof Player)) {
            if (++_misses >= 2) {
                Debug.logMessage("No path to the " + HudText.entityType(_entity.getType()) + ", not chasing it.");
                if (_onNoPath != null) {
                    _onNoPath.run();
                    // the ban would have stopped us at the reachable check below, a callback has to do it itself
                    setDebugState("No way to get to the target");
                    return null;
                } else {
                    BanPolicy.noPath(mod.getBans(), _entity.getId(), EntityTracker.describe(_entity));
                }
            }
        }
        if (!mod.getEntityTracker().isEntityReachable(_entity)) {
            setDebugState("No way to get to the target");
            return null;
        }

        if (!mod.getClientBaritone().getCustomGoalProcess().isActive()) {
            _calcWatch.arm(mod.getClientBaritone().getPathingBehavior().calcFailures());
            if (_tracksMoving) beginChase(mod);
            else mod.getClientBaritone().getCustomGoalProcess().setGoalAndPath(new GoalFollowEntity(_entity, _closeEnoughDistance));
        } else if (_tracksMoving) {
            updateChase(mod);
        }

        if (mod.getPlayer().closerThan(_entity, _closeEnoughDistance)) {
            _progress.reset();
        }

        if (!_progress.check(mod)) {
            return _wanderTask;
        }

        setDebugState("Going to entity");
        return null;
    }

    private void beginChase(AltoClef mod) {
        _previousRunner = _anchor = _entity.position();
        _pursuit = new MovingPlayerGoal(new GoalNear(BlockPos.containing(_anchor), 1));
        mod.getClientBaritone().getCustomGoalProcess().setGoalAndPath(_pursuit);
    }

    private void updateChase(AltoClef mod) {
        PathingBehavior pathing = mod.getClientBaritone().getPathingBehavior();
        PathExecutor current = pathing.getCurrent();
        if (_pursuit == null) return;
        Vec3 us = mod.getPlayer().position();
        Vec3 now = _entity.position();
        Vec3 step = now.subtract(_previousRunner);
        _previousRunner = now;
        _pursuit.catchUp(false);
        if (current == null || current.getPath().getGoal() != _pursuit || pathing.wantsMovementHandoff()) return;
        // Follow the horizontal part of a sprint jump. When the runner
        // drops below the launch floor, the same height ahead is midair.
        // Keep the current route until we see the new landing.
        if (!_entity.onGround() && !_entity.isInWater() && !_entity.isPassenger()
                && !(_entity instanceof Player player && player.onClimbable())) {
            if (now.y < _anchor.y - .05) return;
            now = new Vec3(now.x, _anchor.y, now.z);
        }
        Vec3 end = Vec3.atBottomCenterOf(current.getPath().getDest());
        double drift = _anchor.distanceTo(now);
        if (!ChaseRetarget.continues(end.x - us.x, end.z - us.z, now.x - us.x, now.z - us.z)) {
            if ((pathing.isSafeToCancel() || current.usingCadence())
                    && _retarget.due(WorldHelper.getTicks(), drift, end.distanceTo(now), us.distanceTo(now))) {
                beginChase(mod);
            }
            return;
        }
        // Let plan-ahead search from the end of a useful route. Update sooner
        // near the end so we don't coast to the runner's old block.
        // For a jumping runner now.y is the launch floor. Waiting for the
        // runner's ground tick would miss our own chance to jump.
        _pursuit.catchUp(!_entity.isPassenger() && !_entity.isInWater()
                && us.y >= now.y - .1 && us.y <= now.y + (mod.getPlayer().onGround() ? .1 : 1.3)
                && _entity.getY() - now.y <= 1.3
                && ChaseRetarget.pullingAway(now.x - us.x, now.z - us.z, step.x, step.z, !mod.getPlayer().onGround()));
        if (ChaseRetarget.extend(drift, us.distanceTo(end)) || Math.abs(now.y - _anchor.y) >= 1) {
            if (_pursuit.extend(pathing, new GoalNear(BlockPos.containing(now), 1))) _anchor = now;
        }
    }

    @Override
    protected void onStop(AltoClef mod, Task interruptTask) {
        _calcWatch.disarm();
        if (isInterrupting()) {
            mod.getClientBaritone().getPathingBehavior().forceCancel();
        } else {
            mod.getClientBaritone().getPathingBehavior().handoverCancel();
        }
    }

    @Override
    protected boolean isEqual(Task other) {
        if (other instanceof GetToEntityTask task) {
            return task._entity.equals(_entity) && Math.abs(task._closeEnoughDistance - _closeEnoughDistance) < 0.1;
        }
        return false;
    }

    @Override
    protected String toDebugString() {
        return "Approach entity " + _entity.getType().getDescriptionId();
    }

    @Override
    protected String toHudString() {
        // "Walking to Jacob" but "Walking to the Zombie" and "Walking to the Oak Log"
        String name = HudText.entity(_entity);
        return "Walking to " + (_entity instanceof Player ? name : "the " + name);
    }
}
