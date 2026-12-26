/*
 * This file is part of Soprano. LGPL-3.0-or-later.
 */
package baritone.pathing.calc;

import adris.altoclef.util.helpers.ItemFixture;
import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import baritone.api.utils.BetterBlockPos;
import baritone.pathing.movement.Moves;
import baritone.pathing.movement.movements.MovementCadenceStep;
import baritone.pathing.neural.CadenceModel;
import baritone.pathing.neural.StepPlan;
import baritone.utils.pathing.MutableMoveResult;
import net.minecraft.world.level.block.Blocks;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static baritone.api.pathing.movement.ActionCosts.COST_INF;
import static org.junit.Assert.*;

public class CadenceStepTest {
    private final Map<Settings.Setting<Boolean>,Boolean> restore = new HashMap<>();
    private Settings settings;

    @Before public void setup() {
        ItemFixture.boot();
        settings = BaritoneAPI.getSettings();
        for (var option : List.of(settings.cadenceInteractions, settings.cadenceMovement, settings.allowPlace,
                settings.allowParkour, settings.allowParkourAscend, settings.allowParkourPlace,
                settings.considerPotionEffects, settings.fastMode)) {
            restore.put(option,option.value);
            option.value = option != settings.fastMode && option != settings.considerPotionEffects;
        }
    }

    @After public void cleanup() {
        restore.forEach((option, value) -> option.value=value);
    }

    private VineLogPathTest.MapWorld wall(int dx, int dz) {
        var w = new VineLogPathTest.MapWorld();
        for (int i=0; i<=6; i++) {
            for (int y=63; y<=(i<4 ? 63 : 65); y++) w.set(i*dx,y,i*dz,Blocks.STONE.defaultBlockState());
        }
        return w;
    }

    @Test public void searchAndReconstructionAgreeOnBothLandings() {
        for (Moves move : List.of(Moves.STEP_EAST,Moves.STEP_WEST,Moves.STEP_NORTH,Moves.STEP_SOUTH)) {
            int dx=move.xOffset, dz=move.zOffset;
            var c = new VineLogPathTest.Ctx(wall(dx,dz),true);
            assertTrue(Arrays.asList(Moves.live(c)).contains(move));
            MutableMoveResult out = new MutableMoveResult();
            move.apply(c,0,64,0,out);
            assertTrue(out.cost<COST_INF);
            var rebuilt = move.apply0(c,new BetterBlockPos(0,64,0));
            assertTrue(rebuilt instanceof MovementCadenceStep);
            assertEquals(new BetterBlockPos(dx*4,66,dz*4),rebuilt.getDest());
            assertEquals(new BetterBlockPos(dx*3,64,dz*3),rebuilt.getPositionToPlace());
            assertEquals(out.cost,rebuilt.calculateCost(c),0);
        }
    }

    private void reject(VineLogPathTest.MapWorld w, boolean hasBlock) {
        var c = new VineLogPathTest.Ctx(w,hasBlock);
        MutableMoveResult out = new MutableMoveResult();
        Moves.STEP_EAST.apply(c,0,64,0,out);
        assertEquals(COST_INF,out.cost,0);
    }

    @Test public void supportedStepsDoNotEnableJumpingAcrossGaps() {
        settings.allowParkour.value=false;
        settings.allowParkourPlace.value=false;
        var c=new VineLogPathTest.Ctx(wall(1,0),true);
        var live=Arrays.asList(Moves.live(c));
        assertTrue(live.contains(Moves.STEP_EAST));
        assertFalse(live.stream().anyMatch(m -> m.cadence || m.name().startsWith("PARKOUR_")));
        var out=new MutableMoveResult();
        Moves.STEP_EAST.apply(c,0,64,0,out);
        assertTrue(out.cost<COST_INF);
        var gap=wall(1,0);
        gap.set(2,63,0,Blocks.AIR.defaultBlockState());
        reject(gap,true);
    }

    @Test public void cannotSpendWithoutPermissionOrOverDanger() {
        var dry = wall(1,0);
        reject(dry,false);
        for (var option : List.of(settings.allowPlace,settings.cadenceInteractions,settings.cadenceMovement,
                settings.allowParkourAscend)) {
            option.value=false;
            reject(dry,true);
            option.value=true;
        }
        var hole=wall(1,0);
        hole.set(2,63,0,Blocks.AIR.defaultBlockState());
        reject(hole,true);
        var low=wall(1,0);
        low.set(3,68,0,Blocks.STONE.defaultBlockState());
        reject(low,true);
        var lava=wall(1,0);
        lava.set(5,66,0,Blocks.LAVA.defaultBlockState());
        reject(lava,true);
    }

    @Test public void shippedPolicyChangesItsApproachAndRejectsBadStarts() throws Exception {
        try (var file = getClass().getResourceAsStream("/assets/soprano/cadence/Cadence-2-Step.bin")) {
            var actor = CadenceModel.readStep(file).new Session();
            var step = new StepPlan();
            int shortRun=step.choose(actor,2.9,0.16);
            int longRun=step.choose(actor,4.3,0.0);
            assertTrue(shortRun >= 0 && longRun >= 0);
            assertNotEquals(shortRun,longRun);
            assertEquals(1, StepPlan.offset(shortRun));
            assertEquals(2, StepPlan.offset(longRun));
            int restricted = step.choose(actor,3.835,0.145,false);
            assertTrue(restricted >= 0);
            assertEquals(1, StepPlan.offset(restricted));
            assertEquals(-1,step.choose(actor,1,0.16));
            assertEquals(-1,step.choose(actor,4.2,0.75));
        }
    }
}
