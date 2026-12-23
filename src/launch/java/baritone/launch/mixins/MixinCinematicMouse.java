package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MouseHandler.class)
public class MixinCinematicMouse {
    // Only intercept the physical mouse look. Bot rotations and the player's other inputs are independent.
    @Redirect(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void soprano$orbit(LocalPlayer player, double dx, double dy) {
        if (!CinematicCamera.turn(dx, dy)) {
            player.turn(dx, dy);
        }
    }
}
