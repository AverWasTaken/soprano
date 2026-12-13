package cadence.recorder.mixins;

import baritone.pathing.neural.CourseLab;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lives in a separate test mod so the Soprano artifact can run byte-for-byte unchanged. */
@Mixin(Minecraft.class)
public class CourseRecorder {
    @Inject(method = "tick", at = @At("TAIL"))
    private void sampleCourse(CallbackInfo callback) {
        CourseLab.tick((Minecraft) (Object) this);
    }
}
