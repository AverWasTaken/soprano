package cadence.recorder.mixins;

import baritone.pathing.neural.MotionGuard;
import baritone.pathing.neural.MotionWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Expose the exact terrain snapshot that admitted the input. Only in forecast runs. */
@Mixin(value = MotionGuard.class, remap = false)
public interface GuardView {
    @Accessor(value = "world", remap = false)
    MotionWorld cadence$world();
}
