package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.BucketPour;
import baritone.Baritone;
import baritone.altoclef.AltoClefSettings;
import baritone.pathing.movement.MovementHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** A single hotbar save over whatever is down there. Only our own confirmed water may be collected. */
// nothing in here assumes where a click ends up. grass has an outline, so a bucket aimed at the floor under it usually pours
// on top of the grass instead, and a slab drinks the water. so: cast the ray vanilla is going to cast, work out which cell
// that fills, and only click if falling through that cell saves us
final class ClutchLanding {
    // damage is floor(fall - 3) with the landing move in it, so just under 4 is free
    private static final double FREE_FALL = 3.9;
    // cells over the landing that are worth hanging something in
    private static final int CELLS = 5;

    private final Item item;
    private final int slot;
    private BlockPos cell;
    private boolean placed;
    private int after;
    private boolean picked;
    private boolean sneak;

    private ClutchLanding(Item item, int slot) {
        this.item = item;
        this.slot = slot;
    }

    private record Click(Vec3 aim, BlockHitResult hit, BlockPos cell, boolean sneak) {}

    boolean sneaking() {
        return sneak;
    }

    private static boolean waterAllowed(LocalPlayer p) {
        return Baritone.settings().allowWaterBucketFall.value
                && !p.level().environmentAttributes().getDimensionValue(EnvironmentAttributes.WATER_EVAPORATES);
    }

    private static boolean allowed(LocalPlayer p, Item item) {
        return item == Items.WATER_BUCKET ? waterAllowed(p) : Baritone.settings().allowPlace.value;
    }

    static ClutchLanding find(Baritone bot, LocalPlayer p, ClutchForecast forecast) {
        if (forecast.floor() == null) return null;
        for (Item item : List.of(Items.WATER_BUCKET, Items.VINE, Items.LADDER)) {
            int slot = AutoClutch.slot(p, item);
            if (slot >= 0 && allowed(p, item) && ahead(bot, p, item, forecast, 0) != null) return new ClutchLanding(item, slot);
        }
        return null;
    }

    // is there any tick between here and the floor where a click works. if not, something else should get its turn
    private static Click ahead(Baritone bot, LocalPlayer p, Item item, ClutchForecast forecast, int start) {
        for (int t = start; t < forecast.ticks(); ++t) {
            Click candidate = click(bot, p, item, forecast, t);
            if (candidate != null) return candidate;
        }
        return null;
    }

    // the click to make at the start of tick t of the forecast, null if there isn't one from there
    private static Click click(Baritone bot, LocalPlayer p, Item item, ClutchForecast forecast, int t) {
        Vec3 eye = forecast.path().get(t).add(0, p.getEyeHeight(), 0);
        double reach = p.blockInteractionRange();
        boolean water = item == Items.WATER_BUCKET;
        // most of a long fall is spent too far up to touch anything, don't bother casting rays from there
        if (eye.y - forecast.contact().y > reach + (water ? 2 : CELLS)) return null;
        for (Vec3 aim : water ? pours(forecast) : hangs(forecast)) {
            if (eye.distanceToSqr(aim) > reach * reach) continue;
            Click click = resolve(bot, p, item, forecast, t, eye, aim.subtract(eye), aim);
            if (click != null) return click;
        }
        return null;
    }

    // Straight down first, then the corners of the floor to get past a plant, then the walls.
    private static List<Vec3> pours(ClutchForecast forecast) {
        List<Vec3> aims = new ArrayList<>();
        Vec3 c = forecast.contact();
        BlockPos floor = forecast.floor();
        aims.add(new Vec3(Math.clamp(c.x, floor.getX() + .05, floor.getX() + .95), c.y, Math.clamp(c.z, floor.getZ() + .05, floor.getZ() + .95)));
        aims.add(new Vec3(floor.getX() + .5, c.y, floor.getZ() + .5));
        for (int i = 0; i < 4; ++i) {
            aims.add(new Vec3(floor.getX() + ((i & 1) == 0 ? .04 : .96), c.y, floor.getZ() + ((i & 2) == 0 ? .04 : .96)));
        }
        sides(aims, BlockPos.containing(c.x, c.y + 1e-6, c.z), 2);
        return aims;
    }

    private static List<Vec3> hangs(ClutchForecast forecast) {
        List<Vec3> aims = new ArrayList<>();
        Vec3 c = forecast.contact();
        sides(aims, BlockPos.containing(c.x, c.y + 1e-6, c.z), CELLS);
        return aims;
    }

    private static void sides(List<Vec3> aims, BlockPos bottom, int cells) {
        for (int i = 0; i < cells; ++i) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                Vec3 face = Vec3.atCenterOf(bottom.above(i)).add(side.getUnitVec3().scale(.5));
                aims.add(face.add(0, .30, 0));
                aims.add(face);
            }
        }
    }

    private static Click resolve(Baritone bot, LocalPlayer p, Item item, ClutchForecast forecast, int t, Vec3 eye, Vec3 direction, Vec3 aim) {
        // same ray as Item.getPlayerPOVHitResult
        var hit = p.level().clip(new ClipContext(eye, eye.add(direction.normalize().scale(p.blockInteractionRange())),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.BLOCK || !mayTouch(bot, hit.getBlockPos())) return null;
        if (item == Items.WATER_BUCKET) {
            BlockPos cell = pour(bot, p, forecast, t, hit, false);
            if (cell != null) return new Click(aim, hit, cell, false);
            // A top slab, stair or fence can absorb the water below the player's feet.
            // Hold sneak before the click only if the adjacent air cell actually catches us.
            if (hit.getDirection() != Direction.UP || !p.level().isEmptyBlock(hit.getBlockPos().above())
                    || !(p.level().getBlockState(hit.getBlockPos()).getBlock() instanceof LiquidBlockContainer)) return null;
            cell = pour(bot, p, forecast, t, hit, true);
            return cell == null ? null : new Click(aim, hit, cell, true);
        }
        BlockPos cell = hang(bot, p, item, forecast, t, hit);
        return cell == null ? null : new Click(aim, hit, cell, false);
    }

    private static boolean mayTouch(Baritone bot, BlockPos pos) {
        var world = bot.getPlayerContext().world();
        return bot.bsi.worldBorder.canPlaceAt(pos.getX(), pos.getZ()) && !AltoClefSettings.getInstance().shouldAvoidPlacingAt(pos)
                && !MovementHelper.opensWhenClicked(world.getBlockState(pos), world, pos);
    }

    // where the bucket goes with this click, null if that's nowhere good
    private static BlockPos pour(Baritone bot, LocalPlayer p, ClutchForecast forecast, int t, BlockHitResult hit, boolean sneak) {
        var world = p.level();
        BlockPos cell = BucketPour.waterGoesTo(world, hit.getBlockPos(), hit.getDirection(), sneak);
        if (cell == null || !mayTouch(bot, cell)) return null;
        BlockState state = world.getBlockState(cell);
        // a portal is "not solid" and the bucket would happily wash it away
        if (!state.getFluidState().isEmpty() || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_GATEWAY)) return null;
        return soaks(p, forecast, t, cell) ? cell : null;
    }

    // a bottom slab full of water is wet above the slab, so that one counts. stairs, leaves and top slabs stop us before the
    // water does. the server throws away the whole fall on any move that touches water, landing included
    private static boolean soaks(LocalPlayer p, ClutchForecast forecast, int t, BlockPos cell) {
        var source = Fluids.WATER.defaultFluidState();
        for (int i = forecast.ticks() - 1; i >= t; --i) {
            Vec3 to = forecast.path().get(i + 1);
            if (p.collidedWithFluid(source, cell, forecast.path().get(i), to)) return to.y - forecast.contact().y < 2.9;
        }
        return false;
    }

    // same for a ladder or vine
    private static BlockPos hang(Baritone bot, LocalPlayer p, Item item, ClutchForecast forecast, int t, BlockHitResult hit) {
        var world = p.level();
        BlockPos at = hit.getBlockPos();
        Direction face = hit.getDirection();
        // clicking a plant puts it where the plant was
        boolean swap = gives(world.getBlockState(at));
        if (!swap && !AutoClutch.support(bot, at)) return null;
        BlockPos cell = swap ? at : at.relative(face);
        BlockState old = world.getBlockState(cell);
        if (!mayTouch(bot, cell) || !old.isAir() && !gives(old) || !catches(forecast, t, cell)) return null;
        // clicking a wall uses that wall. otherwise it depends on where the server thinks we're looking, and that's a tick old,
        // so any side it could pick has to be fine
        Direction wall = face.getOpposite();
        if (!swap && face.getAxis().isHorizontal() && holds(p, item, cell, wall)) {
            return fits(bot, p, item, forecast, t, cell, wall) ? cell : null;
        }
        boolean any = false;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (!holds(p, item, cell, side)) continue;
            if (!fits(bot, p, item, forecast, t, cell, side)) return null;
            any = true;
        }
        return any ? cell : null;
    }

    // would a ladder or vine click replace this. snow says it's replaceable at any height, but it only means the thin kind
    private static boolean gives(BlockState state) {
        return !state.isAir() && state.canBeReplaced() && state.getFluidState().isEmpty() && !(state.getBlock() instanceof BaseFireBlock)
                && !(state.getBlock() instanceof SnowLayerBlock && state.getValue(SnowLayerBlock.LAYERS) > 1);
    }

    private static boolean holds(LocalPlayer p, Item item, BlockPos cell, Direction side) {
        BlockPos wall = cell.relative(side);
        return item == Items.VINE ? VineBlock.isAcceptableNeighbour(p.level(), wall, side)
                : p.level().getBlockState(wall).isFaceSturdy(p.level(), wall, side.getOpposite());
    }

    private static boolean fits(Baritone bot, LocalPlayer p, Item item, ClutchForecast forecast, int t, BlockPos cell, Direction side) {
        BlockPos wall = cell.relative(side);
        if (MovementHelper.avoidWalkingInto(p.level().getBlockState(wall)) || !mayTouch(bot, wall)) return false;
        if (item == Items.VINE) return true;
        // a ladder is thick enough to land on, and that hurts just as much as the floor
        AABB ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, side.getOpposite())
                .getCollisionShape(p.level(), cell).bounds().move(cell).inflate(.01);
        AABB body = p.getBoundingBox().move(p.position().scale(-1));
        for (int i = t; i < forecast.path().size(); ++i) {
            AABB now = body.move(forecast.path().get(i));
            if (i > t) now = now.minmax(body.move(forecast.path().get(i - 1)));
            if (now.intersects(ladder)) return false;
        }
        return true;
    }

    // climbables only count if our middle goes through the cell, but they count at any speed. the move that does it is still in
    // the fall distance afterwards. starting a tick in there also slows us down, so then it's only the drop out of the cell
    private static boolean catches(ClutchForecast forecast, int t, BlockPos cell) {
        AABB box = new AABB(cell);
        for (int i = forecast.ticks() - 1; i >= t; --i) {
            Vec3 from = forecast.path().get(i);
            boolean inside = box.contains(from);
            if (inside || box.clip(from, forecast.path().get(i + 1)).isPresent()) {
                return (inside ? cell.getY() + .3 : from.y) - forecast.contact().y < FREE_FALL;
            }
        }
        return false;
    }

    String technique() {
        return item == Items.WATER_BUCKET ? "WATER" : item == Items.VINE ? "VINE" : "LADDER";
    }

    boolean tick(Baritone bot, Minecraft mc) {
        sneak = false;
        LocalPlayer p = mc.player;
        boolean water = item == Items.WATER_BUCKET;
        if (placed) {
            ++after;
            if (!water) return !p.onGround() && !p.onClimbable() && after < 8;
            if (picked) {
                if (!p.getInventory().getItem(slot).is(Items.WATER_BUCKET)) return after < 18;
                bot.getPathingBehavior().recoveredClutchWater(cell);
                return false;
            }
            if (after > 20 || !waterAllowed(p)) return false;
            if (!p.onGround() && !(p.isInWater() && p.fallDistance < 1 && Math.abs(p.getDeltaMovement().y) < .25)) return true;
            if (after < 4 || !BucketPour.isWaterSource(p.level(), cell)
                    || !p.getInventory().getItem(slot).is(Items.BUCKET)) return true;
            AutoClutch.look(p, Vec3.atCenterOf(cell).subtract(p.getEyePosition()));
            if (AutoClutch.hit(p, cell, null, true) == null) return true;
            p.getInventory().setSelectedSlot(slot);
            picked = mc.gameMode.useItem(p, InteractionHand.MAIN_HAND).consumesAction();
            if (picked) AutoClutch.swing(p);
            return picked;
        }
        if (p.onGround() || p.isInWater() || p.onClimbable() || !p.getInventory().getItem(slot).is(item) || !allowed(p, item)) return false;
        var forecast = ClutchForecast.project(p, 0);
        if (forecast == null || forecast.floor() == null) return false;
        Click click = click(bot, p, item, forecast, 0);
        if (click == null) {
            Click next = ahead(bot, p, item, forecast, 1);
            sneak = next != null && next.sneak();
            return next != null;
        }
        AutoClutch.look(p, click.aim().subtract(p.getEyePosition()));
        // the look got rounded to floats on the way in. ask again with the one that's really going out
        click = resolve(bot, p, item, forecast, 0, p.getEyePosition(), p.getLookAngle(), click.aim());
        if (click == null) return true;
        // The server must already have seen the matching input before receiving the use packet.
        if (water && p.isShiftKeyDown() != click.sneak()) {
            sneak = click.sneak();
            return true;
        }
        p.getInventory().setSelectedSlot(slot);
        cell = click.cell();
        placed = (water ? mc.gameMode.useItem(p, InteractionHand.MAIN_HAND)
                : mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, click.hit())).consumesAction();
        if (placed) AutoClutch.swing(p);
        return placed;
    }
}
