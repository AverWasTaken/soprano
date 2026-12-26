package baritone.pathing.neural;

import baritone.api.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Check the real player's kit, supports and route independently of the movement controller. */
final class CourseInteraction {
    static final String HEADER = "\tinteractions\tslot\tcobble\tfull_buckets\tempty_buckets"
            + "\tstep_block\ton_step\twater_source\tswimming\tsprint_swim"
            + "\tstack_place\tstack_ground\tstack_lip\tstair_start\tstair_forward"
            + "\tlink_forward\tlink_dry\tlink_place\tlink_land\tlink_cross\tlink_fault\tsource_air";
    static final String BLANK = HEADER.replaceAll("[^\\t]", "");
    private final Map<Settings.Setting<Boolean>, Boolean> previous = new HashMap<>();
    private final BlockPos nearWall, source;
    private BlockPos step;
    private final int startingBlocks;
    private final boolean conserve;
    private final int forward;
    private final BlockPos base;
    private final int required;
    private final RunningStairs stairs;
    private final Links links;
    private final boolean turnAtLip;
    private final double approachCheck;
    private int height, landed, support = -1, flightFrom = -1;
    private boolean invalidStack, reachedLip, spent;
    private boolean usedStep, clearedStep, poured, emptied, recovered, swam, clearedWater;
    private int cobble, full;
    private boolean placed, water;
    private Boolean firstPlacementGrounded;
    String sample;

    CourseInteraction(Course course, Settings s, boolean enabled, LocalPlayer p) {
        forward = course.forward();
        nearWall = course.needsStep() ? course.start.offset(0,0,(course.firstWall()-1)*forward) : null;
        int beyond = course == Course.BUCKETLIP ? 0 : 10;
        source = course == Course.LINKWATER ? course.start.offset(0,5,27)
                : course.hasBucket() ? course.goal.offset(0,-1,-(beyond+1)*forward) : null;
        conserve = course == Course.SCARCE4;
        required = course.stackSize();
        startingBlocks = course.startingBlocks();
        base = course.start.offset(0,0,(course.firstWall()-1)*forward);
        turnAtLip = course == Course.STAIRBEND || course == Course.SHORTBEND || course == Course.VAULTBEND;
        approachCheck = course == Course.STAIRREST ? -9 : -11;
        stairs = course.runningStairs() ? new RunningStairs(course) : null;
        links = course.links() ? new Links(course) : null;
        for (var option : List.of(s.allowParkourAscend, s.allowParkourPlace, s.allowSwimming,
                s.sprintInWater, s.allowWaterBucketFall, s.cadenceInteractions)) {
            previous.put(option, option.value);
            option.value = true;
        }
        s.cadenceInteractions.value = enabled;
        if (course.links()) {
            s.allowParkour.value = false;
            s.allowParkourPlace.value = false;
            s.allowSwimming.value = course.hasBucket();
        }
        p.getInventory().setSelectedSlot(0);
    }

    void restore() {
        previous.forEach((option, value) -> option.value = value);
    }

    void observe(Minecraft mc, LocalPlayer p, Settings s, int tick, boolean jump) {
        if (mc.gameMode.getPlayerMode() != GameType.SURVIVAL) {
            throw new IllegalStateException("Interaction course requires Survival");
        }
        int empty = 0;
        cobble = full = 0;
        var inventory = p.getInventory();
        for (int i=0; i<inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (stack.is(Items.COBBLESTONE)) cobble += stack.getCount();
            if (stack.is(Items.WATER_BUCKET)) full += stack.getCount();
            if (stack.is(Items.BUCKET)) empty += stack.getCount();
        }
        if (step == null && nearWall != null) {
            for (int i = 0; i < 4; i++) {
                BlockPos candidate = nearWall.offset(0,0,-i*forward);
                if (mc.level.getBlockState(candidate).is(Blocks.COBBLESTONE)) {
                    step = candidate;
                    break;
                }
            }
        }
        placed = step != null && mc.level.getBlockState(step).is(Blocks.COBBLESTONE);
        // Stock MovementAscend can build and use the same step while standing.
        if (placed && firstPlacementGrounded == null) firstPlacementGrounded = p.onGround();
        water = source != null && mc.level.getFluidState(source).isSourceOfType(Fluids.WATER);
        String added = stairs != null ? stairs.observe(mc, p, tick, jump)
                : required == 0 ? "" : observeStack(mc, p, jump);
        spent |= required > 0 && cobble != startingBlocks;
        if (tick == 0 && (placed || height != 0 || invalidStack || water || empty != 0 || cobble != startingBlocks
                || full != (source == null ? 0 : 1))) {
            throw new IllegalStateException("Stale interaction arena or kit");
        }
        boolean onStep = placed && p.onGround() && Math.abs(p.getY()-step.getY()-1) < .01
                && Math.abs(p.getX()-step.getX()-.5) < .8 && Math.abs(p.getZ()-step.getZ()-.5) < .8;
        boolean sprintSwim = p.isInWater() && p.isSwimming() && p.isSprinting();
        usedStep |= onStep;
        clearedStep |= usedStep && crossed(p,nearWall,2);
        poured |= water;
        emptied |= empty == 1 && full == 0;
        recovered |= poured && emptied && !water && full == 1 && empty == 0;
        swam |= poured && sprintSwim && Math.abs(p.getX()-source.getX()-.5) < 1.5
                && Math.abs(p.getZ()-source.getZ()-.5) < 2;
        clearedWater |= swam && crossed(p,source,1);
        sample = "\t" + s.cadenceInteractions.value + "\t" + inventory.getSelectedSlot()
                + "\t" + cobble + "\t" + full + "\t" + empty
                + "\t" + (placed ? step.toShortString() : "") + "\t" + onStep
                + "\t" + (water ? source.toShortString() : "") + "\t" + p.isSwimming() + "\t" + sprintSwim
                + (required == 0 && stairs == null ? "\t\t\t" : "\t" + added + "\t" + support + "\t" + reachedLip)
                + (stairs == null ? "\t\t" : "\t" + stairs.startTick + "\t" + stairs.advance)
                + (links == null ? "\t\t\t\t\t\t\t" : links.observe(mc,p,tick,jump,empty));
    }

    // Each dry flight must end on the support built during that flight, or on
    // the next stone lip. Observe the world independently of the chosen path.
    private final class Links {
        private final Course course;
        private final int middle, last, floor, cost;
        private final Map<BlockPos,Integer> placements = new HashMap<>();
        private double lastZ;
        private int jumps, from, rise, crosses;
        private boolean flying, sourceAir;
        private String fault = "";

        Links(Course course) {
            this.course = course;
            last = course.goal.getZ()-10;
            middle = last-(course.hasBucket() ? 10 : 7);
            floor = course == Course.LINKHILL ? 283 : 282;
            cost = course.hasBucket() ? 2 : course == Course.LINKROCK ? 3 : 5;
            lastZ = course.start.getZ()+.5;
        }

        private void fail(String reason, int tick) {
            if (fault.isEmpty()) fault = reason + "@" + tick;
        }

        String observe(Minecraft mc, LocalPlayer p, int tick, boolean jump, int empty) {
            double z = p.getZ(), dz = z-lastZ;
            lastZ = z;
            boolean aligned = Math.abs(p.getX()-312.5)<.8;
            boolean waterZone = source != null && z >= middle-5 && z < middle+1.5;
            boolean dry = z >= 307.25 && z < last+2 && !waterZone;
            if (dry && (p.horizontalCollision || !p.isSprinting() || dz < .18)) {
                fail(p.horizontalCollision ? "contact" : !p.isSprinting() ? "sprint" : "slow",tick);
            }
            if (jump) {
                flying = true;
                jumps++;
                from = rise;
            }
            String added = "";
            for (int face : new int[]{318,middle,last}) {
                boolean stairs = face == middle;
                if (stairs && source != null) continue;
                int y = stairs ? floor : face == 318 ? 280 : course.goal.getY()-2;
                for (int d = stairs ? 8 : 4; d >= 2; d--) {
                    for (int h = 0; h <= (stairs && d <= 4 ? 1 : 0); h++) {
                        BlockPos pos = new BlockPos(312,y+h,face-d);
                        var state = mc.level.getBlockState(pos);
                        if (course == Course.LINKROCK && stairs && h == 0 && (d == 7 || d == 4)) {
                            if (!state.is(Blocks.STONE)) fail("missing_rock",tick);
                        } else if (!state.is(Blocks.COBBLESTONE)) {
                            if (placements.containsKey(pos)) fail("lost_block",tick);
                        } else if (placements.putIfAbsent(pos,jumps) == null) {
                            if (!added.isEmpty() || !flying || p.onGround() || from != y-280+(stairs && d<=4 ? 1 : 0))
                                fail("wrong_flight",tick);
                            added = pos.toShortString();
                        }
                    }
                }
            }
            String land = "", cross = "";
            if (source != null) {
                sourceAir = mc.level.getBlockState(source).isAir();
                if (tick == 0 && !sourceAir) throw new IllegalStateException("Stale link water cell");
                // Feet can touch the plateau before the center crosses Z 334.
                // Still require the center crossing separately in result().
                if (rise == 2 && swam && aligned && z >= middle-.3 && p.getY() >= 285.99) rise = 6;
            }
            if (p.onGround()) {
                int level = (int)Math.round(p.getY())-280;
                if (level != rise) {
                    land = Integer.toString(level);
                    if (!aligned || !flying || level != rise+1 || from != rise) fail("wrong_hop",tick);
                    int face = level == 2 ? 318 : course == Course.LINKHILL && level == 3 ? 321
                            : level == floor-280+3 && source == null ? middle
                            : level == course.goal.getY()-280 ? last : 0;
                    if (face != 0) {
                        if (z < face-.3 || z > face+3) fail("missed_lip",tick);
                    } else if (course == Course.LINKROCK && level == 3) {
                        if (Math.abs(z-321.5)>=.8) fail("missed_rock",tick);
                    } else {
                        boolean supported = false;
                        for (var entry : placements.entrySet()) {
                            BlockPos pos = entry.getKey();
                            if (pos.getY() != level+279 || entry.getValue() != jumps
                                    || Math.abs(z-pos.getZ()-.5)>=.8) continue;
                            if (level == floor-280+2 && source == null) {
                                if (course == Course.LINKROCK ? pos.getZ()!=324
                                        : placements.getOrDefault(pos.below(),-1)!=jumps) continue;
                            }
                            supported = true;
                        }
                        if (!supported) fail("missed_support",tick);
                    }
                    rise = level;
                }
                flying = false;
            }
            if (crosses < 3) {
                int face = crosses == 0 ? 318 : crosses == 1 ? middle : last;
                int top = crosses == 0 ? 282 : course.goal.getY()-(crosses == 1 ? 2 : 0);
                if (z >= face) {
                    if (!aligned || p.getY()<top-.01) fail("bypass",tick);
                    cross = Integer.toString(face);
                    crosses++;
                }
            }
            if (cobble < startingBlocks-cost || empty+full > (source == null ? 0 : 1)) fail("kit",tick);
            return "\t"+dz+"\t"+dry+"\t"+added+"\t"+land+"\t"+cross+"\t"+fault+"\t"+sourceAir;
        }

        String result() {
            if (!fault.isEmpty()) return fault.split("@")[0];
            if (source != null) {
                if (!swam || !clearedWater) return "missed_swim";
                if (!recovered || !sourceAir || full != 1) return "missed_pickup";
            }
            if (crosses != 3 || rise != course.goal.getY()-280) return "missed_link";
            return placements.size() == cost && cobble == startingBlocks-cost ? "success" : "link_kit";
        }
    }

    private final class RunningStairs {
        private final Course course;
        private final int riseToLip, cost, minFirst, maxFirst;
        private final boolean shortApproach;
        private int placements;
        private final BlockPos rock;
        private BlockPos wall = base.offset(0,0,forward);
        private BlockPos single, lower, upper;
        private int startTick, landTick;
        private double lastZ;
        private String advance = "";
        private boolean lostSpeed, cleared, slowedOnApproach;

        RunningStairs(Course course) {
            this.course = course;
            riseToLip = course.goal.getY()-course.start.getY();
            shortApproach = course.freerun() || course.shelves();
            cost = switch (course) {
                case STUMP, STUMP4, TERRACE -> 1;
                case SHELFRUN -> 2;
                case HILLSIDE -> 0;
                default -> riseToLip == 2 ? 1 : 3 - (course.stoneStep() ? 1 : 0) - (course.stoneBase() ? 1 : 0);
            };
            boolean shortened = course == Course.SHORT8 || course == Course.SHORT9;
            minFirst = course == Course.STUMP4 ? 7 : course == Course.STUMP ? 6 : riseToLip == 2 ? 2 : shortened ? 4 : 5;
            maxFirst = riseToLip == 2 ? 4 : shortened || course == Course.STUMP || course == Course.STUMP4 ? 7 : 8;
            int firstStone = course == Course.SHORTROCK || course == Course.ROCK9 ? 3 : 5;
            rock = course.shelfHeight(6) == 1 ? wall.offset(0,0,-6)
                    : course.stoneStep() ? course.start.offset(0,0,firstStone) : null;
            if (course.shelfHeight(3) == 2) upper = wall.offset(0,1,-3);
            if (course == Course.STUMP4) upper = wall.offset(0,1,-4);
            if (course.stoneBase()) lower = course.start.offset(0,0,firstStone+3);
        }

        String observe(Minecraft mc, LocalPlayer p, int tick, boolean jump) {
            double dz = (p.getZ()-lastZ)*forward;
            lastZ = p.getZ();
            // Include the transition out of the ordinary Cadence driver. Give
            // the player the first half block to accelerate from the spawn.
            double pastFace = (p.getZ()-wall.getZ()-.5)*forward + .5;
            if (rock != null && !mc.level.getBlockState(rock).is(Blocks.STONE)
                    || course.stoneBase() && !mc.level.getBlockState(lower).is(Blocks.STONE)) invalidStack = true;
            // Short runs can launch almost immediately. Ignore initial acceleration
            // until the player has travelled three quarters of a block.
            boolean cruising = tick > 1 && p.getZ() >= course.start.getZ()+1.25;
            if (shortApproach && !cleared) {
                slowedOnApproach |= p.horizontalCollision || cruising && (!p.isSprinting() || dz < .18);
            } else if (!shortApproach && !turnAtLip && single==null && pastFace>=approachCheck && pastFace<=-8 && tick>1)
                slowedOnApproach |= !p.isSprinting() || dz<.18 || p.horizontalCollision;
            // A long approach can have earlier, unrelated runway jumps.
            // A sprint jump along the partition runs across X before
            // the player has turned onto this runway.
            if (jump && single == null && support == 0 && (!turnAtLip || dz>=.18)) {
                // On a sideways goal A* chooses which lane to climb. Freeze
                // that lane at takeoff and check both real supports in it.
                if (turnAtLip) wall = new BlockPos(p.blockPosition().getX(),wall.getY(),wall.getZ());
                startTick = tick;
                lostSpeed = false;
                if (rock != null) single = rock;
            }
            if (jump) flightFrom = support;
            if (landed > 0 && landed < riseToLip && tick == landTick+1 && !jump) invalidStack = true;
            advance = "";
            if ((startTick != 0 || shortApproach && cruising) && !cleared) {
                advance = Double.toString(dz);
                lostSpeed |= slowedOnApproach || (!shortApproach || cruising) && dz < .18
                        || p.horizontalCollision || !p.isSprinting();
                int inset = course == Course.SHORTBEND || course == Course.VAULTBEND ? 1 : 0;
                cleared = (turnAtLip ? pastFace>=inset && pastFace<inset+1 : pastFace>=2)
                        && (reachedLip || landed==riseToLip-1 && p.onGround());
            }

            String added = "";
            for (int distance = course.shelves() ? 10 : 8; distance >= (course.shelves() ? 1 : 2); distance--) {
                BlockPos pos = wall.offset(0,0,-distance*forward);
                for (int y = 0; y <= 1; y++) {
                    BlockPos block = pos.offset(0,y,0);
                    if (y < course.shelfHeight(distance)) {
                        if (!mc.level.getBlockState(block).is(course == Course.STUMP || course == Course.STUMP4 ? Blocks.OAK_LOG : Blocks.STONE))
                            invalidStack = true;
                        continue;
                    }
                    if (block.equals(rock) || course.stoneBase() && block.equals(lower)) continue;
                    boolean known = block.equals(single) || block.equals(lower) || block.equals(upper);
                    if (!mc.level.getBlockState(block).is(Blocks.COBBLESTONE)) {
                        if (known) invalidStack = true;
                        continue;
                    }
                    if (known) continue;
                    // Each click must become visible in a distinct airborne sample.
                    if (!added.isEmpty() || p.onGround() || flightFrom != landed) invalidStack = true;
                    added = block.toShortString();
                    placements++;
                    if (landed == 0 && single == null && y == 0 && distance >= minFirst && distance <= maxFirst
                            && (!course.stoneBase() || lower.getZ()-block.getZ() >= 2)) {
                        single = block;
                    } else if (course.shelves()) {
                        if (landed == 1 && upper == null && y == 1 && course.shelfHeight(distance) == 1
                                && (course == Course.SHELFRUN || course == Course.TERRACE && distance == 3)
                                && block.getZ()-single.getZ() >= 2) upper = block;
                        else invalidStack = true;
                    } else if (riseToLip == 3 && landed == 1 && lower == null && y == 0 && distance <= 4
                            && (block.getZ()-single.getZ())*forward >= 2) {
                        lower = block;
                    } else if (landed == 1 && upper == null && y == 1 && pos.equals(lower)) {
                        upper = block;
                    } else invalidStack = true;
                }
            }
            support = -1;
            if (p.onGround()) {
                double rise = p.getY()-base.getY();
                if (single == null && Math.abs(rise) < .01) {
                    if (shortApproach && startTick != 0) invalidStack = true;
                    support = 0;
                    startTick = 0;
                }
                if (single != null && landed < riseToLip) {
                    BlockPos target = landed == 0 ? single : upper;
                    boolean over = landed == riseToLip-1 ? pastFace > -.3
                            : target != null && Math.abs(p.getZ()-target.getZ()-.5) < .8;
                    // A continuous ledge can catch the player beyond its first cell.
                    if (course.shelves() && landed < 2 && target != null && (target == rock || course == Course.HILLSIDE)) {
                        for (int gap = 1; gap <= 6; gap++) {
                            if (course.shelfHeight(gap) == landed+1 && Math.abs(pastFace+gap-.5) < .8) over = true;
                        }
                    }
                    if (flightFrom == landed && over && Math.abs(rise-landed-1) < .01
                            && Math.abs(p.getX()-wall.getX()-.5) < .8) {
                        support = ++landed;
                        landTick = tick;
                        reachedLip = landed == riseToLip;
                    } else invalidStack = true;
                }
                flightFrom = -1;
            }
            return added;
        }
    }

    private String observeStack(Minecraft mc, LocalPlayer p, boolean jump) {
        if (jump) flightFrom = support;
        boolean aligned = p.blockPosition().getX() == base.getX() && p.blockPosition().getZ() == base.getZ();
        String added = "";
        for (int i = 0; i < required; i++) {
            BlockPos block = base.offset(0,i,0);
            if (!mc.level.getBlockState(block).is(Blocks.COBBLESTONE)) {
                if (i < height) invalidStack = true;
            } else if (i >= height) {
                added = block.toShortString();
                if (i != height || i != landed || flightFrom != i || p.onGround()
                        || !aligned || p.getY() < block.getY()+1-.01) invalidStack = true;
                height = i+1;
            }
        }
        support = -1;
        if (p.onGround()) {
            // Level zero allows a running jump from anywhere on the approach.
            if ((height == 0 || aligned) && Math.abs(p.getY()-base.getY()-height) < .01) {
                support = height;
                if (height == landed+1 && flightFrom == landed) landed++;
            }
            // Feet can land on the plateau before the player's center clears the face.
            if (landed == required && flightFrom == required
                    && Math.abs(p.getY()-base.getY()-required-1) < .01
                    && p.getBoundingBox().maxZ > base.getZ()+1 && p.getZ() < base.getZ()+3
                    && Math.abs(p.getX()-base.getX()-.5) < 1.5) reachedLip = true;
            flightFrom = -1;
        }
        return added;
    }

    // Require crossing the lip here. Pouring or placing and then taking the side stairs fails.
    private boolean crossed(LocalPlayer p, BlockPos block, int height) {
        double z = (p.getZ()-block.getZ()-.5)*forward;
        return z >= .5 && z < 2.5 && Math.abs(p.getX()-block.getX()-.5) < 1.5
                && p.getY() >= block.getY()+height-.01;
    }

    String stopped(LocalPlayer p) {
        if (!swam || clearedWater) return "missed_stop";
        if (!recovered || water || full != 1) return "missed_pickup";
        return p.getInventory().getSelectedSlot() == 0 ? "success" : "missed_slot";
    }

    String result() {
        if (links != null) return links.result();
        if (stairs != null) {
            if (stairs.course.shelves() && stairs.placements != stairs.cost) return "missed_stack";
            if (invalidStack || landed < stairs.riseToLip-1 || cobble != startingBlocks-stairs.cost) return "missed_stack";
            if (!reachedLip || !stairs.cleared) return "missed_lip";
            return stairs.lostSpeed ? "lost_sprint" : "success";
        }
        if (required > 0) {
            if (source != null && (poured || emptied)) {
                if (spent || height != 0) return "mixed_routes";
            } else {
                if (conserve) return "wasted_blocks";
                if (invalidStack || landed != required || cobble != startingBlocks-required) return "missed_stack";
                if (source != null && full != 1) return "missed_pickup";
                return reachedLip ? "success" : "missed_lip";
            }
        }
        if (Boolean.TRUE.equals(firstPlacementGrounded)) return "ground_step";
        if (nearWall != null && (!placed || cobble != startingBlocks-1 || !clearedStep)) return "missed_step";
        if (source != null) {
            if (!poured || !emptied) return "missed_pour";
            if (!recovered || water || full != 1) return "missed_pickup";
            if (!swam) return "no_sprint_swim";
            if (!clearedWater) return "water_bypass";
        }
        return "success";
    }
}
