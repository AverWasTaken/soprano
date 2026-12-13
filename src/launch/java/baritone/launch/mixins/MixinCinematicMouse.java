package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
public class MixinCinematicMouse {
    // Elytra Autopilot redirects this call, so pass mouse look through its handler when we're not orbiting.
    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void soprano$orbit(LocalPlayer player, double dx, double dy, Operation<Void> original) {
        if (!CinematicCamera.turn(dx, dy)) {
            original.call(player, dx, dy);
        }
    }
}
