package cadence.recorder.mixins;

import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leave the hotbar, item counts and survival HUD visible throughout the run. */
@Mixin(Hud.class)
public class SideHud {
    @Inject(method = {"extractChat", "extractCrosshair"}, at = @At("HEAD"), cancellable = true)
    private void clearSideView(CallbackInfo callback) {
        callback.cancel();
    }
}
