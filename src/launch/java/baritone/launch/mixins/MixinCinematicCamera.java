package baritone.launch.mixins;

import adris.altoclef.ui.gui.mc.CinematicCamera;
import adris.altoclef.ui.gui.mc.CinematicFollow;
import baritone.behavior.look.SmoothLook;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class MixinCinematicCamera {
    @Unique
    private CinematicFollow soprano$shot;

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    // Vanilla has positioned the eye and set its rotation. Change the viewing direction before it
    // tests the near plane for collisions, moves the camera and builds the culling frustum.
    @Inject(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Options;getCameraType()Lnet/minecraft/client/CameraType;", ordinal = 0))
    private void soprano$follow(float partialTick, CallbackInfo ci) {
        Camera camera = (Camera) (Object) this;
        soprano$shot = CinematicCamera.frame(camera);
        if (soprano$shot != null) {
            setRotation(soprano$shot.yaw(), soprano$shot.pitch());
        } else {
            SmoothLook view = CinematicCamera.smoothFrame(camera);
            if (view != null) {
                setRotation(view.yaw(), view.pitch());
            }
        }
    }

    @ModifyArg(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F"), index = 0)
    private float soprano$pullBack(float vanilla) {
        return soprano$shot == null ? vanilla : soprano$shot.requestedDistance(vanilla);
    }

    // The first move is the negative of getMaxZoom's result. The second belongs to sleeping.
    @ModifyArg(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;move(FFF)V", ordinal = 0), index = 0)
    private float soprano$easeBack(float forward) {
        return soprano$shot == null ? forward : -soprano$shot.distance(-forward);
    }

    @Inject(method = "alignWithEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;move(FFF)V", ordinal = 0, shift = At.Shift.AFTER))
    private void soprano$framePath(float partialTick, CallbackInfo ci) {
        if (soprano$shot != null) {
            setRotation(soprano$shot.viewYaw(), soprano$shot.viewPitch());
        }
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
