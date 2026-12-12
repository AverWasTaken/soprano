package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import adris.altoclef.ui.gui.mc.CinematicFollow;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class MixinCinematicCamera {
    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    // Vanilla has positioned the eye and set its rotation. Change the viewing direction before it
    // tests the near plane for collisions, moves the camera and builds the culling frustum.
    @Inject(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Options;getCameraType()Lnet/minecraft/client/CameraType;", ordinal = 0))
    private void soprano$follow(float partialTick, CallbackInfo ci) {
        CinematicFollow shot = CinematicCamera.frame((Camera) (Object) this);
        if (shot != null) {
            setRotation(shot.yaw(), shot.pitch());
        }
    }

    // The first move is the negative of getMaxZoom's result. The second belongs to sleeping.
    @ModifyArg(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;move(FFF)V", ordinal = 0), index = 0)
    private float soprano$easeBack(float forward) {
        return -CinematicCamera.distance(-forward);
    }

    @Inject(method = "setLevel", at = @At("HEAD"))
    private void soprano$changeDimension(CallbackInfo ci) {
        CinematicCamera.suspend();
    }

    @Inject(method = "reset", at = @At("HEAD"))
    private void soprano$forgetSession(CallbackInfo ci) {
        CinematicCamera.reset();
    }
}
