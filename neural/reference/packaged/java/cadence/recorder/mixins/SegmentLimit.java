package cadence.recorder.mixins;

import baritone.api.pathing.goals.Goal;
import baritone.pathing.neural.CourseLab;
import baritone.pathing.path.CutoffPath;
import baritone.utils.pathing.PathBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Make the real planner return partial paths even on a short, fully loaded runway. */
@Mixin(value = PathBase.class, remap = false)
public abstract class SegmentLimit {
    @Inject(method = "staticCutoff(Lbaritone/api/pathing/goals/Goal;)Lbaritone/utils/pathing/PathBase;",
            at = @At("RETURN"), cancellable = true)
    private void segment(Goal goal, CallbackInfoReturnable<PathBase> callback) {
        int limit = CourseLab.segmentLimit;
        PathBase planned = callback.getReturnValue();
        if (limit>0 && planned.length()>limit+1) callback.setReturnValue(new CutoffPath(planned,limit));
    }
}
