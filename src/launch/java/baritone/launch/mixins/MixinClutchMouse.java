package baritone.launch.mixins;

import baritone.utils.ClutchInputs;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// buttons and wheel. the look is in MixinCinematicMouse, two wraps on one call is asking for it
@Mixin(MouseHandler.class)
public class MixinClutchMouse {

    @Inject(method = "onButton", at = @At("HEAD"))
    private void soprano$trackButton(final long window, final MouseButtonInfo button, final int action, final CallbackInfo ci) {
        ClutchInputs.track(InputConstants.Type.MOUSE.getOrCreate(button.button()), action);
    }

    @WrapWithCondition(method = "onButton", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;set(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)V"))
    private boolean soprano$clutchSet(final InputConstants.Key key, final boolean down) {
        return !down || ClutchInputs.allows(key);
    }

    @WrapWithCondition(method = "onButton", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;click(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"))
    private boolean soprano$clutchClick(final InputConstants.Key key) {
        return ClutchInputs.allows(key);
    }

    // the whole thing and not just the slot change, or half a notch stays in the accumulator for later
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void soprano$clutchScroll(final long window, final double dx, final double dy, final CallbackInfo ci) {
        if (ClutchInputs.locked()) {
            ci.cancel();
        }
    }
}
