/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import adris.altoclef.util.helpers.BucketPour;
import baritone.Baritone;
import baritone.altoclef.AltoClefSettings;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.Rotation;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.MovementState;
import baritone.pathing.neural.CliffArc;
import baritone.utils.ExperimentalMovement;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** Runway, jump, bucket and recovery are a single planned fall. */
public final class MovementCliffJump extends MovementFall {
    private static final int RUN = 3; // blocks of runway, counting src
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    private final int dx, dz, depth;
    // flight counts ticks since the jump and stays 0 on the runway. release is the one where we let go of the keys
    private int waitForLanding, flight, release;
    private int bucketSlot = -1, previousSlot = -1;

    public MovementCliffJump(CalculationContext c, BetterBlockPos src, BetterBlockPos dest) {
        super(c.getBaritone(), src, dest);
        dx = Integer.signum(dest.x-src.x);
        dz = Integer.signum(dest.z-src.z);
        depth = src.y-dest.y;
    }

    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        if (!c.canJumpWithBucket || c.blockReach < 4.45 || y+3 > c.maxY || Math.abs(dx)+Math.abs(dz)!=1
                || !c.get(x+RUN*dx,y-1,z+RUN*dz).isAir() || c.get(x+(RUN-1)*dx,y-1,z+(RUN-1)*dz).isAir()) return;
        int limit = Math.min(CliffArc.MAX, Math.min(c.maxFallHeightBucket-2, y-c.minY-1));
        for (int h=CliffArc.MIN; h<=limit; h++) {
            CliffArc arc = CliffArc.forDrop(h);
            if (arc == null) continue;
            int length = RUN+arc.landing(), a = x+length*dx, b = z+length*dz;
            var floor = c.get(a,y-h-1,b);
            if (floor.isAir()) continue;
            // The apex adds 1.25 blocks to the worst case if the server refuses the click.
            if (!ExperimentalMovement.canAffordBucketMiss(c.health,h+2)
                    || !c.worldBorder.canPlaceAt(a,b) || c.isPlaceProtected(a,y-h,b)
                    || !MovementDescend.bucketFloor(floor) || !MovementHelper.canPlaceAgainst(c,a,y-h-1,b)
                    || c.failedMoves.penalty(x,y,z,a,y-h,b)>0
                    || !clearFlight(c,x,y,z,dx,dz,length,h)) return;
            out.x = a;
            out.y = y-h;
            out.z = b;
            // Same bucket penalty as a vertical fall, plus the runway, flight and pickup.
            out.cost = c.biasJump((RUN-0.5)*SPRINT_ONE_BLOCK_COST + arc.ticks()+c.jumpPenalty)
                    + c.placeBucketCost() + 5;
            return;
        }
    }

    // A dry open flight and a flat three-wide pad with room to drift past the source.
    private static boolean clearFlight(CalculationContext c, int x, int y, int z, int dx, int dz, int length, int h) {
        for (int along=0; along<=length+2; along++) {
            boolean runway = along<RUN, pad = along>=length-1;
            int feet = runway ? y : y-h;
            int width = pad ? 1 : 0;
            for (int across=-width; across<=width; across++) {
                int a=x+along*dx+across*dz, b=z+along*dz-across*dx;
                if (!c.worldBorder.entirelyContains(a,b) || !c.bsi.worldContainsLoadedChunk(a,b)) return false;
                if ((runway || pad) && !MovementCadenceStep.solid(c,a,feet-1,b)) return false;
                // we only fly down the middle, the rest of the pad just needs headroom
                int top = across==0 && along<=length ? y+3 : feet+1;
                for (int level=feet; level<=top; level++) {
                    if (!c.get(a,level,b).isAir() || c.altoAvoidsWalkThrough(a,level,b)) return false;
                }
            }
        }
        return true;
    }

    @Override public double calculateCost(CalculationContext c) {
        if (flight>0) return CliffArc.forDrop(depth).ticks()+5;
        MutableMoveResult r = new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,r);
        return r.x==dest.x && r.y==dest.y && r.z==dest.z ? r.cost : COST_INF;
    }

    @Override protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        int length = Math.abs(dest.x-src.x)+Math.abs(dest.z-src.z);
        for (int i=0; i<=length; i++) {
            for (int y=i<RUN ? src.y : dest.y; y<=src.y+2; y++) {
                positions.add(new BetterBlockPos(src.x+i*dx,y,src.z+i*dz));
            }
        }
        return positions;
    }

    @Override public void reset() {
        super.reset();
        waitForLanding = flight = release = 0;
        bucketSlot = previousSlot = -1;
    }

    @Override public boolean safeToCancel(MovementState state) {
        return state.getStatus()!=MovementStatus.RUNNING || flight==0;
    }

    @Override protected boolean controlsSwimming() { return flight>0; }

    // how far off the middle of the line we are, and how fast that is changing
    private double lateral(Vec3 p) {
        return (p.x-src.x-0.5)*dz-(p.z-src.z-0.5)*dx;
    }

    private double drift(Vec3 v) {
        return v.x*dz-v.z*dx;
    }

    // how far past the middle of that block we are, along the jump
    private double past(BetterBlockPos block, Vec3 p) {
        return (p.x-block.x-0.5)*dx+(p.z-block.z-0.5)*dz;
    }

    @Override public boolean ownsFall(Vec3 p, Vec3 v) {
        return flight>0 && Math.abs(lateral(p))<0.45 && Math.abs(drift(v))<0.05
                && p.y>=dest.y && p.y<=src.y+1.5 && past(dest,p)<0.8
                && (BucketPour.isWaterSource(ctx.world(), dest) || bucketOnHotbar() && !AltoClefSettings.getInstance().isInteractionPaused());
    }

    private MovementState finish(MovementState state, boolean success) {
        var inv = ctx.player().getInventory();
        if (previousSlot>=0 && inv.getSelectedSlot()==bucketSlot) inv.setSelectedSlot(previousSlot);
        if (TRACE) System.out.println("CADENCE cliff finish="+success+" flight="+flight+" at="+ctx.player().position());
        return state.setStatus(success ? MovementStatus.SUCCESS : MovementStatus.UNREACHABLE);
    }

    @Override protected MovementState updateRunningFall(MovementState state) {
        var player = ctx.player();
        Vec3 p = player.position(), v = player.getDeltaMovement();
        float yaw = (float)Math.toDegrees(Math.atan2(-dx,dz));
        state.setTarget(new MovementState.MovementTarget(new Rotation(yaw,0),false));
        boolean paused = AltoClefSettings.getInstance().isInteractionPaused() || player.isUsingItem()
                || player.containerMenu!=player.inventoryMenu || player.isPassenger() || player.hasInfiniteMaterials();
        if (flight==0) {
            if (!takeOff(state,p,v,yaw,paused)) return state;
        } else if (player.onGround() || player.isInWater()) {
            if (canFetch(paused) && pickUpWater(state)) return state;
            if (!player.onGround() || waitingForRunoff()) return state;
            return finish(state,pickupRequested >= 0 && !BucketPour.isWaterSource(ctx.world(), dest) && bucketOnHotbar() && ctx.playerFeet().equals(dest));
        }
        if (flight++ < release) {
            state.setInput(Input.SPRINT,true).setInput(Input.MOVE_FORWARD,true);
        }
        if (paused || pouredAt != null || p.y-dest.y>4.6 || v.y>=0 || !bucketOnHotbar()) return state;
        return pour(state,p,v);
    }

    // One tick of the runway. True once we jump, otherwise the state already says what to do.
    private boolean takeOff(MovementState state, Vec3 p, Vec3 v, float yaw, boolean paused) {
        var player = ctx.player();
        var keys = ((Baritone) baritone).getInputOverrideHandler();
        double side = lateral(p), drift = drift(v);
        double pastLip = past(src,p)-(RUN-0.5);
        if (paused || keys.sprintLocked() || player.horizontalCollision
                || player.isInWater() || player.isInLava() || player.isCrouching()
                || Math.abs(side)>0.5 || pastLip>0.01 || !bucketOnHotbar()) {
            finish(state,false);
            return false;
        }
        // An ascent can hand off as soon as the feet cross into the runway, before touchdown.
        if (!player.onGround() && pastLip < -1 && p.y >= src.y && p.y <= src.y+1.3
                && v.y <= 0.2 && ++waitForLanding <= 8) return false;
        if (!player.onGround() || p.y!=src.y) {
            finish(state,false);
            return false;
        }
        if (pastLip < -0.30) {
            float turn = (float)Math.toDegrees(Math.atan2(side+2*drift,1.3));
            state.setTarget(new MovementState.MovementTarget(new Rotation(yaw+turn,0),false));
            state.setInput(Input.MOVE_FORWARD,true).setInput(Input.SPRINT,true);
            return false;
        }
        // Never trust a stale cost snapshot at the lip.
        boolean ready = player.isSprinting() && Math.abs(side)<=0.14 && Math.abs(drift)<=0.012
                && !keys.settleActive() && keys.getBlockPlaceHelper().ready()
                && calculateCost(new CalculationContext(baritone))<COST_INF;
        if (ready) release = CliffArc.forDrop(depth).release(depth,pastLip,v.x*dx+v.z*dz);
        if (!ready || release<0) {
            finish(state,false);
            return false;
        }
        if (TRACE) System.out.println("CADENCE cliff launch="+p+" dest="+dest+" release="+release);
        state.setInput(Input.JUMP,true);
        return true;
    }

    private MovementState pour(MovementState state, Vec3 p, Vec3 v) {
        var player = ctx.player();
        Vec3 eye = ctx.playerHead();
        Vec3 floor = new Vec3(dest.x+0.5,dest.y,dest.z+0.5);
        // The camera rotation takes effect on the next sample. Aim from
        // the moving eye and require both live rays to hit the priced top.
        Rotation look = ctx.playerRotations();
        state.setPlacementTarget(RotationUtils.calcRotationFromVec3d(eye.add(v),floor,look));
        Vec3 end = eye.add(RotationUtils.calcLookDirectionFromRotation(look).scale(player.blockInteractionRange()));
        BlockHitResult hit = ctx.world().clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player));
        if (!hitsFloor(hit) || !(ctx.objectMouseOver() instanceof BlockHitResult cursor) || !hitsFloor(cursor)
                || !ctx.world().getBlockState(dest).isAir() || !Baritone.settings().allowWaterBucketFall.value
                || !Baritone.settings().allowPlace.value || !MovementDescend.bucketFloor(ctx.world().getBlockState(dest.below()))
                || !dest.equals(BucketPour.waterGoesTo(ctx.world(),dest.below(),Direction.UP))
                || new CalculationContext(baritone).isPlaceProtected(dest.x,dest.y,dest.z)) return state;
        var inv = player.getInventory();
        bucketSlot = inv.findSlotMatchingItem(new ItemStack(Items.WATER_BUCKET));
        if (!Inventory.isHotbarSlot(bucketSlot)) return state;
        previousSlot = inv.getSelectedSlot();
        inv.setSelectedSlot(bucketSlot);
        pouredAt = dest;
        if (TRACE) System.out.println("CADENCE cliff pour="+p+" hit="+hit.getBlockPos());
        return state.setInput(Input.CLICK_RIGHT,true);
    }

    private boolean hitsFloor(BlockHitResult hit) {
        return hit.getType()==HitResult.Type.BLOCK && hit.getDirection()==Direction.UP && hit.getBlockPos().equals(dest.below());
    }
}
