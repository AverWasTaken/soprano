package adris.altoclef.tasks.movement;

import adris.altoclef.AltoClef;
import adris.altoclef.BotBehaviour;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.HudText;
import adris.altoclef.util.helpers.WorldHelper;
import baritone.Baritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalXZ;
import baritone.behavior.PathingBehavior;
import baritone.pathing.path.MovingPlayerGoal;
import baritone.pathing.path.PathExecutor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

// #hunt backwards: keep runDistance between us and the closest other player, forever. stand still while they keep away, run
// when they come. never swings at them, see onStart. the numbers are in RunRules
public class RunFromPlayerTask extends Task {

    private Player _threat;
    private Vec3 _threatLast;
    // smoothed, blocks a tick toward us. see RunRules.closing
    private double _closing;
    private boolean _running;
    private Flee _flee;
    private BotBehaviour.State _level;

    @Override
    protected void onStart(AltoClef mod) {
        _threat = null;
        _threatLast = null;
        _closing = 0;
        _running = false;
        _flee = null;
        // the aura only swings at players when someone asked for it (TerminatorTask), but a run that ends in a punch is not a
        // run. our own level, so whatever pushed the setting before us gets it back on stop
        _level = mod.getBehaviour().push();
        mod.getBehaviour().setForceFieldPlayers(false);
        mod.getBehaviour().addForceFieldExclusion(entity -> entity instanceof Player);
    }

    @Override
    protected Task onTick(AltoClef mod) {
        pickThreat(mod);
        if (_threat == null) {
            _running = false;
            _flee = null;
            setDebugState("Nobody around");
            return null;
        }
        double dist = _threat.distanceTo(mod.getPlayer());
        // live, so a #runDistance change lands on the run already going
        double keep = RunRules.keep(Baritone.settings().runDistance.value);
        boolean closing = RunRules.closing(_closing);
        _running = RunRules.run(_running, dist, keep, closing);
        if (!_running) {
            // dropping the child lets go of its path (a handover, so mid jump it lands first)
            _flee = null;
            setDebugState("Keeping my distance");
            return null;
        }
        if (_flee == null || _flee._from != _threat || _flee._keep != keep) {
            _flee = new Flee(_threat, keep);
        }
        _flee.closing = closing;
        _flee.pace = RunRules.pace(dist, keep, _closing, WorldHelper.getTicks() - _flee.started);
        setDebugState("Running away");
        return _flee;
    }

    private void pickThreat(AltoClef mod) {
        if (_threat != null && !valid(mod, _threat)) {
            _threat = null;
        }
        Player closest = null;
        double closestDist = Double.POSITIVE_INFINITY;
        for (Player player : mod.getWorld().players()) {
            if (!valid(mod, player)) continue;
            double dist = player.distanceTo(mod.getPlayer());
            if (dist < closestDist) {
                closest = player;
                closestDist = dist;
            }
        }
        if (closest != null && (_threat == null || RunRules.switchTo(_threat.distanceTo(mod.getPlayer()), closestDist,
                RunRules.keep(Baritone.settings().runDistance.value)))) {
            if (closest != _threat) {
                _threatLast = null;
                _closing = 0;
            }
            _threat = closest;
        }
        if (_threat == null) {
            _threatLast = null;
            _closing = 0;
            return;
        }
        // how fast they come at us, from their own movement only: us running off is not them stopping
        Vec3 at = _threat.position();
        if (_threatLast != null) {
            Vec3 toUs = mod.getPlayer().position().subtract(at);
            double len = Math.sqrt(toUs.x * toUs.x + toUs.z * toUs.z);
            double sample = len < 1e-4 ? 0 : ((at.x - _threatLast.x) * toUs.x + (at.z - _threatLast.z) * toUs.z) / len;
            _closing = RunRules.smooth(_closing, sample);
        }
        _threatLast = at;
    }

    // creative players count: they can't be hurt, but they can still walk up to us, and #run doesn't hurt anyone
    private static boolean valid(AltoClef mod, Player player) {
        return player != mod.getPlayer() && player.isAlive() && !player.isSpectator();
    }

    @Override
    protected void onStop(AltoClef mod, Task interruptTask) {
        // only our own level, somebody may have pushed on top since (same as SchematicBuildTask)
        if (_level != null) {
            if (mod.getBehaviour().isTop(_level)) {
                mod.getBehaviour().pop();
            } else {
                mod.getBehaviour().remove(_level);
            }
            _level = null;
        }
    }

    @Override
    protected boolean isEqual(Task other) {
        return other instanceof RunFromPlayerTask;
    }

    @Override
    protected String toDebugString() {
        return toHudString();
    }

    @Override
    protected String toHudString() {
        return _threat == null ? "Keeping away from players" : "Keeping away from " + HudText.entity(_threat);
    }

    // Block centres keep east/west and north/south escapes symmetric. Cost
    // remaining in blocks gives A* a useful direction even for a long run.
    record Escape(double x, double z, double radius) implements Goal {
        private double distance(int bx, int bz) {
            return Math.hypot(bx + .5 - x, bz + .5 - z);
        }

        @Override
        public boolean isInGoal(int bx, int by, int bz) {
            return distance(bx, bz) >= radius;
        }

        @Override
        public double heuristic(int bx, int by, int bz) {
            return GoalXZ.calculate(Math.max(0, radius - distance(bx, bz)), 0);
        }
    }

    private static final class Flee extends CustomBaritoneGoalTask {
        private final Entity _from;
        private final double _keep;
        private final long started = WorldHelper.getTicks();
        private boolean closing, pace;
        private Escape anchor;
        private long lastTurn = Long.MIN_VALUE / 2;

        Flee(Entity from, double keep) {
            super(false); // a random wander can take us straight back into the pursuer
            _from = from;
            _keep = keep;
        }

        @Override
        protected Goal newGoal(AltoClef mod) {
            anchor = snapshot();
            return new MovingPlayerGoal(anchor);
        }

        private Escape snapshot() {
            return new Escape(_from.getX(), _from.getZ(), RunRules.routeDistance(_keep, closing));
        }

        @Override
        protected Task onTick(AltoClef mod) {
            PathingBehavior pathing = mod.getClientBaritone().getPathingBehavior();
            if (_cachedGoal instanceof MovingPlayerGoal goal) {
                double drift = Math.hypot(anchor.x - _from.getX(), anchor.z - _from.getZ());
                if (cutOff(mod, pathing)) {
                    lastTurn = WorldHelper.getTicks();
                    _cachedGoal = newGoal(mod);
                    mod.getClientBaritone().getCustomGoalProcess().setGoalAndPath(_cachedGoal);
                } else if (RunRules.extend(drift, closing) || anchor.radius != RunRules.routeDistance(_keep, closing)
                        || goal.isInGoal(mod.getPlayer().blockPosition())) {
                    Escape next = snapshot();
                    if (goal.extend(pathing, next)) anchor = next;
                }
            }
            Task task = super.onTick(mod);
            if (_cachedGoal instanceof MovingPlayerGoal goal) goal.preferGroundSprint(pace);
            return task;
        }

        private boolean cutOff(AltoClef mod, PathingBehavior pathing) {
            PathExecutor current = pathing.getCurrent();
            if (current == null || current.getPath().getGoal() != _cachedGoal) return false;
            if ((!pathing.isSafeToCancel() && !current.usingCadence()) || pathing.wantsMovementHandoff()
                    || WorldHelper.getTicks() - lastTurn < RunRules.STALE_GAP_TICKS) return false;
            double distance = mod.getPlayer().position().subtract(_from.position()).horizontalDistance();
            var end = current.getPath().getDest();
            if (RunRules.pathStale(distance, Math.hypot(end.x + .5 - _from.getX(), end.z + .5 - _from.getZ()))) return true;
            // They can cut across a long route without ever reaching its end.
            if (Math.hypot(anchor.x - _from.getX(), anchor.z - _from.getZ()) < 2) return false;
            var nodes = current.getPath().positions();
            for (int i = current.getPosition() + 1; i < Math.min(nodes.size(), current.getPosition() + 7); i++) {
                var p = nodes.get(i);
                if (Math.abs(p.y - _from.getY()) < 2 && Math.hypot(p.x + .5 - _from.getX(), p.z + .5 - _from.getZ())
                        < Math.min(3.5, distance - 1)) return true;
            }
            return false;
        }

        @Override
        protected boolean isEqual(Task other) {
            return other instanceof Flee flee && flee._from == _from && flee._keep == _keep;
        }

        @Override
        protected String toHudString() {
            return "Running from " + HudText.entity(_from);
        }

        @Override
        protected String toDebugString() {
            return "Running from player";
        }
    }
}
