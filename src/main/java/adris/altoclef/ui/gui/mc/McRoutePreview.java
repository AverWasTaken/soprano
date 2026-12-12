package adris.altoclef.ui.gui.mc;

import adris.altoclef.ui.gui.facade.WorldAccess.Position;
import adris.altoclef.ui.gui.facade.WorldAccess.Preview;
import adris.altoclef.ui.gui.facade.WorldAccess.Route;
import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.model.Coords;
import baritone.Baritone;
import baritone.api.IBaritone;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalXZ;
import baritone.api.pathing.goals.GoalYLevel;
import baritone.api.pathing.movement.IMovement;
import baritone.api.utils.BetterBlockPos;
import baritone.behavior.trip.WhatIfSearch;
import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// The client builds the snapshot and checks that it still applies. Only the private search runs off-thread.
final class McRoutePreview implements Preview {

    private static final long BUDGET_MS = 500;
    private static final ExecutorService SEARCH = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Soprano route preview");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final Route STALE = Route.note("Trip or position changed. Preview again.");

    private final Baritone bot;
    private final Level world;
    private final LocalPlayer player;
    private final BetterBlockPos feet;
    private final Goal previousGoal;
    private final Goal previousCustomGoal;
    private final CompletableFuture<Route> result;
    private volatile AStarPathFinder running;
    private volatile boolean cancelled;

    static Preview start(IBaritone baritone, Integer x, Integer y, Integer z) {
        if (!(baritone instanceof Baritone bot) || bot.getPlayerContext().world() == null || bot.getPlayerContext().player() == null) {
            return () -> Route.note("Join a world first.");
        }
        if (busy(bot)) {
            return () -> Route.note("Finish the current trip before previewing.");
        }
        // The diagnostic slow search overrides both timeouts.
        if (Baritone.settings().slowPath.value) {
            return () -> Route.note("Preview is unavailable in slow path mode.");
        }
        Goal target = x == null ? new GoalYLevel(y) : y == null ? new GoalXZ(x, z) : new GoalBlock(x, y, z);
        if (target.isInGoal(bot.getPlayerContext().playerFeet())) {
            return () -> Route.note("You’re already there.");
        }
        return new McRoutePreview(bot, target);
    }

    private static boolean busy(Baritone bot) {
        var pathing = bot.getPathingBehavior();
        return pathing.getCurrent() != null || pathing.getNext() != null || pathing.getInProgress().isPresent()
                || bot.getCustomGoalProcess().isPathingToGoal() || bot.getElytraProcess().isActive();
    }

    private McRoutePreview(Baritone bot, Goal target) {
        this.bot = bot;
        world = bot.getPlayerContext().world();
        player = bot.getPlayerContext().player();
        feet = bot.getPlayerContext().playerFeet();
        previousGoal = bot.getPathingBehavior().getGoal();
        previousCustomGoal = bot.getCustomGoalProcess().getGoal();
        BetterBlockPos start = bot.getPathingBehavior().pathStart();
        CalculationContext context = new CalculationContext(bot, true);
        result = CompletableFuture.supplyAsync(() -> search(context, start, target), SEARCH);
    }

    private Route search(CalculationContext context, BetterBlockPos start, Goal target) {
        AStarPathFinder finder = WhatIfSearch.finder(context, start, target);
        running = finder;
        try {
            if (cancelled) {
                return STALE;
            }
            IPath path = finder.calculate(BUDGET_MS, BUDGET_MS).getPath().orElse(null);
            if (path == null || path.positions().size() < 2) {
                return Route.note("No route found in this quick preview.");
            }
            // Keep only plain map points, never the finder, movements or their world caches.
            List<Position> points = new ArrayList<>();
            double length = 0;
            BetterBlockPos last = path.getSrc();
            for (BetterBlockPos p : path.positions()) {
                length += Math.sqrt(p.distanceSq(last));
                points.add(new Position(p.x, p.y, p.z));
                last = p;
            }
            Set<BlockPos> places = new HashSet<>();
            for (IMovement m : path.movements()) {
                if (m instanceof Movement movement) {
                    places.addAll(movement.toPlace(context.bsi));
                }
            }
            // A search can stop at the edge of loaded chunks or simplify an unloaded XYZ to XZ.
            String label = target.isInGoal(path.getDest()) ? "Route preview" : "Partial preview";
            String placing = places.isEmpty() ? "" : " · " + places.size() + (places.size() == 1 ? " placement" : " placements");
            return new Route(label + " · " + Coords.blocks(length) + placing, List.copyOf(points));
        } finally {
            running = null;
        }
    }

    @Override
    public Route snapshot() {
        var ctx = bot.getPlayerContext();
        if (cancelled || ctx.world() != world || ctx.player() != player || !feet.equals(ctx.playerFeet())
                || bot.getPathingBehavior().getGoal() != previousGoal || bot.getCustomGoalProcess().getGoal() != previousCustomGoal
                || busy(bot)) {
            cancel();
            return STALE;
        }
        try {
            return result.getNow(null);
        } catch (RuntimeException e) {
            Safe.report("route preview", e);
            cancel();
            return Route.note("Could not preview this route.");
        }
    }

    @Override
    public void cancel() {
        cancelled = true;
        result.cancel(false);
        AStarPathFinder finder = running;
        if (finder != null) {
            finder.cancel();
        }
    }
}
