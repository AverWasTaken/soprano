/*
 * This file is part of Soprano.
 *
 * Soprano is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Soprano is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Soprano.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.pathing.movement.movements;

import baritone.Baritone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;

// the two ways out of a fall that don't involve water or a wall: sit in a boat, or be somewhere else
//
// boat: riding anything means the server throws our landing away, but it has to exist first. the click goes out, the server
//   makes a boat on its next tick, tells us about it, and only then is there something to right click. from the floor up
//   that's about three blocks of falling to fit all of it in, so most of this is working out if there's time
// pearl: resets the fall and drops us where the pearl was the tick BEFORE it hit something, standing still, for 5 damage.
//   back up on a ledge if there's one to hit, otherwise down. it gets our own fall speed on top of the throw, so straight
//   down beats us to the floor
final class ClutchEscape {

    private static final int HOTBAR = 9, OFFHAND = 40;
    private static final double BOAT_WIDTH = 1.375, BOAT_HEIGHT = 0.5625;
    // stay this far inside of every reach, the server does its own ray and it doesn't round our way
    private static final double REACH_SLOP = 0.1;
    // a landing closer than this to a tick start is a coin flip
    private static final double LANDING_SLOP = 0.02;
    // a boat that's still further off than this doesn't get the wheel yet, something better could come by on the way down
    private static final int BOAT_LEAD = 5;
    // and one that shows up after we've landed on our side can still take us, for about this long
    private static final int BOAT_GRACE = 3;
    private static final int MOUNT_CLICKS = 3, PLACE_CLICKS = 2;
    // EnderpearlItem and ThrowableProjectile
    static final double PEARL_SPEED = 1.5, PEARL_GRAVITY = 0.03, PEARL_DRAG = 0.99F;
    // every axis of a throw is off by up to 0.0172275 * 1.5. all three at their worst is a one in a lot, the corners of this
    // box are about as far out as one axis at its worst
    private static final double PEARL_WOBBLE = 0.015;
    private static final double PEARL_DAMAGE = 5;
    private static final int PEARL_TICKS = 60;
    // the pearl has to be in this long before we are. the server and us don't tick at the same moment
    private static final int PEARL_SPARE = 2;
    // how far below the pearl's last spot the ground can be. standing still, this is 3 damage at worst
    private static final double PEARL_DROP = 6;
    // a ledge has to be at least this much higher than the floor to be worth aiming for
    private static final double HIGH = 4;
    static final float[] SWEEP = {75, 65, 55, 45, 35, 25, 15, 5, -10, -25, -40, -60};

    private final BlockPos floor;
    private final int impact;
    private boolean pearl;
    private int age = -1;

    // boat things
    private final Set<Integer> strangers = new HashSet<>();
    private Vec3 placed;
    private int placedAt, placeClicks, mountClicks;

    // pearl things
    private int thrownAt = -1, flight;
    private Vec3 lastPos, lastVel;

    private ClutchEscape(BlockPos floor, int impact, boolean pearl) {
        this.floor = floor;
        this.impact = impact;
        this.pearl = pearl;
    }

    // floor is what we'd land on (null is the void), ticksToImpact counts the move that lands. null if neither of them works,
    // or if it's a boat and it's too early to sit on the controls for it. ask again next tick
    static ClutchEscape find(Minecraft mc, BlockPos floor, int ticksToImpact) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null || !falling(p)) {
            return null;
        }
        Boat boat = planBoat(mc, p, floor, ticksToImpact);
        // the boat is free, but one that only works if the server answers right away is not worth 5 hp of savings
        boolean soon = boat != null && boat.in <= BOAT_LEAD;
        if (boat != null && boat.sturdy) {
            return soon ? new ClutchEscape(floor, ticksToImpact, false) : null;
        }
        if (aim(mc, p, floor, ticksToImpact) != null) {
            return new ClutchEscape(floor, ticksToImpact, true);
        }
        return soon ? new ClutchEscape(floor, ticksToImpact, false) : null;
    }

    String technique() {
        return pearl ? "PEARL" : "BOAT";
    }

    // there's a boat on the way. touching the ground doesn't end it yet, see tickMount
    boolean waiting() {
        return placed != null;
    }

    // true for as long as nobody else should touch anything
    boolean tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null || !p.isAlive() || p.isPassenger()) {
            return false;
        }
        age++;
        if (pearl) {
            return tickPearl(mc, p);
        }
        return placed == null ? tickPlace(mc, p) : tickMount(mc, p);
    }

    private static boolean falling(LocalPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.onGround() && !p.isInLiquid() && !p.isPassenger() && !p.isFallFlying()
                && !p.onClimbable() && !p.hasEffect(MobEffects.SLOW_FALLING) && !p.hasEffect(MobEffects.LEVITATION);
    }

    // ---- boat ----

    // sturdy is still fine if the boat shows up a tick late
    private record Boat(Vec3 spot, int in, boolean sturdy) {}

    private static Boat planBoat(Minecraft mc, LocalPlayer p, BlockPos floor, int ticks) {
        if (!Baritone.settings().allowPlace.value || boatSlot(p) < 0) {
            return null;
        }
        int lag = lag(mc, p);
        Vec3 feet = p.position(), vel = p.getDeltaMovement();
        // a ledge we're passing right now is better than the floor: we go by it from above to below, that's twice the time
        Boat ledge = pick(mc, p, feet, vel, ledges(mc.level, feet.add(0, p.getEyeHeight(), 0), p.blockInteractionRange()), floor, ticks, lag, 0);
        if (ledge != null && ledge.sturdy) {
            return ledge;
        }
        double top = top(mc.level, floor);
        Boat best = ledge;
        for (int t = 0; !Double.isNaN(top) && t < ticks && feet.y > top; t++) {
            // the ray that matters is straight down. don't bother with the other 24 while it's still 30 blocks off
            if (feet.y + p.getEyeHeight() - top < p.blockInteractionRange()) {
                Boat b = pick(mc, p, feet, vel, under(feet, top), floor, ticks - t, lag, t);
                // waiting only ever costs time, the first click that works is the best one
                if (b != null) {
                    return b.sturdy || best == null ? b : best;
                }
            }
            feet = feet.add(vel);
            vel = drag(vel);
        }
        return best;
    }

    private static Boat pick(Minecraft mc, LocalPlayer p, Vec3 feet, Vec3 vel, List<Vec3> spots, BlockPos floor, int ticks, int lag, int in) {
        double top = floor == null ? Double.NEGATIVE_INFINITY : top(mc.level, floor);
        Boat late = null;
        for (Vec3 spot : spots) {
            Vec3 at = boatLands(mc.level, p, feet.add(0, p.getEyeHeight(), 0), spot);
            if (at == null || ticks <= lag) {
                continue;
            }
            AABB box = boatBox(at);
            double range = p.entityInteractionRange() - REACH_SLOP;
            Vec3 seat = mount(feet, vel, p.getEyeHeight(), box, range, lag, top);
            // the corner of the ledge can get in the way by the time there's a boat to click
            if (seat == null || grab(mc.level, p, seat, box, range) == null) {
                continue;
            }
            Vec3 slow = ticks <= lag + 1 ? null : mount(feet, vel, p.getEyeHeight(), box, range, lag + 1, top);
            if (slow != null && grab(mc.level, p, slow, box, range) != null) {
                return new Boat(spot, in, true);
            }
            if (late == null) {
                late = new Boat(spot, in, false);
            }
        }
        return late;
    }

    // where our eyes are when we get to right click a boat that shows up lag ticks from now, null if we're on the ground (or
    // on top of the boat, which hurts exactly as much) before that
    static Vec3 mount(Vec3 feet, Vec3 vel, double eye, AABB boat, double range, int lag, double ground) {
        for (int t = 1; t <= lag + 6; t++) {
            feet = feet.add(vel);
            vel = drag(vel);
            boolean over = feet.x + 0.3 > boat.minX && feet.x - 0.3 < boat.maxX && feet.z + 0.3 > boat.minZ && feet.z - 0.3 < boat.maxZ;
            // we fall right through where it's going to be until our side hears about it
            double stop = t > lag && over ? Math.max(ground, boat.maxY) : ground;
            if (feet.y < stop + LANDING_SLOP) {
                return null;
            }
            Vec3 eyes = feet.add(0, eye, 0);
            if (t >= lag && boat.distanceToSqr(eyes) <= range * range) {
                return eyes;
            }
        }
        return null;
    }

    // LivingEntity.travelInAir with nobody at the keys
    static Vec3 drag(Vec3 vel) {
        return new Vec3(vel.x * 0.91, (vel.y - LadderClutch.GRAVITY) * LadderClutch.DRAG, vel.z * 0.91);
    }

    // ticks until a boat we click for exists over here. the ping in the tab list has our own tick queue baked into it, that's
    // half a tick on average and it's how localhost ends up with 25
    static int lag(int ping) {
        return 1 + Math.max(0, ping - 25) / 50;
    }

    private static int lag(Minecraft mc, LocalPlayer p) {
        if (mc.hasSingleplayerServer() || mc.getConnection() == null) {
            return 1;
        }
        PlayerInfo info = mc.getConnection().getPlayerInfo(p.getUUID());
        return lag(info == null ? 0 : info.getLatency());
    }

    // a floor corner can be all that's catching us, so not just the middle. closest first
    private static List<Vec3> under(Vec3 feet, double top) {
        List<Vec3> out = new ArrayList<>();
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                out.add(new Vec3(feet.x + x * 0.3, top, feet.z + z * 0.3));
            }
        }
        out.sort(Comparator.comparingDouble(v -> v.distanceToSqr(feet.x, top, feet.z)));
        return out;
    }

    private static List<Vec3> ledges(Level level, Vec3 eye, double reach) {
        List<Vec3> out = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int r = Mth.ceil(reach);
        BlockPos from = BlockPos.containing(eye);
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                for (int y = -r; y <= 0; y++) {
                    pos.setWithOffset(from, x, y, z);
                    double top = top(level, pos);
                    Vec3 spot = new Vec3(pos.getX() + 0.5, top, pos.getZ() + 0.5);
                    // NaN is neither of these, so nothing with no top gets in
                    if (top < eye.y && spot.distanceTo(eye) <= reach - REACH_SLOP && !level.getBlockState(pos.above()).isCollisionShapeFullBlock(level, pos.above())) {
                        out.add(spot);
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble(eye::distanceToSqr));
        return out;
    }

    // what BoatItem does with a click at this spot, null unless it's a boat sitting on something we'd like to sit on
    private static Vec3 boatLands(Level level, LocalPlayer p, Vec3 eye, Vec3 spot) {
        if (eye.distanceTo(spot) > p.blockInteractionRange() - REACH_SLOP) {
            return null;
        }
        float[] look = look(eye, spot, p.getYRot());
        Vec3 end = eye.add(Entity.calculateViewVector(look[1], look[0]).scale(p.blockInteractionRange()));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, p));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return null;
        }
        BlockPos on = hit.getBlockPos();
        Vec3 at = hit.getLocation();
        BlockState state = level.getBlockState(on);
        if (state.getCollisionShape(level, on).isEmpty()) {
            // grass eats the click and the boat shows up in the grass. it only has to fall the rest of the way
            if (nasty(state)) {
                return null;
            }
            on = on.below();
        } else if (hit.getDirection() != Direction.UP) {
            return null;
        }
        if (!support(level, on) || nasty(level.getBlockState(on.above())) || Math.abs(at.y - spot.y) > 1) {
            return null;
        }
        return level.noCollision(boatBox(at)) ? at : null;
    }

    private static AABB boatBox(Vec3 at) {
        double r = BOAT_WIDTH / 2;
        return new AABB(at.x - r, at.y, at.z - r, at.x + r, at.y + BOAT_HEIGHT, at.z + r);
    }

    // the point on this box a click from here really hits, null if it's out of range or there's a block in front
    private static Vec3 grab(Level level, LocalPlayer p, Vec3 eye, AABB box, double range) {
        Vec3 near = new Vec3(Math.clamp(eye.x, box.minX + 0.05, box.maxX - 0.05), Math.clamp(eye.y, box.minY + 0.05, box.maxY - 0.05),
                Math.clamp(eye.z, box.minZ + 0.05, box.maxZ - 0.05));
        for (Vec3 target : List.of(near, box.getCenter())) {
            Vec3 at = box.clip(eye, target).orElse(null);
            if (at != null && at.distanceTo(eye) <= range
                    && level.clip(new ClipContext(eye, at, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS) {
                return at;
            }
        }
        return null;
    }

    private boolean tickPlace(Minecraft mc, LocalPlayer p) {
        int left = impact - age;
        Boat plan = falling(p) && placeClicks < PLACE_CLICKS ? planBoat(mc, p, floor, left) : null;
        if (plan == null) {
            // knocked somewhere else on the way down, or it was never going to fit. still time to throw something?
            if (!falling(p) || aim(mc, p, floor, left) == null) {
                return false;
            }
            pearl = true;
            return tickPearl(mc, p);
        }
        InteractionHand hand = hold(p, boatSlot(p));
        face(p, plan.spot);
        if (plan.in > 0) {
            return true;
        }
        Vec3 at = boatLands(mc.level, p, p.getEyePosition(), plan.spot);
        if (at == null) {
            return true;
        }
        // whatever is already parked there isn't the one we're about to make
        strangers.clear();
        for (AbstractBoat boat : mc.level.getEntitiesOfClass(AbstractBoat.class, boatBox(at).inflate(2))) {
            strangers.add(boat.getId());
        }
        placeClicks++;
        if (use(mc, p, hand)) {
            placed = at;
            placedAt = age;
        }
        return true;
    }

    private boolean tickMount(Minecraft mc, LocalPlayer p) {
        // on the ground is not a miss yet. the boat is in the way of the move we made after clicking, so the server puts us
        // back up where we clicked from and ignores the landing until we've heard about it
        if (age - placedAt > lag(mc, p) + (p.onGround() ? BOAT_GRACE : 8) || p.isInLiquid()) {
            return false;
        }
        double range = p.entityInteractionRange();
        for (AbstractBoat boat : mc.level.getEntitiesOfClass(AbstractBoat.class, boatBox(placed).inflate(1))) {
            if (strangers.contains(boat.getId()) || !boat.getPassengers().isEmpty()) {
                continue;
            }
            Vec3 at = grab(mc.level, p, p.getEyePosition(), boat.getBoundingBox(), range);
            // sneaking right clicks don't sit down. the keys are off by now, this is for the one tick they weren't
            if (at == null || p.isShiftKeyDown() || mountClicks >= MOUNT_CLICKS) {
                break;
            }
            face(p, at);
            mountClicks++;
            InteractionHand hand = InteractionHand.MAIN_HAND;
            ItemStack stack = p.getItemInHand(hand);
            swing(p, hand, stack, mc.gameMode.interact(p, boat, new EntityHitResult(boat, at), hand));
            break;
        }
        return true;
    }

    // ---- pearl ----

    // the height we'd be standing at, and how much the drop to it takes on top of the pearl's own 5
    private record Landing(double ground, double damage) {}

    // ticks counts the pearl's own ticks, the first one is the same server tick the throw lands in
    record Flight(int ticks, Vec3 before) {}

    private record Throw(float yaw, float pitch, int ticks, double ground, double damage) {}

    private static Throw aim(Minecraft mc, LocalPlayer p, BlockPos floor, int ticks) {
        int budget = Math.min(PEARL_TICKS, ticks - PEARL_SPARE);
        double health = p.getHealth() + p.getAbsorptionAmount();
        if (budget < 1 || health <= PEARL_DAMAGE || pearlSlot(p) < 0) {
            return null;
        }
        double top = top(mc.level, floor);
        double hurt = Double.isNaN(top) ? Double.POSITIVE_INFINITY : fallDamage(p.fallDistance + p.getY() - top);
        // somewhere up here beats a hole with us at the bottom of it
        List<float[]> looks = new ArrayList<>();
        ring(looks, 24, SWEEP);
        Throw high = best(mc, p, looks, floor == null ? Double.NEGATIVE_INFINITY : top + HIGH, budget, health, hurt);
        if (high != null || floor == null) {
            return high;
        }
        // down, and leaning a bit each way for when down is a cactus or we're sliding along a wall
        looks.clear();
        looks.add(new float[]{p.getYRot(), 90});
        ring(looks, 8, 80, 65);
        return best(mc, p, looks, Double.NEGATIVE_INFINITY, budget, health, hurt);
    }

    private static void ring(List<float[]> looks, int yaws, float... pitches) {
        for (float pitch : pitches) {
            for (int i = 0; i < yaws; i++) {
                looks.add(new float[]{i * 360F / yaws - 180, pitch});
            }
        }
    }

    private static Throw best(Minecraft mc, LocalPlayer p, List<float[]> looks, double above, int budget, double health, double hurt) {
        List<Throw> good = new ArrayList<>();
        for (float[] look : looks) {
            Throw t = fling(mc.level, p, look[0], look[1], Vec3.ZERO, false, budget, health, hurt);
            if (t != null && t.ground >= above) {
                good.add(t);
            }
        }
        // the least far down, give or take a few blocks, and then whatever gets there first
        good.sort(Comparator.<Throw>comparingInt(t -> (int) (Math.max(0, p.getY() - t.ground) / 4)).thenComparingDouble(t -> t.ticks + 3 * t.damage));
        for (Throw t : good) {
            if (steady(mc.level, p, t, above, budget, health, hurt)) {
                return t;
            }
        }
        return null;
    }

    // the throw is random, so it has to be a good idea wherever in the spread it goes
    private static boolean steady(Level level, LocalPlayer p, Throw t, double above, int budget, double health, double hurt) {
        for (int i = 0; i < 8; i++) {
            Vec3 off = new Vec3((i & 1) == 0 ? PEARL_WOBBLE : -PEARL_WOBBLE, (i & 2) == 0 ? PEARL_WOBBLE : -PEARL_WOBBLE, (i & 4) == 0 ? PEARL_WOBBLE : -PEARL_WOBBLE);
            Throw other = fling(level, p, t.yaw, t.pitch, off, true, budget, health, hurt);
            if (other == null || other.ground < above) {
                return false;
            }
        }
        return true;
    }

    private static Throw fling(Level level, LocalPlayer p, float yaw, float pitch, Vec3 off, boolean mobs, int budget, double health, double hurt) {
        Vec3 from = p.getEyePosition().subtract(0, 0.1, 0);
        Vec3 vel = Entity.calculateViewVector(pitch, yaw).scale(PEARL_SPEED).add(off).add(lastMove(p));
        Flight flight = fly(from, vel, budget, (a, b) -> {
            HitResult hit = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            return hit.getType() != HitResult.Type.MISS;
        }, (a, b) -> !level.getFluidState(BlockPos.containing(b)).isEmpty()
                // a mob in the way is a teleport to wherever the mob is. looking for them costs more than the rest of this, so
                // only for the throws that got this far
                || mobs && !level.getEntities(p, new AABB(a, b).inflate(0.5), Entity::canBeHitByProjectile).isEmpty());
        if (flight == null) {
            return null;
        }
        Landing landing = landing(level, p, flight.before);
        if (landing == null || !worth(hurt, health, PEARL_DAMAGE + landing.damage)) {
            return null;
        }
        return new Throw(yaw, pitch, flight.ticks, landing.ground, landing.damage);
    }

    // ThrowableProjectile.tick: gravity, drag, and only then the move. null if it's still going when the time is up, or if it
    // goes through something that makes the rest of this a guess
    static Flight fly(Vec3 pos, Vec3 vel, int max, BiPredicate<Vec3, Vec3> hits, BiPredicate<Vec3, Vec3> spoils) {
        for (int t = 1; t <= max; t++) {
            vel = new Vec3(vel.x, vel.y - PEARL_GRAVITY, vel.z).scale(PEARL_DRAG);
            Vec3 next = pos.add(vel);
            if (hits.test(pos, next)) {
                return spoils.test(pos, pos) ? null : new Flight(t, pos);
            }
            if (spoils.test(pos, next)) {
                return null;
            }
            pos = next;
        }
        return null;
    }

    // we show up here with no speed and drop straight down. null if that's inside a wall, in something, or over nothing
    private static Landing landing(Level level, LocalPlayer p, Vec3 at) {
        if (!level.hasChunkAt(BlockPos.containing(at))) {
            return null;
        }
        AABB box = p.getDimensions(Pose.STANDING).makeBoundingBox(at);
        if (!level.noCollision(p, box)) {
            return null;
        }
        BlockHitResult hit = level.clip(new ClipContext(at, at.subtract(0, PEARL_DROP, 0), ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p));
        if (hit.getType() != HitResult.Type.BLOCK || !support(level, hit.getBlockPos())) {
            return null;
        }
        double drop = at.y - hit.getLocation().y;
        // everything our body goes through on the way down, corners too, since fire doesn't care about our middle
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(box.minX), Mth.floor(box.minY - drop + 0.01), Mth.floor(box.minZ),
                Mth.floor(box.maxX), Mth.floor(box.maxY), Mth.floor(box.maxZ))) {
            if (nasty(level.getBlockState(pos))) {
                return null;
            }
        }
        return new Landing(hit.getLocation().y, fallDamage(drop));
    }

    static double fallDamage(double fall) {
        return Math.max(0, Math.floor(fall + 1e-6 - 3));
    }

    // never die to the cure, and don't pay 5 to save 6
    static boolean worth(double fall, double health, double cost) {
        return health > cost && (fall >= health || fall >= cost + 3);
    }

    // the server adds the last move it saw us make, not our velocity. between ticks that's just how far we are from where the
    // tick started. in the middle of one those are the same spot, so take the drag back off of the velocity
    private static Vec3 lastMove(LocalPlayer p) {
        Vec3 moved = p.position().subtract(p.xo, p.yo, p.zo);
        if (moved.lengthSqr() > 1e-6) {
            return moved;
        }
        Vec3 vel = p.getDeltaMovement();
        return new Vec3(vel.x / 0.91, vel.y / LadderClutch.DRAG + LadderClutch.GRAVITY, vel.z / 0.91);
    }

    private boolean tickPearl(Minecraft mc, LocalPlayer p) {
        Vec3 pos = p.position(), vel = p.getDeltaMovement();
        if (thrownAt < 0) {
            Throw t = falling(p) ? aim(mc, p, floor, impact - age) : null;
            if (t == null) {
                return false;
            }
            InteractionHand hand = hold(p, pearlSlot(p));
            p.setYRot(p.getYRot() + Mth.wrapDegrees(t.yaw - p.getYRot()));
            p.setXRot(t.pitch);
            if (!use(mc, p, hand)) {
                return false;
            }
            thrownAt = age;
            flight = t.ticks;
        } else if (teleported(lastPos, lastVel, pos, vel)) {
            return false;
        } else if (p.onGround() || p.isInLiquid() || age - thrownAt > flight + lag(mc, p) + 8) {
            return false;
        }
        lastPos = pos;
        lastVel = vel;
        return true;
    }

    // falling doesn't move us a block further than we were going, and it doesn't stop us in the air
    static boolean teleported(Vec3 pos, Vec3 vel, Vec3 now, Vec3 nowVel) {
        return now.distanceTo(pos.add(vel)) > 1 || (vel.y < -0.5 && nowVel.y > vel.y + 0.4);
    }

    // ---- hands and blocks ----

    private static int boatSlot(LocalPlayer p) {
        return slot(p, false);
    }

    private static int pearlSlot(LocalPlayer p) {
        return slot(p, true);
    }

    // whatever is in our hands already, then the hotbar. the main inventory takes a click we don't have time for
    private static int slot(LocalPlayer p, boolean pearl) {
        var inv = p.getInventory();
        if (fits(p, inv.getItem(inv.getSelectedSlot()), pearl)) {
            return inv.getSelectedSlot();
        }
        for (int i = 0; i < HOTBAR; i++) {
            if (fits(p, inv.getItem(i), pearl)) {
                return i;
            }
        }
        return fits(p, p.getOffhandItem(), pearl) ? OFFHAND : -1;
    }

    private static boolean fits(LocalPlayer p, ItemStack stack, boolean pearl) {
        return !stack.isEmpty() && (pearl ? stack.is(Items.ENDER_PEARL) : stack.getItem() instanceof BoatItem) && !p.getCooldowns().isOnCooldown(stack);
    }

    private static InteractionHand hold(LocalPlayer p, int slot) {
        if (slot == OFFHAND) {
            return InteractionHand.OFF_HAND;
        }
        p.getInventory().setSelectedSlot(slot);
        return InteractionHand.MAIN_HAND;
    }

    private static boolean use(Minecraft mc, LocalPlayer p, InteractionHand hand) {
        return swing(p, hand, p.getItemInHand(hand), mc.gameMode.useItem(p, hand));
    }

    private static boolean swing(LocalPlayer p, InteractionHand hand, ItemStack stack, InteractionResult result) {
        if (!(result instanceof InteractionResult.Success success)) {
            return false;
        }
        if (success.swingSource() == InteractionResult.SwingSource.PREDICTED) {
            p.swing(hand, stack.getInteractAnimation(), false);
        }
        return true;
    }

    private static void face(LocalPlayer p, Vec3 target) {
        float[] look = look(p.getEyePosition(), target, p.getYRot());
        p.setYRot(look[0]);
        p.setXRot(look[1]);
    }

    // yaw, pitch. straight down has no yaw, keep the one we've got instead of snapping north
    static float[] look(Vec3 eye, Vec3 target, float yaw) {
        Vec3 d = target.subtract(eye);
        double flat = Math.hypot(d.x, d.z);
        if (flat > 1e-4) {
            yaw += Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90 - yaw);
        }
        return new float[]{yaw, (float) -Math.toDegrees(Math.atan2(d.y, flat))};
    }

    // the height of the top of this block, NaN if there's nothing there to stand on
    private static double top(Level level, BlockPos pos) {
        if (pos == null) {
            return Double.NaN;
        }
        VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
        return shape.isEmpty() ? Double.NaN : pos.getY() + shape.max(Direction.Axis.Y);
    }

    private static boolean support(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !nasty(state) && !state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean nasty(BlockState state) {
        Block block = state.getBlock();
        return !state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(BlockTags.CAMPFIRES)
                || block == Blocks.MAGMA_BLOCK || block == Blocks.CACTUS || block == Blocks.SWEET_BERRY_BUSH || block == Blocks.WITHER_ROSE
                || block == Blocks.COBWEB || block == Blocks.POWDER_SNOW || block == Blocks.LAVA_CAULDRON || block == Blocks.POINTED_DRIPSTONE
                || block == Blocks.SULFUR_SPIKE || block == Blocks.END_PORTAL || block == Blocks.NETHER_PORTAL;
    }
}
