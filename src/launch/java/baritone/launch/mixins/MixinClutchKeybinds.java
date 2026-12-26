package baritone.launch.mixins;

import baritone.utils.ClutchInputs;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public class MixinClutchKeybinds {

    // drained and not cancelled: vanilla still has to notice that use and attack were let go
    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void soprano$clutchDrain(final CallbackInfo ci) {
        ClutchInputs.drain((Minecraft) (Object) this);
    }

    // the friends key skips the key mappings and opens its screen straight from the press, and a screen ends the clutch
    @Inject(method = "toggleFriendsScreen", at = @At("HEAD"), cancellable = true)
    private void soprano$clutchFriends(final CallbackInfoReturnable<Boolean> cir) {
        if (ClutchInputs.locked()) {
            cir.setReturnValue(true);
        }
    }
}
