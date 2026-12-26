package baritone.launch.mixins;

import adris.altoclef.ui.gui.kit.Safe;
import adris.altoclef.ui.gui.mc.GuiHotkey;
import baritone.utils.ClutchInputs;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public class MixinKeyboardHandler {

    // head and cancelled: the press never reaches KeyMapping, and never reaches the screen it just opened either
    @Inject(
            method = "keyPress",
            at = @At("HEAD"),
            cancellable = true
    )
    private void soprano$openGui(final long window, final int action, final KeyEvent event, final CallbackInfo ci) {
        try {
            ClutchInputs.track(InputConstants.getKey(event), action);
            if (action != InputConstants.RELEASE && ClutchInputs.locked()) {
                // our own hotkeys sit out a clutch too. not cancelled, esc has to get through
                return;
            }
            // the event is sdl's: event.key() is a scancode and action is PRESS 1 / RELEASE 0 / REPEAT -1. GuiHotkey does
            // the translation to the glfw numbers the setting holds
            if (window == Minecraft.getInstance().getWindow().handle() && GuiHotkey.onKey(event, action)) {
                ci.cancel();
            }
        } catch (Throwable t) {
            // a key press is the middle of everything, the gui does not get to throw out of it
            Safe.report("gui key mixin", t);
        }
    }

    @WrapWithCondition(method = "keyPress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;set(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)V"))
    private boolean soprano$clutchSet(final InputConstants.Key key, final boolean down) {
        return !down || ClutchInputs.allows(key);
    }

    @WrapWithCondition(method = "keyPress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;click(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"))
    private boolean soprano$clutchClick(final InputConstants.Key key) {
        return ClutchInputs.allows(key);
    }
}
