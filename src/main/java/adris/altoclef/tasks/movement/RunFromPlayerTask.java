package adris.altoclef.tasks.movement;

import adris.altoclef.AltoClef;
import adris.altoclef.BotBehaviour;
import adris.altoclef.tasksystem.Task;
import adris.altoclef.ui.HudText;
import adris.altoclef.util.baritone.SnapshotGoal;
import adris.altoclef.util.helpers.WorldHelper;
import baritone.Baritone;
import baritone.api.pathing.goals.Goal;
import baritone.behavior.PathingBehavior;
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
        _running = RunRules.run(_running, dist, keep, RunRules.closing(_closing));
        if (!_running) {
            // dropping the child lets go of its path (a handover, so mid jump it lands first)
            _flee = null;
            setDebugState("Keeping my distance");
            return null;
        }
        if (_flee == null || _flee._from != _threat || _flee._keep != keep) {
            _flee = new Flee(_threat, keep);
        }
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

    // the walk itself: away to the ring (RunRules.ring), flat distance so it never digs a hole to hide in. kept while the
    // threat and the setting stay the same, so its stuck checks build up
    private static final class Flee extends RunAwayFromEntitiesTask {
        private final Entity _from;
        private final double _keep;
        private long _staleAt;
        private boolean _staleFired;

        Flee(Entity from, double keep) {
            // the same low penalty TerminatorTask runs from players with: around things, not through them
            super(from, RunRules.ring(keep), true, 0.1);
            _from = from;
            _keep = keep;
        }

        @Override
        protected Task onTick(AltoClef mod) {
            Task sub = super.onTick(mod);
            if (sub == null && _cachedGoal != null && stale(mod)) {
                // a new goal object (not equal) is what makes the goal process soft cancel the old path, same as
                // GetToEntityTask's retarget. it gets its first look at the world before anyone asks it anything
                Goal fresh = newGoal(mod);
                if (fresh instanceof SnapshotGoal snapshot) snapshot.refresh();
                _cachedGoal = fresh;
                mod.getClientBaritone().getCustomGoalProcess().setGoalAndPath(fresh);
            }
            return sub;
        }

        private boolean stale(AltoClef mod) {
            PathingBehavior pathing = mod.getClientBaritone().getPathingBehavior();
            PathExecutor current = pathing.getCurrent();
            if (current == null || current.getPath().getGoal() != _cachedGoal) return false;
            // mid step a plain path drops the soft cancel, a cadence run parks it (see GetToEntityTask.retargetDue)
            if (!pathing.isSafeToCancel() && !current.usingCadence()) return false;
            long now = WorldHelper.getTicks();
            if (_staleFired && now >= _staleAt && now - _staleAt < RunRules.STALE_GAP_TICKS) return false;
            var end = current.getPath().getDest();
            double dx = end.x + 0.5 - _from.getX();
            double dz = end.z + 0.5 - _from.getZ();
            if (!RunRules.pathStale(Math.sqrt(dx * dx + dz * dz), _keep)) return false;
            _staleFired = true;
            _staleAt = now;
            return true;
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
