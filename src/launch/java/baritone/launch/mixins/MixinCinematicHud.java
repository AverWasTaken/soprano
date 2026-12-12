package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
public class MixinCinematicHud {
    // Leave vitals, effects, boss bars, chat, subtitles, action messages and trip questions intact.
    @Inject(method = {"extractItemHotbar", "extractSelectedItemName", "extractScoreboardSidebar"},
            at = @At("HEAD"), cancellable = true)
    // Only capture the callback. Two of these methods have an extra DeltaTracker on 26.3.
    private void soprano$minimalHud(CallbackInfo ci) {
        if (CinematicCamera.active()) {
            ci.cancel();
        }
    }
}
