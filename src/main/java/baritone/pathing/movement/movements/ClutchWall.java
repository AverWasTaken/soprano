package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.pathing.movement.MovementHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.List;

// falling past a wall with a block in hand: stick the block on the wall and land on it. nobody steers, the coast has to
// cross the block by itself. aim on one tick, click on the next, since the server has to hear about the look first
final class ClutchWall {
    // damage is floor(fall - 3) with the landing move in it, so just under 4 is free
    static final double FREE_FALL = 3.9;
    // how much of us has to be over the block, both before and after the stride of the landing tick
    static final double FOOTING = .1;
    // more footing than this doesn't make it any safer, being higher up does
    private static final double PLENTY = .25;
    // stay this far inside of our reach, same as ClutchEscape
    private static final double REACH_SLOP = .1;
    // a tick start this close to the top of the block could go either way
    private static final double EDGE = 1e-3;
    // vanilla rounds a crawl down to zero and we don't, that's worth .003. anything over this is a hit or a setback
    private static final double DRIFT = .01;
    private static final int TIMEOUT = 16;

    // click is how many ticks from now, 1 means aim right now
    private record Plan(BlockPos wall, Direction out, Vec3 aim, int click, double footing) {
        BlockPos cell() {
            return wall.relative(out);
        }
    }

    // where the coast comes down on something this high. the stride is the whole one, a wall can only make it shorter
    record Touch(double fall, Vec3 before, Vec3 after) {
        double footing(BlockPos cell) {
            return Math.min(over(before, cell), over(after, cell));
        }

        private static double over(Vec3 feet, BlockPos cell) {
            return Math.min(.8 - Math.abs(feet.x - cell.getX() - .5), .8 - Math.abs(feet.z - cell.getZ() - .5));
        }
    }

    private final boolean ready;
    private int ticks;
    private Plan aimed;
    private Vec3 feet, speed;
    private BlockPos placed;

    private ClutchWall(boolean ready) {
        this.ready = ready;
    }

    static ClutchWall find(Baritone bot, LocalPlayer p, ClutchForecast coast) {
        Plan plan = plan(bot, p, coast);
        return plan == null ? null : new ClutchWall(plan.click == 1);
    }

    // is it time to aim. if not there's a click further down, and nobody has to give up the controls for it yet
    boolean ready() {
        return ready;
    }

    // the speed every step of the path starts with. same math as the forecast, it just doesn't write it down
    static List<Vec3> speeds(List<Vec3> path, Vec3 v, double gravity) {
        List<Vec3> speeds = new ArrayList<>();
        speeds.add(v);
        for (int i = 0; i + 1 < path.size(); ++i) {
            Vec3 step = path.get(i + 1).subtract(path.get(i));
            v = new Vec3(Math.abs(step.x - v.x) < 1e-6 ? v.x * .91 : 0,
                    ((Math.abs(step.y - v.y) < 1e-6 ? v.y : 0) - gravity) * .98, Math.abs(step.z - v.z) < 1e-6 ? v.z * .91 : 0);
            speeds.add(v);
        }
        return speeds;
    }

    // null if a block with its top at this height, there from this click on, is too late or hurts
    static Touch touch(List<Vec3> path, List<Vec3> speeds, double fall, int click, int top) {
        for (int i = 0; i + 1 < path.size(); ++i) {
            Vec3 from = path.get(i), to = path.get(i + 1);
            if (i >= click) {
                if (from.y < top + EDGE) return null;
                if (to.y < top - EDGE) {
                    fall += from.y - top;
                    // down goes first, so the stride happens on top of the block
                    return fall > FREE_FALL ? null : new Touch(fall, from, from.add(speeds.get(i).multiply(1, 0, 1)));
                }
            }
            fall = to.y > from.y ? 0 : fall + from.y - to.y;
        }
        return null;
    }

    // the first click that works, and out of those the one with enough footing, then the highest
    private static Plan plan(Baritone bot, LocalPlayer p, ClutchForecast coast) {
        List<Vec3> path = coast.path(), speeds = speeds(path, p.getDeltaMovement(), p.getGravity());
        double fall = p.fallDistance;
        for (int click = 1; click < coast.ticks(); ++click) {
            Vec3 from = path.get(click - 1), at = path.get(click);
            fall = at.y > from.y ? 0 : fall + from.y - at.y;
            // it only gets worse from here, so this is also what keeps a long drop from being a lot of rays
            if (fall > FREE_FALL) return null;
            Plan best = null;
            Vec3 eye = at.add(0, p.getEyeHeight(), 0);
            for (int top = Mth.floor(at.y); top > at.y - FREE_FALL; --top) {
                Touch touch = touch(path, speeds, p.fallDistance, click, top);
                if (touch == null) continue;
                for (BlockPos cell : BlockPos.betweenClosed(Mth.floor(touch.before.x - .3), top - 1, Mth.floor(touch.before.z - .3),
                        Mth.floor(touch.before.x + .3), top - 1, Mth.floor(touch.before.z + .3))) {
                    double footing = Math.min(PLENTY, touch.footing(cell));
                    if (footing < FOOTING || best != null && footing <= best.footing + 1e-6) continue;
                    for (Direction out : Direction.Plane.HORIZONTAL) {
                        BlockPos wall = cell.relative(out.getOpposite()).immutable();
                        if (!allowed(bot, p, wall, out, touch)) continue;
                        Vec3 aim = aim(p, eye, wall, out);
                        if (aim == null) continue;
                        best = new Plan(wall, out, aim, click, footing);
                        break;
                    }
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    private static boolean allowed(Baritone bot, LocalPlayer p, BlockPos wall, Direction out, Touch touch) {
        var world = p.level();
        BlockPos cell = wall.relative(out);
        if (!AutoClutch.empty(bot, cell) || !AutoClutch.support(bot, wall)
                || MovementHelper.avoidWalkingInto(world.getBlockState(wall))) return false;
        int slot = ClutchLedge.slot(p, wall);
        if (slot < 0 || !(p.getInventory().getItem(slot).getItem() instanceof BlockItem item)
                || !world.isUnobstructed(item.getBlock().defaultBlockState(), cell, CollisionContext.of(p))) return false;
        // we fell through the space over the block so it's empty, but empty isn't the same thing as nice
        AABB body = new AABB(touch.before, touch.after).inflate(.299, 0, .299).expandTowards(0, 1.8, 0).move(0, cell.getY() + 1.001 - touch.before.y, 0);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(body.getMinPosition()), BlockPos.containing(body.getMaxPosition()))) {
            if (MovementHelper.avoidWalkingInto(world.getBlockState(pos))) return false;
        }
        return true;
    }

    // straight across first, then the upper and lower parts of the face in case something is poking out
    private static Vec3 aim(LocalPlayer p, Vec3 eye, BlockPos wall, Direction out) {
        for (double up : new double[]{.5, .8, .2}) {
            Vec3 aim = Vec3.atCenterOf(wall).add(out.getUnitVec3().scale(.5)).add(0, up - .5, 0);
            aim = out.getAxis() == Direction.Axis.X
                    ? new Vec3(aim.x, aim.y, Math.clamp(eye.z, wall.getZ() + .15, wall.getZ() + .85))
                    : new Vec3(Math.clamp(eye.x, wall.getX() + .15, wall.getX() + .85), aim.y, aim.z);
            if (eye.distanceTo(aim) <= p.blockInteractionRange() - REACH_SLOP
                    && AutoClutch.ray(p, eye, aim.subtract(eye), wall, out, false) != null) return aim;
        }
        return null;
    }

    // only while airborne. false is for good, the caller isn't supposed to try this fall again
    boolean tick(AutoClutch owner, Minecraft mc) {
        LocalPlayer p = mc.player;
        if (++ticks > TIMEOUT) return false;
        var coast = ClutchForecast.project(p, 0);
        if (placed != null) return caught(p, coast);
        if (coast == null) return false;
        if (aimed != null) {
            Plan plan = aimed;
            aimed = null;
            if (p.position().distanceTo(feet) > DRIFT || p.getDeltaMovement().distanceTo(speed) > DRIFT) return false;
            var hit = AutoClutch.hit(p, plan.wall, plan.out, false);
            // no hit is usually us standing up out of a sneak, which moves the eye. there might be time for another look
            if (hit != null) return click(owner.bot, mc, p, coast, plan, hit);
        }
        Plan plan = plan(owner.bot, p, coast);
        if (plan == null) return false;
        if (plan.click > 1) return true;
        feet = coast.path().get(1);
        speed = speeds(coast.path(), p.getDeltaMovement(), p.getGravity()).get(1);
        AutoClutch.look(p, plan.aim.subtract(feet.add(0, p.getEyeHeight(), 0)));
        aimed = plan;
        return true;
    }

    private boolean click(Baritone bot, Minecraft mc, LocalPlayer p, ClutchForecast coast, Plan plan, BlockHitResult hit) {
        BlockPos cell = plan.cell();
        Touch touch = touch(coast.path(), speeds(coast.path(), p.getDeltaMovement(), p.getGravity()), p.fallDistance, 0, cell.getY() + 1);
        if (touch == null || touch.footing(cell) < FOOTING || !allowed(bot, p, plan.wall, plan.out, touch)) return false;
        p.getInventory().setSelectedSlot(ClutchLedge.slot(p, plan.wall));
        if (!mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit).consumesAction()) return false;
        AutoClutch.swing(p);
        placed = cell;
        // the block is in our own world already, so the forecast can say if we really land on it
        return caught(p, ClutchForecast.project(p, 0));
    }

    // the server can still take the block back, and something can still knock us off course
    private boolean caught(LocalPlayer p, ClutchForecast coast) {
        return p.level().getBlockState(placed).isCollisionShapeFullBlock(p.level(), placed)
                && coast != null && coast.floor() != null && coast.fall() <= FREE_FALL;
    }
}
