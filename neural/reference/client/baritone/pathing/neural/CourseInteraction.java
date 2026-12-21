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
            + "\tstep_block\ton_step\twater_source\tswimming\tsprint_swim";
    private final Map<Settings.Setting<Boolean>, Boolean> previous = new HashMap<>();
    private final BlockPos step, source;
    private final int forward;
    private boolean usedStep, clearedStep, poured, emptied, recovered, swam, clearedWater;
    private int cobble, full;
    private boolean placed, water;
    private Boolean firstPlacementGrounded;
    String sample;

    CourseInteraction(Course course, Settings s, boolean enabled, LocalPlayer p) {
        forward = course.forward();
        step = course.needsStep() ? course.start.offset(0,0,11*forward) : null;
        source = course == Course.STEPPLACE ? null : course.goal.offset(0,-1,-11*forward);
        for (var option : List.of(s.allowParkourAscend, s.allowParkourPlace, s.allowSwimming,
                s.sprintInWater, s.allowWaterBucketFall, s.cadenceInteractions)) {
            previous.put(option, option.value);
            option.value = true;
        }
        s.cadenceInteractions.value = enabled;
        p.getInventory().setSelectedSlot(0);
    }

    void restore() {
        previous.forEach((option, value) -> option.value = value);
    }

    void observe(Minecraft mc, LocalPlayer p, Settings s, int tick) {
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
        placed = step != null && mc.level.getBlockState(step).is(Blocks.COBBLESTONE);
        // Stock MovementAscend can build and use the same step while standing.
        if (placed && firstPlacementGrounded == null) firstPlacementGrounded = p.onGround();
        water = source != null && mc.level.getFluidState(source).isSourceOfType(Fluids.WATER);
        if (tick == 0 && (placed || water || empty != 0 || cobble != (step == null ? 0 : 32)
                || full != (source == null ? 0 : 1))) {
            throw new IllegalStateException("Stale interaction arena or kit");
        }
        boolean onStep = placed && p.onGround() && Math.abs(p.getY()-step.getY()-1) < .01
                && Math.abs(p.getX()-step.getX()-.5) < .8 && Math.abs(p.getZ()-step.getZ()-.5) < .8;
        boolean sprintSwim = p.isInWater() && p.isSwimming() && p.isSprinting();
        usedStep |= onStep;
        clearedStep |= usedStep && crossed(p,step,2);
        poured |= water;
        emptied |= empty == 1 && full == 0;
        recovered |= poured && emptied && !water && full == 1 && empty == 0;
        swam |= poured && sprintSwim && Math.abs(p.getX()-source.getX()-.5) < 1.5
                && Math.abs(p.getZ()-source.getZ()-.5) < 2;
        clearedWater |= swam && crossed(p,source,1);
        sample = "\t" + s.cadenceInteractions.value + "\t" + inventory.getSelectedSlot()
                + "\t" + cobble + "\t" + full + "\t" + empty
                + "\t" + (placed ? step.toShortString() : "") + "\t" + onStep
                + "\t" + (water ? source.toShortString() : "") + "\t" + p.isSwimming() + "\t" + sprintSwim;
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
        if (Boolean.TRUE.equals(firstPlacementGrounded)) return "ground_step";
        if (step != null && (!placed || cobble != 31 || !clearedStep)) return "missed_step";
        if (source != null) {
            if (!poured || !emptied) return "missed_pour";
            if (!recovered || water || full != 1) return "missed_pickup";
            if (!swam) return "no_sprint_swim";
            if (!clearedWater) return "water_bypass";
        }
        return "success";
    }
}
