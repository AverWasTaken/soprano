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
    // NeoForge calls the item name overload with a vertical offset. Match both overloads.
    // Capture only the callback because the other two methods take a DeltaTracker on 26.3.
    @Inject(method = {"extractItemHotbar", "extractSelectedItemName*", "extractScoreboardSidebar"},
            at = @At("HEAD"), cancellable = true)
    private void soprano$minimalHud(CallbackInfo ci) {
        if (CinematicCamera.active()) {
            ci.cancel();
        }
    }
}
