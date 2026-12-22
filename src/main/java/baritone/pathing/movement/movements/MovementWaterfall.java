/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.movement.movements;

import baritone.Baritone;
import baritone.api.pathing.movement.MovementStatus;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.VecUtils;
import baritone.api.utils.input.Input;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.MovementState;
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.WaterExit;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** Follow an existing stream from its shallow runoff to a supported exit. */
public final class MovementWaterfall extends Movement {
    private static final BetterBlockPos[] EMPTY = new BetterBlockPos[0];
    private static final boolean TRACE = Boolean.getBoolean("soprano.cadence.trace");
    // A source over air can spill one cell sideways before spreading seven
    // more on the ground. Include the first dry cell in the approach.
    private static final int MAX_RUN = 9;
    // Budget seven submerged ticks per block plus entry and an air reserve.
    private static final int MAX_RISE = 24;
    private final int dx, dz, run;
    private boolean ascending;
    private int stroke = -1, strokeTicks;
    private boolean decided;

    private static final class StreamPolicy {
        static final CadenceModel MODEL = load();

        private static CadenceModel load() {
            try (var file = StreamPolicy.class.getResourceAsStream("/assets/soprano/cadence/Cadence-3-Stream.bin")) {
                return CadenceModel.readWaterExit(file);
            } catch (IOException ex) {
                System.err.println("Cadence using full waterfall stroke: " + ex.getMessage());
                return null;
            }
        }
    }

    public MovementWaterfall(CalculationContext context, BetterBlockPos src, BetterBlockPos dest) {
        super(context.getBaritone(), src, dest, EMPTY);
        dx = Integer.signum(dest.x - src.x);
        dz = Integer.signum(dest.z - src.z);
        run = Math.abs(dest.x - src.x) + Math.abs(dest.z - src.z) - 1;
    }

    private static boolean known(CalculationContext c, int x, int z) {
        return c.worldBorder.entirelyContains(x,z) && c.bsi.worldContainsLoadedChunk(x,z);
    }

    private static boolean solid(CalculationContext c, int x, int y, int z) {
        BlockState block = c.get(x,y,z);
        return !block.isAir() && !block.is(Blocks.MAGMA_BLOCK) && !block.is(Blocks.SLIME_BLOCK)
                && !MovementHelper.avoidWalkingInto(block)
                && !Baritone.settings().blocksToAvoid.value.contains(block.getBlock())
                && MovementHelper.isBlockNormalCube(block) && MovementHelper.canWalkOn(c,x,y,z,block);
    }

    private static boolean falling(BlockState block) {
        return block.is(Blocks.WATER) && block.getValue(LiquidBlock.LEVEL) >= 8;
    }

    private static boolean open(CalculationContext c, int x, int y, int z) {
        BlockState s=c.get(x,y,z);
        if (c.altoAvoidsWalkThrough(x,y,z)) return false;
        return s.isAir() || (s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN)
                || s.is(Blocks.LEAF_LITTER) || s.is(Blocks.DANDELION) || s.is(Blocks.POPPY)
                || s.is(Blocks.OXEYE_DAISY) || s.is(Blocks.CORNFLOWER))
                && !s.is(Blocks.WITHER_ROSE) && !Baritone.settings().blocksToAvoid.value.contains(s.getBlock())
                && MovementHelper.canWalkThrough(c,x,y,z,s);
    }

    private static boolean landing(CalculationContext c, int x, int y, int z) {
        BlockState feet = c.get(x,y,z);
        return (open(c,x,y,z) || feet.is(Blocks.WATER) && !falling(feet))
                && !c.altoAvoidsWalkThrough(x,y,z) && open(c,x,y+1,z) && open(c,x,y+2,z);
    }

    // Keep the current out of the ordinary traverse and ford rules. Only
    // enter it if the full swim, wall and landing are already present.
    public static void price(CalculationContext c, int x, int y, int z, int dx, int dz, MutableMoveResult out) {
        if (!c.cadenceWaterfall || Math.abs(dx) + Math.abs(dz) != 1 || y <= c.minY
                || !c.get(x+dx,y,z+dz).is(Blocks.WATER) && !c.get(x,y,z).is(Blocks.WATER)) return;
        int run = 0;
        while (c.get(x+dx,y,z+dz).is(Blocks.WATER)) {
            if (++run > MAX_RUN || !known(c,x,z) || !solid(c,x,y-1,z) || c.altoAvoidsWalkThrough(x,y,z)) return;
            BlockState feet = c.get(x,y,z);
            if (!feet.is(Blocks.WATER) && !feet.isAir()) return;
            // The source sometimes feeds a second falling column one
            // cell before the wall. All other approach cells need air.
            if (falling(c.get(x,y+1,z))) {
                if (!feet.is(Blocks.WATER) || c.get(x+2*dx,y,z+2*dz).is(Blocks.WATER)) return;
            } else if (falling(feet) || !open(c,x,y+1,z) || !open(c,x,y+2,z)) return;
            x += dx;
            z += dz;
        }
        int wallX = x+dx, wallZ = z+dz;
        BlockState base = c.get(x,y,z);
        if (TRACE && run > 0 && base.is(Blocks.WATER) && c.get(x,y+1,z).is(Blocks.WATER)) {
            System.out.println("CADENCE waterfall probe x=" + x + " y=" + y + " z=" + z
                    + " run=" + run + " base=" + base + " head=" + c.get(x,y+1,z));
        }
        // Flow may already have turned horizontal on the bed. Demand
        // falling water overhead in that case, so a pool never qualifies.
        if (!known(c,x,z) || !known(c,wallX,wallZ)
                || !base.is(Blocks.WATER) || !falling(base) && !falling(c.get(x,y+1,z))
                || !(run == 0 && falling(c.get(x,y-1,z))) && !solid(c,x,y-1,z)) return;

        int top = y;
        while (solid(c,wallX,top,wallZ)) {
            if (top-y >= MAX_RISE || top+3 > c.maxY || c.altoAvoidsWalkThrough(x,top,z)) return;
            BlockState stream = c.get(x,top,z);
            if (!stream.is(Blocks.WATER) || top > y+1 && !falling(c.get(x,top-1,z))) return;
            top++;
        }
        // The source may sit beside the top block or level with the exit.
        // A natural stream can also run over the lip onto the face.
        BlockState crest = c.get(x,top,z);
        // Falling cells linger while a removed source drains. The last
        // water at the crest must still have a source or horizontal feed.
        if (top-y < 2 || !open(c,x,top,z) && !crest.is(Blocks.WATER)
                || falling(!crest.is(Blocks.WATER) ? c.get(x,top-1,z) : crest)
                || c.altoAvoidsWalkThrough(x,top,z) || !open(c,x,top+1,z) || !open(c,x,top+2,z)
                || !landing(c,wallX,top,wallZ)
                || !known(c,wallX+dx,wallZ+dz) || !solid(c,wallX+dx,top-1,wallZ+dz)
                || !landing(c,wallX+dx,top,wallZ+dz)) return;

        out.x = wallX;
        out.y = top;
        out.z = wallZ;
        // Sprint into the shallow end, then swim. The upward stroke
        // carries about 0.24 blocks/tick once pressed against the face.
        out.cost = 6 + 5 * run + 4.25 * (top-y);
        if (TRACE) System.out.println("CADENCE waterfall offer x=" + wallX + " y=" + top + " z=" + wallZ
                + " run=" + run + " cost=" + out.cost);
    }

    @Override
    public double calculateCost(CalculationContext c) {
        MutableMoveResult out = new MutableMoveResult();
        price(c,src.x,src.y,src.z,dx,dz,out);
        return out.x == dest.x && out.y == dest.y && out.z == dest.z ? out.cost : COST_INF;
    }

    @Override
    protected Set<BetterBlockPos> calculateValidPositions() {
        Set<BetterBlockPos> positions = new HashSet<>();
        for (int i = 0; i <= run; i++) {
            BetterBlockPos cell = new BetterBlockPos(src.x+i*dx,src.y,src.z+i*dz);
            positions.add(cell);
            positions.add(cell.above());
        }
        for (int y = src.y; y <= dest.y+1; y++) {
            positions.add(new BetterBlockPos(dest.x-dx,y,dest.z-dz));
        }
        positions.add(dest);
        positions.add(dest.above());
        return positions;
    }

    @Override
    protected boolean controlsSwimming() {
        return true;
    }

    @Override
    protected boolean safeToCancel(MovementState state) {
        // Feet cross a Y goal before we have actually cleared the lip.
        return !ascending || state.getStatus().isComplete();
    }

    @Override
    public void reset() {
        super.reset();
        ascending = false;
        stroke = -1;
        strokeTicks = 0;
        decided = false;
    }

    private boolean waterLevel(BlockPos pos, int level) {
        BlockState block = ctx.world().getBlockState(pos);
        return block.is(Blocks.WATER) && block.getValue(LiquidBlock.LEVEL) == level;
    }

    // Match the current used by WaterExit. A higher source, a stream over
    // the lip, or a channel with different side flow keeps its old controls.
    private boolean dryExit(BetterBlockPos exit) {
        BlockPos source = dest.offset(-dx, -1, -dz);
        return ctx.world().getBlockState(dest).isAir() && ctx.world().getBlockState(exit).isAir()
                && ctx.world().getBlockState(dest.below()).getBlock().getFriction() == 0.6f
                && ctx.world().getBlockState(exit.below()).getBlock().getFriction() == 0.6f
                && ctx.world().getBlockState(source.above()).isAir()
                && waterLevel(source, 0) && falling(ctx.world().getBlockState(source.below()))
                && waterLevel(source.offset(-dx, 0, -dz), 1)
                && waterLevel(source.offset(-dz, 0, dx), 1) && waterLevel(source.offset(dz, 0, -dx), 1);
    }

    private int streamStroke(LocalPlayer p, double depth, double pastLip, boolean straight, BetterBlockPos exit) {
        if (decided ? stroke < 0 : depth < 0.8 || depth > 1.6) return -1;
        var motion = p.getDeltaMovement();
        double side = (p.getX() - dest.x - 0.5) * dz - (p.getZ() - dest.z - 0.5) * dx;
        if (!straight || Math.abs(side) > 0.08 || Math.abs(motion.x * dz - motion.z * dx) > 0.01
                || Math.abs(p.getAttributeValue(Attributes.GRAVITY) - 0.08) > 1e-6 || p.getBbWidth() != 0.6f
                || p.getAttributeValue(Attributes.WATER_MOVEMENT_EFFICIENCY) != 0
                || p.hasEffect(MobEffects.DOLPHINS_GRACE) || p.hasEffect(MobEffects.SLOW_FALLING)
                || !dryExit(exit) || strokeTicks >= 20
                || depth > 0 && (!p.isSwimming() || !p.isInWater()
                        || !WaterExit.atWall(pastLip, motion.x * dx + motion.z * dz, motion.y, strokeTicks))) {
            stroke = -1;
            return stroke;
        }
        if (!decided) {
            decided = true;
            if (StreamPolicy.MODEL != null) {
                stroke = new WaterExit().chooseStream(StreamPolicy.MODEL.new Session(), depth, motion.y);
            }
            if (TRACE) System.out.println("CADENCE waterfall stroke=" + stroke + " depth=" + depth + " vy=" + motion.y);
        }
        strokeTicks++;
        return stroke;
    }

    @Override
    public MovementState updateState(MovementState state) {
        super.updateState(state);
        if (state.getStatus() != MovementStatus.RUNNING) return state;
        LocalPlayer player = ctx.player();
        BetterBlockPos feet = ctx.playerFeet();
        if (player.onGround() && (feet.equals(dest) || feet.equals(dest.offset(dx,0,dz)))) {
            return state.setStatus(MovementStatus.SUCCESS);
        }
        if (player.isInLava() || player.isUsingItem() || player.hasEffect(MobEffects.LEVITATION)
                || ((Baritone) baritone).getInputOverrideHandler().sprintLocked()
                || calculateCost(new CalculationContext(baritone)) >= COST_INF) {
            return state.setStatus(MovementStatus.UNREACHABLE);
        }

        double depth = dest.y - player.getY();
        // Don't commit a new submerged retry that can't reach the surface
        // with air to spare. Release it to the normal drowning response.
        if (!ascending && player.isUnderWater() && player.getAirSupply()<30+7*depth)
            return state.setStatus(MovementStatus.UNREACHABLE);
        double pastLip = (player.getX()-dest.x-0.5)*dx + (player.getZ()-dest.z-0.5)*dz + 0.5;
        boolean climbing = pastLip >= -1.1 && depth > 0;
        // Stand up in the shallows to refill before entering. Once in
        // the column the fastest route back to air is straight up.
        boolean refill = !ascending && pastLip < -1 && player.getAirSupply() < 100 + 7 * (dest.y-src.y)
                && !ctx.world().getBlockState(feet.above()).is(Blocks.WATER);
        if (player.isInWater() && pastLip >= -2 && !refill) ascending = true;
        // A stream over the lip pushes us backwards. If the route keeps
        // going straight, aim through the first wet cell. Braking at its
        // center can wash us back into the column on the very next jump.
        BetterBlockPos exit = new BetterBlockPos(dest.x+dx,dest.y,dest.z+dz);
        var executor = baritone.getPathingBehavior().getCurrent();
        int next = executor == null ? -1 : executor.getPosition()+1;
        boolean straight = next>=0 && next<executor.getPath().movements().size()
                && executor.getPath().movements().get(next).getDest().equals(exit);
        int action = streamStroke(player, depth, pastLip, straight && !refill, exit);
        boolean through = depth <= 0 && straight && (action >= 0 || ctx.world().getBlockState(dest).is(Blocks.WATER));
        boolean sprint = (depth > 0 || through && pastLip < .7) && !refill;
        if (TRACE) System.out.println("CADENCE waterfall at=" + player.position() + " climbing=" + climbing
                + " sprint=" + sprint + " swimming=" + player.isSwimming() + " air=" + player.getAirSupply());
        if (player.isInWater()) player.setSprinting(sprint);
        var aim = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), VecUtils.getBlockPosCenter(through ? exit : dest), ctx.playerRotations());
        state.setTarget(new MovementState.MovementTarget(aim.withPitch(climbing ? WaterExit.pitch(action, depth) : 0),false));
        state.setInput(Input.SPRINT,sprint);
        state.setInput(Input.MOVE_FORWARD,!refill && pastLip < (through ? 1.1 : .25));
        state.setInput(Input.JUMP,player.isInWater() && WaterExit.jump(action, depth));
        return state;
    }
}
