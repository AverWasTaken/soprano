package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MixinCinematicPerspective {
    // Consume the first perspective press before vanilla cycles the underlying view. Further presses
    // work normally for the rest of this job, including when the key has been rebound to the mouse.
    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void soprano$leaveShot(CallbackInfo ci) {
        if (CinematicCamera.active() && Minecraft.getInstance().options.keyTogglePerspective.consumeClick()) {
            CinematicCamera.dismiss();
        }
    }
}
