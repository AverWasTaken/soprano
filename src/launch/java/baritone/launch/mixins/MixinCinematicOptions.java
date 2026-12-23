package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Options.class)
public class MixinCinematicOptions {
    // Camera, hand rendering and the crosshair all read this. The player's choice stays in Options.
    @Inject(method = "getCameraType", at = @At("HEAD"), cancellable = true)
    private void soprano$rearView(CallbackInfoReturnable<CameraType> cir) {
        if (CinematicCamera.active()) {
            cir.setReturnValue(CameraType.THIRD_PERSON_BACK);
        }
    }
}
